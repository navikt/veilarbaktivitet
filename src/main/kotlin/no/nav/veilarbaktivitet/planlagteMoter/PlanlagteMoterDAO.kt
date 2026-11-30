package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.person.Person.AktorId
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

data class PlanlagtMote(
    val aktorId: AktorId,
    val aktivitetId: Long,
    val status: AktivitetStatus,
    val tilDato: Instant?,
    val historisk: Boolean,
    val versjon: Long,
    val lagretVersjon: Long,
    val lagretTilDato: Instant
) {
    fun skalSlettes(tidspunkt: Instant): Boolean =
        historisk || status == AktivitetStatus.AVBRUTT || status == AktivitetStatus.FULLFORT ||
            tilDato?.isBefore(tidspunkt) == true
}

@Repository("planlagteMoterTilBehandlingDAO")
class PlanlagteMoterDAO(private val jdbc: NamedParameterJdbcTemplate) {
    fun lagrePlanlagtMote(aktivitetId: Long, aktorId: AktorId, versjon: Long, tilDato: Instant) {
        jdbc.update(
            """
            INSERT INTO planlagte_moter (aktivitet_id, aktor_id, versjon, til_dato)
            VALUES (:id, :aktorId, :versjon, :tilDato)
            ON CONFLICT (aktivitet_id) DO UPDATE
            SET aktor_id = EXCLUDED.aktor_id, versjon = EXCLUDED.versjon, til_dato = EXCLUDED.til_dato
            """.trimIndent(), mapOf(
                "id" to aktivitetId, "aktorId" to aktorId.get(),
                "versjon" to versjon, "tilDato" to Timestamp.from(tilDato)
            )
        )
    }

    fun oppdaterVersjonOgSluttdato(aktivitetId: Long, versjon: Long, tilDato: Instant) {
        jdbc.update(
            "UPDATE planlagte_moter SET versjon = :versjon, til_dato = :tilDato WHERE aktivitet_id = :id",
            mapOf("id" to aktivitetId, "versjon" to versjon, "tilDato" to Timestamp.from(tilDato))
        )
    }

    fun slettPlanlagtMote(aktivitetId: Long) {
        jdbc.update("DELETE FROM planlagte_moter WHERE aktivitet_id = :id", mapOf("id" to aktivitetId))
    }

    fun slettPlanlagteMoter(aktivitetIder: List<Long>) {
        jdbc.update(
            "DELETE FROM planlagte_moter WHERE aktivitet_id IN (:ider)", mapOf("ider" to aktivitetIder)
        )
    }

    fun slettPlanlagteMoterForAktor(aktorId: AktorId) {
        jdbc.update("DELETE FROM planlagte_moter WHERE aktor_id = :aktorId", mapOf("aktorId" to aktorId.get()))
    }

    fun hentEndredeEllerGjennomforteMoterFoer(
        tidspunkt: Instant, limit: Int, offset: Int = 0
    ): List<PlanlagtMote> = jdbc.query(
        """
        SELECT p.aktor_id, a.aktivitet_id, a.livslopstatus_kode, a.til_dato, a.historisk_dato,
               a.versjon, p.versjon AS lagret_versjon, p.til_dato AS lagret_til_dato
        FROM planlagte_moter p
        JOIN aktivitet a ON a.aktivitet_id = p.aktivitet_id AND a.gjeldende = 1
        WHERE a.historisk_dato IS NOT NULL
           OR a.livslopstatus_kode IN ('AVBRUTT', 'FULLFORT')
           OR (CASE WHEN p.versjon = a.versjon THEN p.til_dato ELSE a.til_dato END) < :tidspunkt
           OR (a.versjon <> p.versjon AND a.fra_dato < :tidspunkt)
        ORDER BY p.aktor_id, p.aktivitet_id LIMIT :limit OFFSET :offset
        """.trimIndent(),
        mapOf("tidspunkt" to Timestamp.from(tidspunkt), "limit" to limit, "offset" to offset)
    ) { rs, _ ->
        PlanlagtMote(
            AktorId(rs.getString("aktor_id")),
            rs.getLong("aktivitet_id"),
            AktivitetStatus.valueOf(rs.getString("livslopstatus_kode")),
            rs.getTimestamp("til_dato")?.toInstant(),
            rs.getTimestamp("historisk_dato") != null,
            rs.getLong("versjon"),
            rs.getLong("lagret_versjon"),
            rs.getTimestamp("lagret_til_dato").toInstant()
        )
    }

    fun lasOgValiderGjeldendeMoter(aktorId: AktorId, møter: List<PlanlagtMote>): List<PlanlagtMote> {
        if (møter.isEmpty()) return emptyList()
        val kandidater = møter.associateBy { it.aktivitetId }
        return jdbc.query(
            """
            SELECT a.aktivitet_id, a.versjon, p.versjon AS lagret_versjon, p.til_dato AS lagret_til_dato
            FROM aktivitet a
            JOIN planlagte_moter p ON p.aktivitet_id = a.aktivitet_id
            WHERE p.aktor_id = :aktorId AND a.gjeldende = 1 AND a.aktivitet_id IN (:ider)
            ORDER BY a.aktivitet_id
            FOR UPDATE OF a, p NOWAIT
            """.trimIndent(), mapOf("aktorId" to aktorId.get(), "ider" to kandidater.keys)
        ) { rs, _ ->
            // Same current version and index metadata allow reuse of the discovered immutable business state.
            kandidater.getValue(rs.getLong("aktivitet_id")).takeIf {
                it.versjon == rs.getLong("versjon") &&
                    it.lagretVersjon == rs.getLong("lagret_versjon") &&
                    it.lagretTilDato == rs.getTimestamp("lagret_til_dato").toInstant()
            }
        }.filterNotNull()
    }
}
