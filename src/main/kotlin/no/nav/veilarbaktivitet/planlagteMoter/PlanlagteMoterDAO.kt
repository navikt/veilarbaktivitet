package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.person.Person.AktorId
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

data class PlanlagtMoteTilBehandling(
    val aktivitetId: Long,
    val status: AktivitetStatus,
    val tilDato: Instant?,
    val historisk: Boolean,
    val versjon: Long,
    val lagretVersjon: Long
)

@Repository("planlagteMoterTilBehandlingDAO")
class PlanlagteMoterDAO(private val jdbc: NamedParameterJdbcTemplate) {
    fun lagrePlanlagtMote(aktivitetId: Long, aktorId: AktorId, versjon: Long) {
        jdbc.update(
            """
            INSERT INTO planlagte_moter (aktivitet_id, aktor_id, versjon) VALUES (:id, :aktorId, :versjon)
            ON CONFLICT (aktivitet_id) DO UPDATE SET aktor_id = EXCLUDED.aktor_id, versjon = EXCLUDED.versjon
            """.trimIndent(), mapOf("id" to aktivitetId, "aktorId" to aktorId.get(), "versjon" to versjon)
        )
    }

    fun oppdaterVersjonForPlanlagtMote(aktivitetId: Long, versjon: Long) {
        jdbc.update(
            "UPDATE planlagte_moter SET versjon = :versjon WHERE aktivitet_id = :id",
            mapOf("id" to aktivitetId, "versjon" to versjon)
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

    fun hentAktorerMedMoterSomStarterFoer(
        tidspunkt: Instant, limit: Int, offset: Int = 0
    ): List<AktorId> = jdbc.query(
        """
        SELECT DISTINCT p.aktor_id FROM planlagte_moter p
        JOIN aktivitet a ON a.aktivitet_id = p.aktivitet_id AND a.gjeldende = 1
        WHERE a.fra_dato < :tidspunkt
        ORDER BY p.aktor_id LIMIT :limit OFFSET :offset
        """.trimIndent(),
        mapOf("tidspunkt" to Timestamp.from(tidspunkt), "limit" to limit, "offset" to offset)
    ) { rs, _ -> AktorId(rs.getString("aktor_id")) }

    fun hentMoterSomStarterForTilBehandling(aktorId: AktorId, tidspunkt: Instant): List<PlanlagtMoteTilBehandling> =
        jdbc.query(
            """
            SELECT a.aktivitet_id, a.livslopstatus_kode, a.til_dato, a.historisk_dato,
                   a.versjon, p.versjon AS lagret_versjon
            FROM aktivitet a
            JOIN planlagte_moter p ON p.aktivitet_id = a.aktivitet_id
            WHERE p.aktor_id = :aktorId AND a.gjeldende = 1 AND a.fra_dato < :tidspunkt
            ORDER BY a.aktivitet_id
            FOR UPDATE OF a, p NOWAIT
            """.trimIndent(), mapOf("aktorId" to aktorId.get(), "tidspunkt" to Timestamp.from(tidspunkt))
        ) { rs, _ ->
            PlanlagtMoteTilBehandling(
                rs.getLong("aktivitet_id"),
                AktivitetStatus.valueOf(rs.getString("livslopstatus_kode")),
                rs.getTimestamp("til_dato")?.toInstant(),
                rs.getTimestamp("historisk_dato") != null,
                rs.getLong("versjon"),
                rs.getLong("lagret_versjon")
            )
        }
}
