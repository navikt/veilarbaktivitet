package no.nav.veilarbaktivitet.arkivering.mapper

import no.nav.veilarbaktivitet.aktivitet.Historikk
import no.nav.veilarbaktivitet.aktivitet.domain.Motedeltaker
import no.nav.veilarbaktivitet.aktivitet.domain.MotedeltakerRolle
import no.nav.veilarbaktivitet.aktivitetskort.dto.aktivitetskort.Attributt
import no.nav.veilarbaktivitet.arkivering.Stil
import no.nav.veilarbaktivitet.person.Innsender
import no.nav.veilarbaktivitet.stilling_fra_nav.CvKanDelesData
import no.nav.veilarbaktivitet.testutils.AktivitetDataTestBuilder
import no.nav.veilarbaktivitet.testutils.AktivitetTypeDataTestBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.sql.Date
import java.time.Instant

class LestAktivitetDtoArkivPayloadTest {

    @Test
    fun `toArkivPayload skal bruke riktige møte-felter i detaljer`() {
        val mote = AktivitetDataTestBuilder.nyMoteAktivitet()
            .toArkivPayload(null, Historikk(emptyList()))
        assertThat(mote.detaljer.map { it.tittel })
            .containsExactly(
                "Dato",
                "Klokkeslett",
                "Møteform",
                "Varighet",
                "Møtested eller annen praktisk informasjon",
                "Hensikt med møtet",
                "Forberedelser til møtet",
                "Samtalereferat"
            )
    }

    @Test
    fun `Møte uten fraDato eller tilDato skal ikke feile`() {
        val utenFraDato = AktivitetDataTestBuilder.nyMoteAktivitet().withFraDato(null)
            .toArkivPayload(null, Historikk(emptyList()))
        val utenTilDato = AktivitetDataTestBuilder.nyMoteAktivitet().withTilDato(null)
            .toArkivPayload(null, Historikk(emptyList()))

        assertThat(utenFraDato.detaljer.find { it.tittel == "Varighet" }?.tekst).isNull()
        assertThat(utenTilDato.detaljer.find { it.tittel == "Varighet" }?.tekst).isNull()
    }

    @Test
    fun `For møtekort skal også deltakere mappes`() {
        val møtedata = AktivitetTypeDataTestBuilder.moteData().withMotedeltakere(
            listOf(
                Motedeltaker(navn = "Bruker Brukersen", roller = listOf(MotedeltakerRolle.BRUKER)),
                Motedeltaker(navn = "Sjef Sjefesen", roller = listOf(MotedeltakerRolle.ARBEIDSGIVER, MotedeltakerRolle.MENTOR_FADDER)),
                Motedeltaker(navn = "Veileder Veiledersen", roller = listOf(MotedeltakerRolle.VEILEDER)),
                Motedeltaker(navn = "Tolk Tolkesen", roller = listOf(MotedeltakerRolle.TOLK))
            )
        )
        val møte = AktivitetDataTestBuilder.nyMoteAktivitet().withMoteData(møtedata)

        val arkivPayload = møte.toArkivPayload(null, Historikk(emptyList()))

        val deltakerDetalj = arkivPayload.detaljer.find { it.tittel == "Deltakere" }
        assertThat(deltakerDetalj?.stil).isEqualTo(Stil.HEL_LINJE)
        assertThat(deltakerDetalj?.tekst).isEqualTo("""
            Bruker Brukersen (Bruker)
            Sjef Sjefesen (Arbeidsgiver, Mentor/Fadder)
            Veileder Veiledersen (Veileder)
            Tolk
        """.trimIndent())
    }

    @Test
    fun `For møtekort uten deltakere skal det ikke lages detalj for deltakere`() {
        val møtedata = AktivitetTypeDataTestBuilder.moteData().withMotedeltakere(emptyList())
        val møte = AktivitetDataTestBuilder.nyMoteAktivitet().withMoteData(møtedata)

        val arkivPayload = møte.toArkivPayload(null, Historikk(emptyList()))

        val deltakerDetalj = arkivPayload.detaljer.find { it.tittel == "Deltakere" }
        assertThat(deltakerDetalj).isNull()
    }

