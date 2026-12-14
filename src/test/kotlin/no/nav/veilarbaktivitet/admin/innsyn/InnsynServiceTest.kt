package no.nav.veilarbaktivitet.admin.innsyn

import no.nav.common.types.identer.AktorId
import no.nav.common.types.identer.Fnr
import no.nav.veilarbaktivitet.SpringBootTestBase
import no.nav.veilarbaktivitet.aktivitet.dto.AktivitetTypeDTO
import no.nav.veilarbaktivitet.mock_nav_modell.BrukerOptions
import no.nav.veilarbaktivitet.mock_nav_modell.MockBruker
import no.nav.veilarbaktivitet.testutils.AktivitetDtoTestBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

internal class InnsynServiceTest : SpringBootTestBase() {

    @Autowired
    private lateinit var innsynService: InnsynService

    private val alleTabeller = listOf(
        "aktivitet", "aktivitet_brukernotifikasjon", "behandling", "brukernotifikasjon", "egenaktivitet",
        "eksternaktivitet", "forhaandsorientering", "gjeldende_mote_sms", "ijobb", "kassert_aktivitet", "mote",
        "mote_sms_historikk", "sokeavtale", "stilling_fra_nav", "stillingssok",
    )

    @Test
    fun `skal hente alle tabeller med kolonnenavn og rader for bruker`() {
        val bruker = navMockService.createBruker(BrukerOptions.happyBruker())
        val annenBruker = navMockService.createBruker(BrukerOptions.happyBruker())
        val mote = opprettMote(bruker)
        aktivitetTestService.opprettAktivitetViaHttp(bruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        aktivitetTestService.opprettAktivitetViaHttp(annenBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))

        val uttrekk = hent(bruker.fnr, bruker.aktorId.get(), null, null)

        assertThat(uttrekk.ident).isEqualTo(bruker.fnr)
        assertThat(uttrekk.tabeller.map { it.navn }).containsExactlyElementsOf(alleTabeller)
        val aktivitet = uttrekk.tabell("aktivitet")
        assertThat(aktivitet.kolonner).contains("aktivitet_id", "versjon", "aktor_id", "tittel", "endret_dato")
        assertThat(aktivitet.rader).hasSize(2)
        val aktorIdIndeks = aktivitet.kolonner.indexOf("aktor_id")
        assertThat(aktivitet.rader.map { it[aktorIdIndeks].asString() }).containsOnly(bruker.aktorId.get())
        assertThat(uttrekk.aktivitetIder("mote")).containsExactly(mote.id.toLong())
        assertThat(uttrekk.tabell("egenaktivitet").rader).hasSize(1)
        assertThat(uttrekk.tabell("ijobb").kolonner).contains("jobb_status", "ansettelsesforhold")
        assertThat(uttrekk.tabell("ijobb").rader).isEmpty()
    }

    @Test
    fun `skal kun hente data som overlapper med angitt periode`() {
        val bruker = navMockService.createBruker(BrukerOptions.happyBruker())
        val gammel = opprettMote(bruker)
        val ny = opprettMote(bruker)
        jdbcTemplate.update(
            "UPDATE aktivitet SET opprettet_dato = '2020-01-01 10:00', endret_dato = '2020-02-01 10:00' WHERE aktivitet_id = ?",
            gammel.id.toLong()
        )
        val fnr = bruker.fnr
        val aktorId = bruker.aktorId.get()

        val kunGammel = hent(fnr, aktorId, LocalDate.of(2020, 1, 15), LocalDate.of(2020, 1, 20))
        assertThat(kunGammel.aktivitetIder("aktivitet")).containsExactly(gammel.id.toLong())
        assertThat(kunGammel.aktivitetIder("mote")).containsExactly(gammel.id.toLong())

        assertThat(hent(fnr, aktorId, LocalDate.of(2020, 2, 1), null).aktivitetIder("aktivitet"))
            .containsExactlyInAnyOrder(gammel.id.toLong(), ny.id.toLong())
        assertThat(hent(fnr, aktorId, LocalDate.of(2020, 2, 2), null).aktivitetIder("aktivitet")).containsExactly(ny.id.toLong())
        assertThat(hent(fnr, aktorId, null, LocalDate.of(2020, 1, 1)).aktivitetIder("aktivitet")).containsExactly(gammel.id.toLong())
        assertThat(hent(fnr, aktorId, null, LocalDate.of(2019, 12, 31)).aktivitetIder("mote")).isEmpty()
    }

    private fun opprettMote(bruker: MockBruker) =
        aktivitetTestService.opprettAktivitetSomVeileder(
            navMockService.createVeileder(mockBruker = bruker), bruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
        )

    private fun hent(fnr: String, aktorId: String, fra: LocalDate?, til: LocalDate?) =
        innsynService.hentBrukerdata(Fnr.of(fnr), AktorId.of(aktorId), fra, til)

    private fun BrukerdataUttrekk.tabell(navn: String) = tabeller.first { it.navn == navn }

    private fun BrukerdataUttrekk.aktivitetIder(tabell: String): List<Long> {
        val t = tabell(tabell)
        val indeks = t.kolonner.indexOf("aktivitet_id")
        return t.rader.map { it[indeks].asLong() }
    }
}
