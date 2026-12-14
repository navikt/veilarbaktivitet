package no.nav.veilarbaktivitet.admin.innsyn

import java.math.BigDecimal
import java.math.BigInteger
import java.sql.ResultSet
import java.sql.ResultSetMetaData
import java.sql.Types
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import javax.sql.DataSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory

@Repository
class InnsynDAO(dataSource: DataSource) {

    private val jdbc = NamedParameterJdbcTemplate(JdbcTemplate(dataSource).apply { fetchSize = FETCH_SIZE })

    fun hentTabeller(fnr: String, aktorId: String, fraDato: LocalDate?, tilDato: LocalDate?): List<TabellUttrekk> {
        val params = MapSqlParameterSource()
            .addValue("fnr", fnr)
            .addValue("aktorId", aktorId)
            .addValue("fra", fraDato?.atStartOfDay())
            .addValue("tilEksklusiv", tilDato?.plusDays(1)?.atStartOfDay())
        val periode = Periodefilter(fraDato != null, tilDato != null)

        val relevanteVersjoner = """
            SELECT a.aktivitet_id, a.versjon FROM aktivitet a
            WHERE a.aktor_id = :aktorId AND ${periode.overlapper("a.opprettet_dato", "a.endret_dato")}
        """
        val relevanteAktiviteter = """
            SELECT a.aktivitet_id FROM aktivitet a
            WHERE a.aktor_id = :aktorId AND ${periode.overlapper("a.opprettet_dato", "a.endret_dato")}
        """

        fun perVersjon(tabell: String) = tabell to """
            SELECT t.* FROM $tabell t
            WHERE (t.aktivitet_id, t.versjon) IN ($relevanteVersjoner)
            ORDER BY t.aktivitet_id, t.versjon
        """

        fun perAktivitet(tabell: String, ekstraFilter: String = "TRUE") = tabell to """
            SELECT t.* FROM $tabell t
            WHERE t.aktivitet_id IN ($relevanteAktiviteter) AND $ekstraFilter
            ORDER BY t.aktivitet_id
        """

        val brukernotifikasjonTidspunkter = "t.opprettet, t.forsokt_sendt, t.bekreftet_sendt, t.varsel_feilet, t.avsluttet, t.ferdig_behandlet"
        val forhaandsorienteringTidspunkter = "t.opprettet_dato, t.lest_dato, t.varsel_skal_stoppes, t.varsel_stoppet"

        val sporringer = listOf(
            "aktivitet" to """
                SELECT t.* FROM aktivitet t
                WHERE t.aktor_id = :aktorId AND ${periode.overlapper("t.opprettet_dato", "t.endret_dato")}
                ORDER BY t.aktivitet_id, t.versjon
            """,
            perAktivitet("aktivitet_brukernotifikasjon"),
            perVersjon("behandling"),
            "brukernotifikasjon" to """
                SELECT t.* FROM brukernotifikasjon t
                WHERE t.foedselsnummer = :fnr
                  AND ${periode.overlapper("LEAST($brukernotifikasjonTidspunkter)", "GREATEST($brukernotifikasjonTidspunkter)", kanVereNull = true)}
                ORDER BY t.id
            """,
            perVersjon("egenaktivitet"),
            perVersjon("eksternaktivitet"),
            "forhaandsorientering" to """
                SELECT t.* FROM forhaandsorientering t
                WHERE t.aktor_id = :aktorId
                  AND ${periode.overlapper("t.opprettet_dato", "GREATEST($forhaandsorienteringTidspunkter)")}
                ORDER BY t.opprettet_dato
            """,
            perAktivitet("gjeldende_mote_sms"),
            perVersjon("ijobb"),
            perAktivitet("kassert_aktivitet"),
            perVersjon("mote"),
            perAktivitet("mote_sms_historikk", periode.overlapper("t.sendt", "t.sendt")),
            perVersjon("sokeavtale"),
            perVersjon("stilling_fra_nav"),
            perVersjon("stillingssok"),
        )

        return sporringer.map { (tabell, sql) ->
            jdbc.query(sql, params, ResultSetExtractor { rs -> tilTabellUttrekk(tabell, rs) })!!
        }
    }

    private class Periodefilter(private val harFra: Boolean, private val harTil: Boolean) {
        fun overlapper(start: String, slutt: String, kanVereNull: Boolean = false): String {
            val betingelser = listOfNotNull(
                if (harTil) "$start < :tilEksklusiv" else null,
                if (harFra) "$slutt >= :fra" else null,
            ).map { if (kanVereNull) "COALESCE($it, TRUE)" else it }
            return if (betingelser.isEmpty()) "TRUE" else betingelser.joinToString(" AND ")
        }
    }

    private fun tilTabellUttrekk(tabell: String, rs: ResultSet): TabellUttrekk {
        val metaData = rs.metaData
        val kolonner = (1..metaData.columnCount).map { metaData.getColumnName(it) }
        val konverterere = (1..metaData.columnCount).map { kolonneKonverterer(metaData, it) }
        val rader = ArrayList<ArrayNode>()
        while (rs.next()) {
            val rad = nodeFactory.arrayNode(konverterere.size)
            konverterere.forEachIndexed { index, konverter -> konverter(rs, index + 1, rad) }
            rader.add(rad)
        }
        return TabellUttrekk(navn = tabell, kolonner = kolonner, rader = rader)
    }

    private fun kolonneKonverterer(metaData: ResultSetMetaData, kolonne: Int): (ResultSet, Int, ArrayNode) -> Unit {
        val typeNavn = metaData.getColumnTypeName(kolonne).lowercase()
        return when (metaData.getColumnType(kolonne)) {
            Types.TIMESTAMP_WITH_TIMEZONE -> { rs, i, rad -> rad.addString(rs.getObject(i, OffsetDateTime::class.java)) }
            Types.TIMESTAMP ->
                if (typeNavn == "timestamptz") { rs, i, rad -> rad.addString(rs.getObject(i, OffsetDateTime::class.java)) }
                else { rs, i, rad -> rad.addString(rs.getObject(i, LocalDateTime::class.java)) }
            Types.DATE -> { rs, i, rad -> rad.addString(rs.getObject(i, LocalDate::class.java)) }
            else -> { rs, i, rad -> rad.addVerdi(rs.getObject(i)) }
        }
    }

    private fun ArrayNode.addString(verdi: Any?) {
        if (verdi == null) addNull() else add(verdi.toString())
    }

    private fun ArrayNode.addVerdi(verdi: Any?) {
        when (verdi) {
            null -> addNull()
            is String -> add(verdi)
            is Boolean -> add(verdi)
            is Short -> add(verdi.toInt())
            is Int -> add(verdi)
            is Long -> add(verdi)
            is BigInteger -> add(verdi)
            is BigDecimal -> add(verdi)
            is Float -> add(verdi)
            is Double -> add(verdi)
            else -> add(verdi.toString())
        }
    }

    companion object {
        private const val FETCH_SIZE = 1000
        private val nodeFactory = JsonNodeFactory.instance
    }
}