    @Test
    fun `Samtalereferat har riktige felt`() {
        val mote = AktivitetDataTestBuilder.nySamtaleReferat()
            .toArkivPayload(null, Historikk(emptyList()))
        assertThat(mote.detaljer.map { it.tittel })
            .containsExactly(
                "Dato",
                "Møteform",
                "Samtalereferat",
            )
    }

    @Test
    fun `Stilling har riktige felt`() {
        val mote = AktivitetDataTestBuilder.nyttStillingssok()
            .toArkivPayload(null, Historikk(emptyList()))
        assertThat(mote.detaljer.map { it.tittel })
            .containsExactly(
                "Fra dato",
                "Frist",
                "Arbeidsgiver",
                "Kontaktperson",
                "Arbeidssted",
                "Beskrivelse",
                "Lenke til stillingsannonsen"
            )
    }

    @Test
    fun `Stilling fra NAV har riktige felt`() {
        val mote = AktivitetDataTestBuilder.nyStillingFraNav().toArkivPayload(null, Historikk(emptyList()))
        assertThat(mote.detaljer.map { it.tittel })
            .contains(
                "Arbeidsgiver",
                "Arbeidssted",
                "Svarfrist",
                "Søknadsfrist",
                "Les mer om stillingen"
            )
    }

    @Test
    fun `Stilling fra NAV lager riktig svartekst når veileder har svart ja`() {
        val mote = AktivitetDataTestBuilder.nyStillingFraNavMedCVKanDeles()
        mote.stillingFraNavData!!.cvKanDelesData =
            CvKanDelesData.builder()
                .kanDeles(true)
                .endretAvType(Innsender.NAV)
                .endretAv("Z12345")
                .avtaltDato(Date.from(Instant.parse("2022-10-04T13:23:15.321+02:00")))
                .endretTidspunkt(Date.from(Instant.parse("2022-10-06T13:23:15.321+02:00")))
                .build()

        val stillingFraNavDetaljer = mote.toStillingFraNavDetaljer()

        val svarDetalj = stillingFraNavDetaljer.find { it.tittel == "Du svarte at du er interessert" }
        assertThat(svarDetalj!!.tekst).isEqualTo("""
            Nav var i kontakt med deg 4. oktober 2022. Du sa Ja til at CV-en din deles med arbeidsgiver.
  
            Nav svarte på vegne av deg 6. oktober 2022.
  
            Arbeidsgiveren eller Nav vil kontakte deg hvis du er aktuell for stillingen.
        """.trimIndent())
    }

    @Test
    fun `Stilling fra NAV lager riktig svartekst når bruker har svart ja`() {
        val mote = AktivitetDataTestBuilder.nyStillingFraNavMedCVKanDeles()
        mote.stillingFraNavData!!.cvKanDelesData =
            CvKanDelesData.builder()
                .kanDeles(true)
                .endretAvType(Innsender.BRUKER)
                .endretAv("Bruker Brukersen")
                .avtaltDato(Date.from(Instant.parse("2022-10-04T13:23:15.321+02:00")))
                .endretTidspunkt(Date.from(Instant.parse("2022-10-06T13:23:15.321+02:00")))
                .build()

        val stillingFraNavDetaljer = mote.toStillingFraNavDetaljer()

        val svarDetalj = stillingFraNavDetaljer.find { it.tittel == "Du svarte at du er interessert" }
        assertThat(svarDetalj!!.tekst).isEqualTo("""
            Ja, og Nav kan dele CV-en min med denne arbeidsgiveren.
  
            Du svarte 6. oktober 2022.
  
            Arbeidsgiveren eller Nav vil kontakte deg hvis du er aktuell for stillingen.
        """.trimIndent())
    }


    @Test
    fun `Stilling fra NAV lager riktig svartekst når veileder har svart nei`() {
        val mote = AktivitetDataTestBuilder.nyStillingFraNavMedCVKanDeles()
        mote.stillingFraNavData!!.cvKanDelesData =
            CvKanDelesData.builder()
                .kanDeles(false)
                .endretAvType(Innsender.NAV)
                .avtaltDato(Date.from(Instant.parse("2022-10-04T13:23:15.321+02:00")))
                .endretTidspunkt(Date.from(Instant.parse("2022-10-06T13:23:15.321+02:00")))
                .build()

        val stillingFraNavDetaljer = mote.toStillingFraNavDetaljer()

        val svarDetalj = stillingFraNavDetaljer.find { it.tittel == "Du svarte at du ikke er interessert" }
        assertThat(svarDetalj!!.tekst).isEqualTo("""
            Nav var i kontakt med deg 4. oktober 2022. Du sa Nei til at CV-en din deles med arbeidsgiver.
  
            Nav svarte på vegne av deg 6. oktober 2022.
        """.trimIndent())
    }

