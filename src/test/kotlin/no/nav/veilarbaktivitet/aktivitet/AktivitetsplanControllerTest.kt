package no.nav.veilarbaktivitet.aktivitet

import no.nav.common.json.JsonUtils
import no.nav.veilarbaktivitet.SpringBootTestBase
import no.nav.veilarbaktivitet.aktivitet.domain.Motedeltaker
import no.nav.veilarbaktivitet.aktivitet.domain.MotedeltakerRolle
import no.nav.veilarbaktivitet.aktivitet.dto.AktivitetTypeDTO
import no.nav.veilarbaktivitet.mock_nav_modell.BrukerOptions
import no.nav.veilarbaktivitet.oversikten.OversiktenMelding
import no.nav.veilarbaktivitet.oversikten.OversiktenMeldingMedMetadataDAO
import no.nav.veilarbaktivitet.oversikten.UtsendingStatus
import no.nav.veilarbaktivitet.testutils.AktivitetDtoTestBuilder
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal class AktivitetsplanControllerTest: SpringBootTestBase() {

    @Autowired
    lateinit var oversiktenMeldingMedMetadataRepository: OversiktenMeldingMedMetadataDAO;

    @Autowired
    lateinit var aktivitetDAO: AktivitetDAO

    @Test
    fun veileder_skal_kunne_oprette_aktivitet() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker, veileder, AktivitetDtoTestBuilder.nyAktivitet(
                AktivitetTypeDTO.EGEN
            ).setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
        )
    }

    @Test
    fun bruker_skal_kunne_oprette_aktivitet() {
        val happyBruker = navMockService.createBruker()
        aktivitetTestService.opprettAktivitetViaHttp(happyBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
    }

    @Test
    fun bruker_skal_ikke_kunne_oprette_aktivitet_på_annen_bruker() {
        val happyBruker = navMockService.createBruker()
        val evilUser = navMockService.createBruker()
        val aktivitetPayloadJson = JsonUtils.toJson(AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN)
            .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId))
        evilUser
            .createRequest()
            .and()
            .body(aktivitetPayloadJson)
            .`when`()
            .post("http://localhost:$port/veilarbaktivitet/api/aktivitet/${happyBruker.oppfolgingsperiodeId}/ny")
            .then()
            .assertThat()
            .statusCode(HttpStatus.OK.value())
            .extract()
            .response()
        val skalVæreTom = aktivitetTestService.hentAktiviteterForFnr(happyBruker)
        Assertions.assertTrue(skalVæreTom.aktiviteter.isEmpty())
        val skalHaEnAktivitet = aktivitetTestService.hentAktiviteterForFnr(evilUser)
        Assertions.assertSame(1, skalHaEnAktivitet.aktiviteter.size)
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_opprette_aktiviteter_på_bruker() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        val aktivitetPayloadJson = JsonUtils.toJson(AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        veileder
            .createRequest(happyBruker)
            .and()
            .body(aktivitetPayloadJson)
            .`when`()
            .post("http://localhost:$port/veilarbaktivitet/api/aktivitet/${happyBruker.oppfolgingsperiodeId}/ny")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_til_bruker_med_kvp_skal_ikke_kunne_opprette_aktiviteter_på_bruker() {
        val happyBruker = navMockService.createBruker()
        val kvpOptions: BrukerOptions = happyBruker.brukerOptions.toBuilder().erUnderKvp(true).build()
        navMockService.updateBruker(happyBruker, kvpOptions)

        val veileder = navMockService.createVeilederMedNasjonalTilgang()
        val aktivitetPayloadJson = JsonUtils.toJson(AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        veileder
            .createRequest(happyBruker)
            .and()
            .body(aktivitetPayloadJson)
            .`when`()
            .post("http://localhost:$port/veilarbaktivitet/api/aktivitet/${happyBruker.oppfolgingsperiodeId}/ny")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_hente_aktiviteter_på_bruker() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        veileder
            .createRequest(happyBruker)
            .get("http://localhost:$port/veilarbaktivitet/api/aktivitet")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_hente_en_aktivitet() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(happyBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        veileder
            .createRequest(happyBruker)
            .get("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_hente_aktivitetsversjoner() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(happyBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        veileder
            .createRequest(happyBruker)
            .get("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}/versjoner")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_oppdatere_aktiviteter() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(happyBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        val aktivitetPayloadJson = JsonUtils.toJson(aktivitet)
        veileder
            .createRequest(happyBruker)
            .body(aktivitetPayloadJson)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_oppdatere_etiketter() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(happyBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        val aktivitetPayloadJson = JsonUtils.toJson(aktivitet)
        veileder
            .createRequest(happyBruker)
            .body(aktivitetPayloadJson)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}/etikett")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_oppdatere_status() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(happyBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        val aktivitetPayloadJson = JsonUtils.toJson(aktivitet)
        veileder
            .createRequest(happyBruker)
            .body(aktivitetPayloadJson)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}/status")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun veileder_uten_tilgang_skal_ikke_kunne_oppdatere_referat() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(happyBruker, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN))
        val aktivitetPayloadJson = JsonUtils.toJson(aktivitet)
        veileder
            .createRequest(happyBruker)
            .body(aktivitetPayloadJson)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}/referat")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun bruker_skal_ikke_kunne_publisere_referat() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(happyBruker, veileder, AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
            .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId))
        val aktivitetPayloadJson = JsonUtils.toJson(aktivitet)
        happyBruker
            .createRequest()
            .body(aktivitetPayloadJson)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}/referat/publiser")
            .then()
            .assertThat()
            .statusCode(HttpStatus.FORBIDDEN.value())
    }

    @Test
    fun når_udelt_referat_opprettes_så_sendes_melding_til_oversikten() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setErReferatPublisert(false)
                .setReferat(null)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
        )
        val oppdatertAktivitet = aktivitet
        oppdatertAktivitet.setReferat("Et referat")
        val aktivitetPayloadJson = JsonUtils.toJson(oppdatertAktivitet)

        veileder
            .createRequest(happyBruker)
            .body(aktivitetPayloadJson)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}/referat")
            .then()
            .assertThat()
            .statusCode(HttpStatus.OK.value())

        val meldingerTilOversikten = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes()
        assertThat(meldingerTilOversikten).hasSize(1)
        val melding = meldingerTilOversikten.first()
        assertThat(melding.fnr.get()).isEqualTo(happyBruker.fnr)
        assertThat(melding.kategori).isEqualTo(OversiktenMelding.Kategori.UDELT_SAMTALEREFERAT)
        assertThat(melding.opprettet).isCloseTo(ZonedDateTime.now(), within(1, ChronoUnit.SECONDS))
        assertThat(melding.tidspunktSendt).isNull()
        assertThat(melding.utsendingStatus).isEqualTo(UtsendingStatus.SKAL_SENDES)
    }

    @Test
    fun skal_ikke_sende_startmelding_når_referat_oppdateres() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setErReferatPublisert(false)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
                .setReferat("Et referat")
        )
        val oppdatertAktivitet = aktivitet
        oppdatertAktivitet.setReferat("Et oppdatert referat")
        val aktivitetPayloadJson = JsonUtils.toJson(oppdatertAktivitet)
        val antallMeldingerTilOversiktenFørOppdatering = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes().size

        veileder
            .createRequest(happyBruker)
            .body(aktivitetPayloadJson)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${aktivitet.id}/referat")
            .then()
            .assertThat()
            .statusCode(HttpStatus.OK.value())

        val antallMeldingerTilOversiktenEtterOppdatering = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes().size
        assertThat(antallMeldingerTilOversiktenEtterOppdatering).isEqualTo(antallMeldingerTilOversiktenFørOppdatering)
    }

    @Test
    fun når_samtalereferat_opprettes_med_referat_sendes_melding_til_oversikten() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)

        aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.SAMTALEREFERAT)
                .setErReferatPublisert(false)
                .setReferat("Et referat")
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
        )

        val antallMeldingerTilOversikten = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes().size
        assertThat(antallMeldingerTilOversikten).isEqualTo(1)
    }

    @Test
    fun når_samtalereferat_deles_med_bruker_sendes_stoppmelding_til_oversikten(){
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.SAMTALEREFERAT)
                .setErReferatPublisert(false)
                .setReferat("Et referat")
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
        )
        assertThat(oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes().size).isEqualTo(1)

        aktivitetTestService.publiserReferat(aktivitet, veileder)

        val meldingerTilOversikten = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes()
        assertThat(meldingerTilOversikten.size).isEqualTo(2)
        val sisteMelding = meldingerTilOversikten.maxBy { it.opprettet }
        assertThat(sisteMelding.operasjon).isEqualTo(OversiktenMelding.Operasjon.STOPP)
    }

    @Test
    fun når_referat_på_møte_opprettes_sendes_melding_til_oversikten() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setReferat(null)
                .setErReferatPublisert(false)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
        )

        aktivitet.setReferat("Et referat")
        aktivitetTestService.oppdaterReferat(aktivitet, veileder)

        val meldingerTilOversikten = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes()
        assertThat(meldingerTilOversikten.size).isEqualTo(1)
        val sisteMelding = meldingerTilOversikten.maxBy { it.opprettet }
        assertThat(sisteMelding.operasjon).isEqualTo(OversiktenMelding.Operasjon.START)
    }

    @Test
    fun `Ikke send melding til oversikten når samtalereferat deles når det opprettes`() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)

        aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.SAMTALEREFERAT)
                .setErReferatPublisert(true)
                .setReferat("Et referat")
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
        )

        val meldingerTilOversikten = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes()
        assertThat(meldingerTilOversikten).isEmpty()
    }

    @Test
    fun `Ikke send startmelding når allerede delt referat tømmes og fylles igjen`() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)

        // Opprett møte uten referat
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setReferat(null)
                .setErReferatPublisert(false)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
        )

        // Legg til referat - dette sender START-melding
        aktivitet.setReferat("Et referat")
        val aktivitetMedReferat = aktivitetTestService.oppdaterReferat(aktivitet, veileder)
        assertThat(oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes().size).isEqualTo(1)

        // Del referatet med bruker - dette sender STOPP-melding
        aktivitetTestService.publiserReferat(aktivitetMedReferat, veileder)
        val meldingerEtterDeling = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes()
        assertThat(meldingerEtterDeling.size).isEqualTo(2)
        assertThat(meldingerEtterDeling.maxBy { it.opprettet }.operasjon).isEqualTo(OversiktenMelding.Operasjon.STOPP)

        // Hent oppdatert aktivitet etter publisering
        val aktivitetEtterPublisering = aktivitetTestService.hentAktivitet(happyBruker, veileder, aktivitetMedReferat.id)

        // Tøm referatet
        aktivitetEtterPublisering.setReferat("")
        val aktivitetMedTomtReferat = aktivitetTestService.oppdaterReferat(aktivitetEtterPublisering, veileder)

        // Fyll inn nytt referat - skal IKKE sende ny START-melding siden referatet allerede er delt
        aktivitetMedTomtReferat.setReferat("Et nytt referat")
        aktivitetTestService.oppdaterReferat(aktivitetMedTomtReferat, veileder)

        // Verifiser at det fortsatt bare er 2 meldinger (START og STOPP fra før)
        val meldingerEtterNyttReferat = oversiktenMeldingMedMetadataRepository.hentAlleSomSkalSendes()
        assertThat(meldingerEtterNyttReferat.size).isEqualTo(2)
    }


    @Test
    fun `Skal kunne legge til møtedeltakere når man oppretter nytt møte`() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val motedeltakere = listOf(
            Motedeltaker(roller = listOf(MotedeltakerRolle.VEILEDER), navn = "Veileder Veiledersen"),
            Motedeltaker(roller = listOf(MotedeltakerRolle.BRUKER), navn = "Bruker Brukersen"),
            Motedeltaker(roller = listOf(MotedeltakerRolle.MENTOR_FADDER), navn = "Fadder Faddersen"),
        )

        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
                .setMotedeltakere(motedeltakere)
        )

        assertThat(aktivitet.motedeltakere.size).isEqualTo(3)
        assertThat(aktivitet.motedeltakere).isEqualTo(motedeltakere)
    }

    @Test
    fun `Nav-ident lagres bare for veiledere og følger møtets versjoner`() {
        val bruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(bruker)
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            bruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setOppfolgingsperiodeId(bruker.oppfolgingsperiodeId)
                .setMotedeltakere(listOf(
                    Motedeltaker(listOf(MotedeltakerRolle.VEILEDER, MotedeltakerRolle.MENTOR_FADDER), "Veileder", "Z123456"),
                    Motedeltaker(listOf(MotedeltakerRolle.BRUKER), "Bruker", "Z654321"),
                    Motedeltaker(listOf(MotedeltakerRolle.VEILEDER), "Tidligere veileder"),
                ))
        )

        assertThat(aktivitet.motedeltakere.first { it.navn == "Veileder" }.navIdent).isEqualTo("Z123456")
        assertThat(aktivitet.motedeltakere.first { it.navn == "Bruker" }.navIdent).isNull()
        val hentet = aktivitetTestService.hentAktivitet(bruker, veileder, aktivitet.id)
        assertThat(hentet.motedeltakere.first { it.navn == "Veileder" }.navIdent).isEqualTo("Z123456")
        assertThat(hentet.motedeltakere.first { it.navn == "Tidligere veileder" }.navIdent).isNull()
        val hentetAvBruker = aktivitetTestService.hentAktivitet(bruker, bruker, aktivitet.id)
        assertThat(hentetAvBruker.motedeltakere.first { it.navn == "Veileder" }.navIdent).isNull()

        aktivitet.setMotedeltakere(aktivitet.motedeltakere.map {
            if (it.navn == "Veileder") it.copy(navIdent = "Z654321") else it
        })
        val medOppdatertIdent = aktivitetTestService.oppdaterAktivitetOk(bruker, veileder, aktivitet)
        assertThat(aktivitetTestService.hentAktivitet(bruker, veileder, aktivitet.id)
            .motedeltakere.first { it.navn == "Veileder" }.navIdent).isEqualTo("Z654321")

        medOppdatertIdent.setMotedeltakere(medOppdatertIdent.motedeltakere.map {
            if (it.navn == "Veileder") it.copy(roller = listOf(MotedeltakerRolle.MENTOR_FADDER)) else it
        })
        val oppdatert = aktivitetTestService.oppdaterAktivitetOk(bruker, veileder, medOppdatertIdent)
        assertThat(oppdatert.motedeltakere.first { it.navn == "Veileder" }.navIdent).isNull()

        val versjoner = aktivitetDAO.hentAktivitetVersjoner(aktivitet.id.toLong())
        val opprinneligVersjon = versjoner.first { it.versjon.toString() == aktivitet.versjon }
        val versjonMedOppdatertIdent = versjoner.first { it.versjon.toString() == medOppdatertIdent.versjon }
        val oppdatertVersjon = versjoner.first { it.versjon.toString() == oppdatert.versjon }
        assertThat(opprinneligVersjon.moteData!!.motedeltakere.first { it.navn == "Veileder" }.navIdent).isEqualTo("Z123456")
        assertThat(versjonMedOppdatertIdent.moteData!!.motedeltakere.first { it.navn == "Veileder" }.navIdent).isEqualTo("Z654321")
        assertThat(oppdatertVersjon.moteData!!.motedeltakere.first { it.navn == "Veileder" }.navIdent).isNull()
        assertThat(opprinneligVersjon.moteData!!.motedeltakere.first { it.navn == "Bruker" }.navIdent).isNull()
    }

    @Test
    fun `Veileder skal kunne fjerne og legge til møtedeltakere på eksisterende møter`() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val aktivitetMedMøtedeltaker = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
                .setMotedeltakere(listOf(
                    Motedeltaker(roller = listOf(MotedeltakerRolle.VEILEDER), navn = "Veileder Veiledersen"),
                    Motedeltaker(roller = listOf(MotedeltakerRolle.BRUKER), navn = "Bruker Brukersen"),
                    Motedeltaker(roller = listOf(MotedeltakerRolle.MENTOR_FADDER), navn = "Fadder Faddersen"),
                ))
        )

        val møtedeltakereMedEnFjernetOgEnNy = aktivitetMedMøtedeltaker.motedeltakere
            .filter { !it.roller.contains(MotedeltakerRolle.MENTOR_FADDER) } +
                Motedeltaker(roller = listOf(MotedeltakerRolle.ARBEIDSGIVER), navn = "Arbeidsgiver Arbeidsgiversen")
        aktivitetMedMøtedeltaker.setMotedeltakere(møtedeltakereMedEnFjernetOgEnNy)
        val oppdatertAktivitet = aktivitetTestService.oppdaterAktivitetOk(happyBruker, veileder, aktivitetMedMøtedeltaker)

        assertThat(oppdatertAktivitet.motedeltakere.size).isEqualTo(3)
        val nyDeltaker = oppdatertAktivitet.motedeltakere.find { it.roller.contains(MotedeltakerRolle.ARBEIDSGIVER) }
        assertNotNull(nyDeltaker)
    }

    @Test
    fun `En møtedeltaker kan ha flere roller lagret som én deltaker`() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)

        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
                .setMotedeltakere(listOf(
                    Motedeltaker(
                        roller = listOf(MotedeltakerRolle.VEILEDER, MotedeltakerRolle.TOLK),
                        navn = "Veileder Tolkesen"
                    ),
                    Motedeltaker(roller = listOf(MotedeltakerRolle.BRUKER), navn = "Bruker Brukersen"),
                ))
        )

        assertThat(aktivitet.motedeltakere.size).isEqualTo(2)
        val deltakerMedFlereRoller = aktivitet.motedeltakere.first { it.navn == "Veileder Tolkesen" }
        assertThat(deltakerMedFlereRoller.roller)
            .containsExactlyInAnyOrder(MotedeltakerRolle.VEILEDER, MotedeltakerRolle.TOLK)
    }

    @Test
    fun `Bruker skal ikke kunne endre på møtedeltakere`() {
        val happyBruker = navMockService.createBruker()
        val veileder = navMockService.createVeileder(happyBruker)
        val aktivitetMedMøtedeltaker = aktivitetTestService.opprettAktivitetViaHttp(
            happyBruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setOppfolgingsperiodeId(happyBruker.oppfolgingsperiodeId)
                .setMotedeltakere(listOf(
                    Motedeltaker(roller = listOf(MotedeltakerRolle.VEILEDER), navn = "Veileder Veiledersen"),
                    Motedeltaker(roller = listOf(MotedeltakerRolle.BRUKER), navn = "Bruker Brukersen"),
                    Motedeltaker(roller = listOf(MotedeltakerRolle.MENTOR_FADDER), navn = "Fadder Faddersen"),
                ))
        )
        val møtedeltakereMedEnFjernetOgEnNy = aktivitetMedMøtedeltaker.motedeltakere
            .filter { !it.roller.contains(MotedeltakerRolle.MENTOR_FADDER) } +
                Motedeltaker(roller = listOf(MotedeltakerRolle.ARBEIDSGIVER), navn = "Arbeidsgiver Arbeidsgiversen")
        aktivitetMedMøtedeltaker.setMotedeltakere(møtedeltakereMedEnFjernetOgEnNy)

        happyBruker
            .createRequest()
            .and()
            .body(JsonUtils.toJson(aktivitetMedMøtedeltaker))
            .`when`()
            .put("http://localhost:" + port + "/veilarbaktivitet/api/aktivitet/" + aktivitetMedMøtedeltaker.getId())
            .then()
            .assertThat().statusCode(HttpStatus.BAD_REQUEST.value());
    }
}
