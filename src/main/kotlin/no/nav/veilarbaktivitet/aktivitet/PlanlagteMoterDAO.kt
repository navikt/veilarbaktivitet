package no.nav.veilarbaktivitet.aktivitet

import no.nav.common.types.identer.AktorId
import no.nav.common.types.identer.EnhetId
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetData
import no.nav.veilarbaktivitet.aktivitet.domain.PlanlagtMote
import no.nav.veilarbaktivitet.aktivitet.dto.KanalDTO
import no.nav.veilarbaktivitet.aktivitet.planlagteMoter.PlanlagtMoteIKo
import no.nav.veilarbaktivitet.config.database.Database
import no.nav.veilarbaktivitet.motesms.MoteNotifikasjon
import no.nav.veilarbaktivitet.person.Person
import no.nav.veilarbaktivitet.veilarbdbutil.VeilarbAktivitetSqlParameterSource
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.util.*

@Repository
open class PlanlagteMoterDAO(
    private val jdbc: NamedParameterJdbcTemplate,
) {

    open fun lagrePlanlagtMote(aktivitet: AktivitetData) {
        val params = MapSqlParameterSource()
            .addValue("aktivitetId", aktivitet.id)
            .addValue("aktorId", aktivitet.aktorId.get())
            .addValue("versjon", aktivitet.versjon)
            .addValue("fraDato", aktivitet.fraDato)
        // language=sql
        val sql = """
            INSERT INTO planlagte_moter (aktivitet_id, aktor_id, versjon, fra_dato)
            VALUES (:aktivitetId, :aktorId, :versjon, :fraDato)
            ON CONFLICT (aktivitet_id) DO UPDATE
            SET aktor_id = EXCLUDED.aktor_id,
                versjon = EXCLUDED.versjon,
                fra_dato = EXCLUDED.fra_dato,
                updated_at = current_timestamp
        """.trimIndent()
        jdbc.update(sql, params)
    }

    open fun hentPlanlagteMoterForPerson(aktorId: Person.AktorId, tidspunkt: Date): List<PlanlagtMote> {
        val params = MapSqlParameterSource()
            .addValue("aktorId", aktorId.get())
            .addValue("tidspunkt", tidspunkt)
            .addValue("avsluttedeStatuser", PlanlagtMote.IKKE_LENGER_PLANLAGT_STATUSER.map { it.name })
        // language=sql
        val sql = """
            SELECT A.AKTIVITET_ID, A.AKTOR_ID, A.FRA_DATO, A.KONTORSPERRE_ENHET_ID FROM AKTIVITET A
            WHERE A.AKTOR_ID = :aktorId AND A.GJELDENDE = 1 AND A.AKTIVITET_TYPE_KODE = 'MOTE'
            AND A.FRA_DATO > :tidspunkt
            AND A.HISTORISK_DATO IS NULL
            AND A.LIVSLOPSTATUS_KODE NOT IN (:avsluttedeStatuser)
            ORDER BY A.FRA_DATO, A.AKTIVITET_ID
        """.trimIndent()
        return jdbc.queryForStream(sql, params, planlagtMoteRowMapper).use { it.toList() }
    }

    fun hentPlanlagteMoterSomErGjennomfort(
        now: Instant,
        limit: Int,
        sistLesteMote: PlanlagtMoteIKo? = null,
    ): List<PlanlagtMoteIKo> {
        val params = MapSqlParameterSource()
            .addValue("now", Timestamp.from(now))
            .addValue("limit", limit)
        val etterSistLesteMøteFilter = if (sistLesteMote == null) "" else {
            params.addValue("sisteFraDato", Timestamp.from(sistLesteMote.fraDato))
                .addValue("sisteId", sistLesteMote.id)
            "AND (P.FRA_DATO, P.AKTIVITET_ID) > (:sisteFraDato, :sisteId)"
        }
        // language=sql
        val sql = """
            SELECT P.AKTIVITET_ID, P.AKTOR_ID, P.FRA_DATO
            FROM PLANLAGTE_MOTER P
            WHERE P.FRA_DATO < :now
            $etterSistLesteMøteFilter
            ORDER BY P.FRA_DATO, P.AKTIVITET_ID
            LIMIT :limit
        """.trimIndent()
        return jdbc.query(sql, params) { rs, _ ->
            PlanlagtMoteIKo(
                aktorId = Person.aktorId(rs.getString("AKTOR_ID")),
                id = rs.getLong("AKTIVITET_ID"),
                fraDato = rs.getTimestamp("FRA_DATO").toInstant(),
            )
        }
    }

    open fun hentIkkeFerdigstilteMoterEllerReferater(aktorId: Person.AktorId): List<PlanlagtMote> {
        val params = MapSqlParameterSource()
            .addValue("aktorId", aktorId.get())
            .addValue("avsluttedeStatuser", PlanlagtMote.IKKE_LENGER_PLANLAGT_STATUSER.map { it.name })
        // language=sql
        val sql = """
            SELECT A.AKTIVITET_ID, A.AKTOR_ID, A.FRA_DATO, A.KONTORSPERRE_ENHET_ID FROM AKTIVITET A
            WHERE A.AKTOR_ID = :aktorId AND A.GJELDENDE = 1 AND A.AKTIVITET_TYPE_KODE IN ('MOTE', 'SAMTALEREFERAT')
            AND A.HISTORISK_DATO IS NULL
            AND A.LIVSLOPSTATUS_KODE NOT IN (:avsluttedeStatuser)
            ORDER BY A.FRA_DATO, A.AKTIVITET_ID
        """.trimIndent()
        return jdbc.queryForStream(sql, params, planlagtMoteRowMapper).use { it.toList() }
    }

    fun slettPlanlagtMote(aktivitetId: AktivitetId) {
        val params = mapOf("aktivitetId" to aktivitetId)
        val sql = """
            DELETE FROM planlagte_moter WHERE aktivitet_id = :aktivitetId
        """.trimIndent()
        jdbc.update(sql, params)
    }

    fun slettPlanlagtMoteHvisTidspunktErPassert(aktivitetId: AktivitetId, tidspunkt: Instant): Boolean {
        val sql = """
            DELETE FROM planlagte_moter
            WHERE aktivitet_id = :aktivitetId AND fra_dato < :tidspunkt
        """.trimIndent()
        return jdbc.update(sql, mapOf("aktivitetId" to aktivitetId, "tidspunkt" to Timestamp.from(tidspunkt))) > 0
    }

    fun slettPlanlagteMoterForOppfolgingsperiode(oppfolgingsperiodeId: UUID) {
        val sql = """
            DELETE FROM planlagte_moter P
            WHERE EXISTS (
                SELECT 1 FROM aktivitet A
                WHERE A.aktivitet_id = P.aktivitet_id
                  AND A.gjeldende = 1
                  AND A.oppfolgingsperiode_uuid = :oppfolgingsperiodeId
            )
        """.trimIndent()
        jdbc.update(sql, mapOf("oppfolgingsperiodeId" to oppfolgingsperiodeId.toString()))
    }

    private val planlagtMoteRowMapper = RowMapper { rs, _ ->
        PlanlagtMote(
            aktorId = AktorId.of(rs.getString("AKTOR_ID")),
            id = rs.getLong("AKTIVITET_ID"),
            fraDato = Database.hentDato(rs, "FRA_DATO"),
            kontorsperreEnhetId = rs.getString("KONTORSPERRE_ENHET_ID")?.let { EnhetId.of(it) },
        )
    }

    @Transactional
    open fun hentMoterUtenVarsel(fra: Duration, til: Duration, max: Int): List<MoteNotifikasjon> {
        val params = VeilarbAktivitetSqlParameterSource()
            .addValue("fra", ZonedDateTime.now().plus(fra))
            .addValue("til", ZonedDateTime.now().plus(til))
            .addValue("avslutteteAktiviteter", PlanlagtMote.IKKE_LENGER_PLANLAGT_STATUSER.map { it.name })
        // language=sql
        val sql = """
            select a.AKTIVITET_ID as id, a.VERSJON as aktivitet_version, a.AKTOR_ID as aktor_id, a.FRA_DATO as startdato, m.KANAL as kanal
            from AKTIVITET a
            inner join MOTE m on a.AKTIVITET_ID = m.AKTIVITET_ID and a.VERSJON = m.VERSJON
            where GJELDENDE = 1
            and FRA_DATO between :fra and :til
            and AKTIVITET_TYPE_KODE = 'MOTE'
            and HISTORISK_DATO is null
            and LIVSLOPSTATUS_KODE not in (:avslutteteAktiviteter)
            and not exists(select * from GJELDENDE_MOTE_SMS SMS where a.AKTIVITET_ID = SMS.AKTIVITET_ID)
        """.trimIndent()
        return jdbc.query(sql, params) { rs, _ ->
            MoteNotifikasjon(
                rs.getInt("id").toLong(),
                rs.getInt("aktivitet_version").toLong(),
                Person.aktorId(rs.getString("aktor_id")),
                KanalDTO.valueOf(rs.getString("kanal")),
                Database.hentZonedDateTime(rs, "startdato"),
            )
        }
    }
}