    @Test
    fun `Stilling fra NAV lager riktig svartekst når bruker har svart nei`() {
        val mote = AktivitetDataTestBuilder.nyStillingFraNavMedCVKanDeles()
        mote.stillingFraNavData!!.cvKanDelesData =
            CvKanDelesData.builder()
                .kanDeles(false)
                .endretAvType(Innsender.BRUKER)
                .endretAv("Bruker Brukersen")
                .avtaltDato(Date.from(Instant.parse("2022-10-04T13:23:15.321+02:00")))
                .endretTidspunkt(Date.from(Instant.parse("2022-10-06T13:23:15.321+02:00")))
                .build()

        val stillingFraNavDetaljer = mote.toStillingFraNavDetaljer()

        val svarDetalj = stillingFraNavDetaljer.find { it.tittel == "Du svarte at du ikke er interessert" }
        assertThat(svarDetalj!!.tekst).isEqualTo("""
            Nei, og jeg vil ikke at Nav skal dele CV-en min med arbeidsgiveren.
  
            Du svarte 6. oktober 2022.
        """.trimIndent())
    }

    @Test
    fun `Jobbrettet egenaktivitet har riktige felt`() {
        val mote = AktivitetDataTestBuilder.nyEgenaktivitet().toArkivPayload(null, Historikk(emptyList()))
        assertThat(mote.detaljer.map { it.tittel })
            .containsExactly(
                "Fra dato",
                "Til dato",
                "Mål med aktiviteten",
                "Min huskeliste",
                "Beskrivelse",
                "Lenke"
            )
    }

    @Test
    fun `Jobbsøking (sokeavtale) egenaktivitet har riktige felt`() {
        val mote = AktivitetDataTestBuilder.nySokeAvtaleAktivitet().toArkivPayload(null, Historikk(emptyList()))
        assertThat(mote.detaljer.map { it.tittel })
            .containsExactly(
                "Fra dato",
                "Til dato",
                "Antall søknader i perioden",
                "Antall søknader i uka",
                "Beskrivelse",
            )
    }

    @Test
    fun `Behandling skal ha riktige felt`() {
        val behandling = AktivitetDataTestBuilder.nyBehandlingAktivitet().toArkivPayload(null, Historikk(emptyList()))
        assertThat(behandling.detaljer.map { it.tittel })
            .containsExactly(
                "Type behandling",
                "Behandlingssted",
                "Fra dato",
                "Til dato",
                "Mål for behandlingen",
                "Oppfølging fra Nav",
                "Beskrivelse",
            )
    }

    @Test
    fun `Eksternaktivitet skal ha riktige felt`() {
        val eksternAktivitet = AktivitetDataTestBuilder
            .nyEksternAktivitet()
            .let { it.withEksternAktivitetData(it.eksternAktivitetData!!.copy(
                detaljer = listOf(
                    Attributt("Detail label", "Detail value")
                ),
            )) }
            .toArkivPayload(null, Historikk(emptyList()))
        assertThat(eksternAktivitet.detaljer.map { it.tittel })
            .containsExactly(
                "Fra dato",
                "Til dato",
                "Detail label",
                "Beskrivelse",
            )
    }

    @Test
    fun `IJobb (jobb jeg har) skal ha riktige felt`() {
        val ijobb = AktivitetDataTestBuilder.nyIJobbAktivitet().toArkivPayload(null, Historikk(emptyList()))
        assertThat(ijobb.detaljer.map { it.tittel })
            .containsExactly(
                "Fra dato",
                "Til dato",
                "Stillingsandel",
                "Arbeidsgiver",
                "Ansettelsesforhold",
                "Beskrivelse",
            )
    }
}
