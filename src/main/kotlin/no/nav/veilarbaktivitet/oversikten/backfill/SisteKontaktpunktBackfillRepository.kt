package no.nav.veilarbaktivitet.oversikten.backfill

import no.nav.veilarbaktivitet.person.Person
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

data class PersonTilKontaktpunktBackfill(
    val aktorId: Person.AktorId,
    val oppfolgingsperiodeId: UUID,
)

@Repository
class SisteKontaktpunktBackfillRepository(
    private val jdbc: NamedParameterJdbcTemplate,
) {
    fun hentNestePersoner(
        sistLesteAktorId: String?,
        limit: Int,
    ): List<PersonTilKontaktpunktBackfill> {
        val params = MapSqlParameterSource().addValue("limit", limit)
        val etterSistLestePersonFilter = if (sistLesteAktorId == null) "" else {
            params.addValue("sistLesteAktorId", sistLesteAktorId)
            "AND P.aktorid > :sistLesteAktorId"
        }
        val sql = """
            SELECT P.aktorid, P.periode_uuid
            FROM siste_oppfolgingsperiode P
            WHERE P.sluttdato IS NULL
              AND NOT EXISTS (
                  SELECT 1 FROM siste_kontaktpunkt_backfill B
                  WHERE B.aktor_id = P.aktorid AND B.oppfolgingsperiode_id = P.periode_uuid
              )
              AND EXISTS (
                  SELECT 1 FROM aktivitet A
                  WHERE A.aktor_id = P.aktorid AND A.gjeldende = 1
                    AND A.historisk_dato IS NULL
                    AND A.aktivitet_type_kode IN ('MOTE', 'SAMTALEREFERAT')
              )
              $etterSistLestePersonFilter
            ORDER BY P.aktorid
            LIMIT :limit
        """.trimIndent()
        return jdbc.query(sql, params) { rs, _ ->
            PersonTilKontaktpunktBackfill(
                Person.aktorId(rs.getString("aktorid")),
                UUID.fromString(rs.getString("periode_uuid")),
            )
        }
    }

    fun lasAktivPeriodeSomIkkeErBackfillet(person: PersonTilKontaktpunktBackfill): Boolean {
        val sql = """
            SELECT P.aktorid
            FROM siste_oppfolgingsperiode P
            WHERE P.aktorid = :aktorId AND P.periode_uuid = :periodeId
              AND P.sluttdato IS NULL
              AND NOT EXISTS (
                  SELECT 1 FROM siste_kontaktpunkt_backfill B
                  WHERE B.aktor_id = P.aktorid AND B.oppfolgingsperiode_id = P.periode_uuid
              )
            FOR UPDATE OF P NOWAIT
        """.trimIndent()
        return jdbc.query(sql, person.params()) { rs, _ -> rs.getString("aktorid") }.isNotEmpty()
    }

    fun lasKontaktpunkter(aktorId: Person.AktorId) {
        // Samme radlås som ordinære aktivitetsendringer, før køfylling og beregning av meldingen.
        val sql = """
            SELECT aktivitet_id FROM aktivitet
            WHERE aktor_id = :aktorId AND gjeldende = 1
              AND aktivitet_type_kode IN ('MOTE', 'SAMTALEREFERAT')
            ORDER BY aktivitet_id
            FOR UPDATE NOWAIT
        """.trimIndent()
        jdbc.query(sql, mapOf("aktorId" to aktorId.get())) { rs, _ -> rs.getLong("aktivitet_id") }
    }

    fun leggManglendeFremtidigeMoterIKo(aktorId: Person.AktorId, tidspunkt: Instant): Int {
        val sql = """
            INSERT INTO planlagte_moter (aktivitet_id, aktor_id, versjon, fra_dato)
            SELECT aktivitet_id, aktor_id, versjon, fra_dato
            FROM aktivitet
            WHERE aktor_id = :aktorId AND gjeldende = 1
              AND aktivitet_type_kode = 'MOTE'
              AND historisk_dato IS NULL
              AND livslopstatus_kode <> 'AVBRUTT'
              AND fra_dato > :tidspunkt
            ON CONFLICT (aktivitet_id) DO NOTHING
        """.trimIndent()
        return jdbc.update(sql, mapOf("aktorId" to aktorId.get(), "tidspunkt" to Timestamp.from(tidspunkt)))
    }

    fun markerSomFullfort(person: PersonTilKontaktpunktBackfill) {
        val sql = """
            INSERT INTO siste_kontaktpunkt_backfill (aktor_id, oppfolgingsperiode_id)
            VALUES (:aktorId, :periodeId)
        """.trimIndent()
        jdbc.update(sql, person.params())
    }

    private fun PersonTilKontaktpunktBackfill.params() =
        mapOf("aktorId" to aktorId.get(), "periodeId" to oppfolgingsperiodeId.toString())
}
