package no.nav.veilarbaktivitet.aktivitetskort.graphql

import no.nav.common.json.JsonMapper
import no.nav.veilarbaktivitet.SpringBootTestBase
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.aktivitet.domain.Motedeltaker
import no.nav.veilarbaktivitet.aktivitet.domain.MotedeltakerRolle
import no.nav.veilarbaktivitet.aktivitet.dto.AktivitetTypeDTO
import no.nav.veilarbaktivitet.aktivitet.dto.PlanlagtMoteDto
import no.nav.veilarbaktivitet.mock_nav_modell.BrukerOptions
import no.nav.veilarbaktivitet.mock_nav_modell.MockVeileder
import no.nav.veilarbaktivitet.oppfolging.periode.SisteOppfolgingsperiodeV1
import no.nav.veilarbaktivitet.testutils.AktivitetDataTestBuilder
import no.nav.veilarbaktivitet.testutils.AktivitetDtoTestBuilder
import no.nav.veilarbaktivitet.util.DateUtils
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.*

class AktivitetskortControllerTest: SpringBootTestBase() {

    private val mockBruker by lazy { navMockService.createBruker() }
    private val mockVeileder: MockVeileder by lazy { navMockService.createVeileder(mockBruker) }

    private val planlagteMoterQuery = """
        query(${'$'}fnr: String!) {
            planlagteMoter(fnr: ${'$'}fnr) { id, fraDato }
        }
    """.trimIndent().replace("\n", "")

    @Test
    fun `bruker og veileder kan hente neste planlagte mote med id og dato`() {
        val fraDato = Date.from(Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.MILLIS))
        val mote = aktivitetDAO.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet().withAktorId(mockBruker.aktorId).withFraDato(fraDato)
        )

        listOf(mockBruker, mockVeileder).forEach { innlogget ->
            val result = aktivitetTestService.queryAktivitetskort(mockBruker, innlogget, planlagteMoterQuery)
            assertThat(result.errors).isNull()
            assertThat(result.data?.planlagteMoter?.firstOrNull()?.id).isEqualTo(mote.id.toString())
            assertThat(result.data?.planlagteMoter?.firstOrNull()?.fraDato?.toInstant()).isEqualTo(fraDato.toInstant())
        }
    }

    @Test
    fun `returnerer tom liste nar bruker ikke har planlagte moter`() {
        val result = aktivitetTestService.queryAktivitetskort(mockBruker, mockBruker, planlagteMoterQuery)
        assertThat(result.errors).isNull()
        assertThat(result.data?.planlagteMoter).isEmpty()
    }

    @Test
    fun `AVBRUTT mote med fremtidig fraDato returneres ikke som planlagt`() {
        aktivitetDAO.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(mockBruker.aktorId)
                .withFraDato(Date.from(Instant.now().plusSeconds(3600)))
                .withStatus(AktivitetStatus.AVBRUTT)
        )

        val result = aktivitetTestService.queryAktivitetskort(mockBruker, mockBruker, planlagteMoterQuery)

        assertThat(result.errors).isNull()
        assertThat(result.data).isNotNull()
        assertThat(result.data?.planlagteMoter).isEmpty()
    }

    @Test
    fun `veileder uten persontilgang kan ikke hente planlagte moter`() {
        val annenBruker = navMockService.createHappyBruker()

        val result = aktivitetTestService.queryAktivitetskort(annenBruker, mockVeileder, planlagteMoterQuery)

        assertThat(result.data?.planlagteMoter).isNull()
        assertThat(result.errors!!.first().message).isEqualTo("Ikke tilgang")
    }

    @Test
    fun `ekstern bruker henter egne moter selv om et annet fnr sendes inn`() {
        val annenBruker = navMockService.createHappyBruker()
        val egetMote = aktivitetDAO.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(mockBruker.aktorId)
                .withFraDato(Date.from(Instant.now().plusSeconds(3600)))
        )
        aktivitetDAO.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(annenBruker.aktorId)
                .withFraDato(Date.from(Instant.now().plusSeconds(1800)))
        )

        val result = aktivitetTestService.queryAktivitetskort(annenBruker, mockBruker, planlagteMoterQuery)
        assertThat(result.errors).isNull()
        assertThat(result.data?.planlagteMoter?.firstOrNull()?.id).isEqualTo(egetMote.id.toString())
    }

    @Test
    fun `kontorsperrede moter skjules og synliger mote returneres`() {
        val kvpBruker = navMockService.createBruker(
            BrukerOptions.happyBruker().toBuilder().erUnderKvp(true).build()
        )
        val veileder = navMockService.createVeilederMedNasjonalTilgang()
        val veilederMedKontortilgang = navMockService.createVeileder(kvpBruker)
        val fraDato = Date.from(Instant.now().plusSeconds(3600))
        val skjult = aktivitetTestService.opprettAktivitetViaHttp(
            kvpBruker,
            veilederMedKontortilgang,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .toBuilder().fraDato(fraDato).tilDato(Date(fraDato.time + 60_000)).build(),
        )
        val utenSynligeMoter = aktivitetTestService.queryAktivitetskort(kvpBruker, veileder, planlagteMoterQuery)
        assertThat(utenSynligeMoter.errors).isNull()
        assertThat(utenSynligeMoter.data?.planlagteMoter).isEmpty()

        val synlig = aktivitetDAO.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(kvpBruker.aktorId).withFraDato(Date(fraDato.time + 120_000))
        )
        val result = aktivitetTestService.queryAktivitetskort(kvpBruker, veileder, planlagteMoterQuery)
        assertThat(result.errors).isNull()
        assertThat(result.data?.planlagteMoter?.firstOrNull()?.id).isEqualTo(synlig.id.toString())

        val egetResultat = aktivitetTestService.queryAktivitetskort(kvpBruker, kvpBruker, planlagteMoterQuery)
        assertThat(egetResultat.errors).isNull()
        assertThat(egetResultat.data?.planlagteMoter?.firstOrNull()?.id).isEqualTo(skjult.id)
    }

    private val ikkeFerdigstilteMoterEllerReferaterQuery = """
        query(${'$'}fnr: String!) {
            ikkeFerdigstilteMoterEllerReferater(fnr: ${'$'}fnr) { id, fraDato, kontorsperreEnhetId }
        }
    """.trimIndent().replace("\n", "")

    @Test
    fun `henter ikke ferdigstilte moter og referater med tidligere startdato og kontorsperre`() {
        val enhetId = "1234"
        val kvpBruker = navMockService.createBruker(
            BrukerOptions.happyBruker().toBuilder()
                .erUnderKvp(true).oppfolgingsenhet(enhetId).build()
        )
        val veileder = navMockService.createVeileder(kvpBruker)
        val fraDato = Instant.now().minusSeconds(86_400).truncatedTo(ChronoUnit.MILLIS)
        val forventedeAktiviteter = listOf(AktivitetTypeDTO.MOTE, AktivitetTypeDTO.SAMTALEREFERAT)
            .mapIndexed { index, type ->
                val start = fraDato.plusSeconds(index * 60L)
                val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(
                    kvpBruker,
                    veileder,
                    AktivitetDtoTestBuilder.nyAktivitet(type).toBuilder()
                        .fraDato(Date.from(start))
                        .tilDato(Date.from(start.plusSeconds(60)))
                        .status(if (index == 0) AktivitetStatus.PLANLAGT else AktivitetStatus.GJENNOMFORES)
                        .build(),
                )
                PlanlagtMoteDto(aktivitet.id, start.atZone(ZoneOffset.UTC), enhetId)
            }

        val result = aktivitetTestService.queryAktivitetskort(
            kvpBruker, veileder, ikkeFerdigstilteMoterEllerReferaterQuery
        )

        assertThat(result.errors).isNull()
        assertThat(result.data?.ikkeFerdigstilteMoterEllerReferater)
            .isNotNull()
            .containsExactlyElementsOf(forventedeAktiviteter)
    }

    @Test
    fun `henter ikke ferdigstilte moter og referater uten kontorsperre med null enhetId`() {
        val fraDato = Instant.now().minusSeconds(86_400).truncatedTo(ChronoUnit.MILLIS)
        val forventedeAktiviteter = listOf(
            AktivitetDataTestBuilder.nyMoteAktivitet(),
            AktivitetDataTestBuilder.nySamtaleReferat(),
        ).mapIndexed { index, aktivitet ->
            val start = fraDato.plusSeconds(index * 60L)
            val opprettet = aktivitetDAO.opprettNyAktivitet(
                aktivitet.withAktorId(mockBruker.aktorId)
                    .withStatus(AktivitetStatus.PLANLAGT)
                    .withFraDato(Date.from(start))
                    .withKontorsperreEnhetId(null)
            )
            PlanlagtMoteDto(opprettet.id.toString(), start.atZone(ZoneOffset.UTC), null)
        }

        val result = aktivitetTestService.queryAktivitetskort(
            mockBruker, mockVeileder, ikkeFerdigstilteMoterEllerReferaterQuery
        )

        assertThat(result.errors).isNull()
        assertThat(result.data?.ikkeFerdigstilteMoterEllerReferater)
            .isNotNull()
            .containsExactlyElementsOf(forventedeAktiviteter)
    }

    @Test
    fun `henter bare ikke ferdigstilte moter og referater med blandet kontorsperre`() {
        val fraDato = Instant.now().minusSeconds(86_400).truncatedTo(ChronoUnit.MILLIS)
        val veileder = navMockService.createVeilederMedNasjonalTilgang()
        val forventedeAktiviteter = listOf(
            AktivitetDataTestBuilder.nyMoteAktivitet(),
            AktivitetDataTestBuilder.nySamtaleReferat(),
        ).mapIndexed { index, aktivitet ->
            val start = fraDato.plusSeconds(index * 120L)
            aktivitetDAO.opprettNyAktivitet(
                aktivitet.withAktorId(mockBruker.aktorId)
                    .withStatus(AktivitetStatus.PLANLAGT)
                    .withFraDato(Date.from(start))
                    .withKontorsperreEnhetId(mockBruker.oppfolgingsenhet)
            )
            val synligStart = start.plusSeconds(60)
            val synlig = aktivitetDAO.opprettNyAktivitet(
                aktivitet.withAktorId(mockBruker.aktorId)
                    .withStatus(AktivitetStatus.GJENNOMFORES)
                    .withFraDato(Date.from(synligStart))
                    .withKontorsperreEnhetId(null)
            )
            PlanlagtMoteDto(synlig.id.toString(), synligStart.atZone(ZoneOffset.UTC), null)
        }

        val result = aktivitetTestService.queryAktivitetskort(
            mockBruker, veileder, ikkeFerdigstilteMoterEllerReferaterQuery
        )

        assertThat(result.errors).isNull()
        assertThat(result.data?.ikkeFerdigstilteMoterEllerReferater)
            .isNotNull()
            .containsExactlyElementsOf(forventedeAktiviteter)
    }

    @Test
    fun `returnerer tom liste nar alle ikke ferdigstilte moter og referater er kontorsperret uten enhetstilgang`() {
        val veileder = navMockService.createVeilederMedNasjonalTilgang()
        listOf(
            AktivitetDataTestBuilder.nyMoteAktivitet(),
            AktivitetDataTestBuilder.nySamtaleReferat(),
        ).forEach { aktivitet ->
            aktivitetDAO.opprettNyAktivitet(
                aktivitet.withAktorId(mockBruker.aktorId)
                    .withStatus(AktivitetStatus.PLANLAGT)
                    .withFraDato(Date.from(Instant.now().minusSeconds(86_400)))
                    .withKontorsperreEnhetId(mockBruker.oppfolgingsenhet)
            )
        }

        val result = aktivitetTestService.queryAktivitetskort(
            mockBruker, veileder, ikkeFerdigstilteMoterEllerReferaterQuery
        )

        assertThat(result.errors).isNull()
        assertThat(result.data?.ikkeFerdigstilteMoterEllerReferater).isNotNull().isEmpty()
    }

    @Test
    fun `returnerer tom liste nar bruker ikke har uferdige moter eller referater`() {
        val result = aktivitetTestService.queryAktivitetskort(
            mockBruker, mockVeileder, ikkeFerdigstilteMoterEllerReferaterQuery
        )

        assertThat(result.errors).isNull()
        assertThat(result.data?.ikkeFerdigstilteMoterEllerReferater).isNotNull().isEmpty()
    }

    @Test
    fun `skal gruppere pa oppfolgingsperiode (bruker)`() {
        // Escaping $ does not work in multiline strings so use variable instead
        val fnrParam = "\$fnr"
        val query = """
            query($fnrParam: String!) {
                perioder(fnr: $fnrParam) { 
                    id,
                    start,
                    slutt,
                    aktiviteter {
                        id,
                        opprettetDato
                    }
                }
            }
        """.trimIndent().replace("\n", "")

        val gammelPeriodeId = UUID.randomUUID()
        val gammelperiodeStart = mockBruker.oppfolgingsperioder.first().startTid.minusYears(1)
        val gammelperiodeSlutt = gammelperiodeStart
        val nyPeriode = mockBruker.oppfolgingsperiodeId
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
            .toBuilder().oppfolgingsperiodeId(gammelPeriodeId).build()
        aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, jobbAktivitet)
        val aktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.EGEN)
            .toBuilder().oppfolgingsperiodeId(nyPeriode).build()
        aktivitetTestService.upsertOppfolgingsperiode(SisteOppfolgingsperiodeV1.builder()
            .uuid(gammelPeriodeId)
            .aktorId(mockBruker.aktorId.get())
            .startDato(gammelperiodeStart)
            .sluttDato(gammelperiodeSlutt)
            .build()
        )
        aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, aktivitet)
        val result = aktivitetTestService.queryAktivitetskort(mockBruker, mockBruker, query)
        val nyestePeriode = result.data?.perioder?.first()
        val gammelPeriode = result.data?.perioder?.last()
        assertThat(result.errors).isNull()
        assertThat(result.data?.perioder).hasSize(2)
        assertThat(nyestePeriode?.start).isCloseTo(mockBruker.oppfolgingsperioder.first().startTid, within(1, ChronoUnit.MILLIS))
        assertThat(nyestePeriode?.slutt).isNull()
        assertThat(gammelPeriode?.start).isCloseTo(gammelperiodeStart, within(1, ChronoUnit.MILLIS))
        assertThat(gammelPeriode?.slutt).isCloseTo(gammelperiodeSlutt, within(1, ChronoUnit.MILLIS))
    }

    @Test
    fun `skal funke for veileder`() {
        // Escaping $ does not work in multiline strings so use variable instead
        val fnrParam = "\$fnr"
        val query = """
            query($fnrParam: String!) {
                perioder(fnr: $fnrParam) { 
                    id,
                    aktiviteter {
                        id
                    }
                }
            }
        """.trimIndent().replace("\n", "")
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
        aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockVeileder, jobbAktivitet)
        val result = aktivitetTestService.queryAktivitetskort(mockBruker, mockVeileder, query)
        assertThat(result.errors).isNull()
        assertThat(result.data?.perioder).hasSize(1)
    }

    @Test
    fun `veileder skal ikke ha tilgang til aktiviteter hvis ikke tilgang på bruker`() {
        val bruker = navMockService.createHappyBruker()
        // Escaping $ does not work in multiline strings so use variable instead
        val fnrParam = "\$fnr"
        val query = """
            query($fnrParam: String!) {
                perioder(fnr: $fnrParam) { 
                    id,
                    aktiviteter { id }
                }
            }
        """.trimIndent().replace("\n", "")
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
        aktivitetTestService.opprettAktivitetViaHttp(bruker, bruker, jobbAktivitet)
        val result = aktivitetTestService.queryAktivitetskort(bruker, mockVeileder, query)
        assertThat(result.data?.perioder).isNull()
        assertThat(result.errors!!.first().message).isEqualTo("Ikke tilgang")
    }

    @Test
    fun `veileder skal ikke ha tilgang på kvp aktiviteter hvis ikke tilgang på enhet`() {
        val kvpBruker = navMockService.createBruker(
            BrukerOptions.happyBruker().toBuilder()
                .erUnderKvp(true)
                .build()
        )
        val veileder = navMockService.createVeilederMedNasjonalTilgang()
        // Escaping $ does not work in multiline strings so use variable instead
        val fnrParam = "\$fnr"
        val query = """
            query($fnrParam: String!) {
                perioder(fnr: $fnrParam) { 
                    id,
                    aktiviteter { id }
                }
            }
        """.trimIndent().replace("\n", "")
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
        aktivitetTestService.opprettAktivitetViaHttp(kvpBruker, kvpBruker, jobbAktivitet)
        val result = aktivitetTestService.queryAktivitetskort(kvpBruker, veileder, query)
        assertThat(result.data?.perioder?.firstOrNull()?.aktiviteter).isEmpty()
        assertThat(result.errors).isNull()
    }

    @Test
    fun `skal serialisere feil`() {
        val fnrParam = "\$fnr"
        val query = """
            query($fnrParam: String!) {
                lol
            }
        """.trimIndent().replace("\n", "")
        val result = aktivitetTestService.queryAktivitetskort(mockBruker, mockBruker, query)
        assertThat(result.errors).hasSize(2)
        assertThat(result.errors?.get(0)?.message?.contains("Field 'lol' in type 'Query' is undefined")).isTrue()
        assertThat(result.errors?.get(1)?.message?.contains("Validation error (UnusedVariable) : Unused variable 'fnr'")).isTrue()
        assertThat(result.data).isNull()
    }

    @Test
    fun `Skal gi bad request når man endrer status på en fullført aktivitet`() {
        val aktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE).setStatus(AktivitetStatus.FULLFORT)
        val opprettetAktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockVeileder, aktivitet)

        val result = mockVeileder
            .createRequest(mockBruker)
            .body(opprettetAktivitet)
            .put("http://localhost:$port/veilarbaktivitet/api/aktivitet/${opprettetAktivitet.id}/status")

        assertThat(result.statusCode).isEqualTo(400)
        assertThat(result.body.asString()).isEqualTo(
            """
            {"message":"Kan ikke endre aktivitet i en ferdig status","statusCode":400}
        """.trimIndent()
        )
    }

    @Test
    fun `skal kunne hente eier av aktivitetskort`() {
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
            .toBuilder().oppfolgingsperiodeId(mockBruker.oppfolgingsperiodeId).build()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, jobbAktivitet)
        val aktivitetIdParam = "\$aktivitetId"
        val query = """
            query($aktivitetIdParam: String!) {
                aktivitet(aktivitetId: $aktivitetIdParam) {
                   tittel                   
                },
                eier(aktivitetId: $aktivitetIdParam) {
                    fnr
                }
            }
        """.trimIndent().replace("\n", "")
        val result = aktivitetTestService.queryHentEier(mockVeileder , query, aktivitet.id)
        assertThat(result.errors).isNull()
        assertThat(result.data?.eier).isNotNull()
        assertThat(result.data?.eier?.fnr).isEqualTo(mockBruker.fnr)
    }

    @Test
    fun `skal kunne hente historikk`() {
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
            .toBuilder().oppfolgingsperiodeId(mockBruker.oppfolgingsperiodeId).build()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, jobbAktivitet)
        aktivitetTestService.oppdaterAktivitetStatus(mockBruker, mockVeileder, aktivitet, AktivitetStatus.GJENNOMFORES)
        val aktivitetIdParam = "\$aktivitetId"
        val query = """
            query($aktivitetIdParam: String!) {
                aktivitet(aktivitetId: $aktivitetIdParam) {
                    historikk {
                        endringer {
                            endretAvType,
                            endretAv,
                            tidspunkt,
                            beskrivelseForVeileder,
                            beskrivelseForBruker,
                            beskrivelseForArkiv,
                        }
                    }
                }
            }
        """.trimIndent().replace("\n", "")
        val result = aktivitetTestService.queryHistorikk(mockBruker, mockBruker, query, aktivitet.id)
        assertThat(result.errors).isNull()
        assertThat(result.data?.aktivitet?.historikk).isNotNull()
        assertThat(result.data?.aktivitet?.historikk?.endringer).hasSize(2)
    }

    @Test
    fun `skal ikke eksponere portefolje offset uten admin scope`() {
        val aktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
            .toBuilder().oppfolgingsperiodeId(mockBruker.oppfolgingsperiodeId).build()
        val opprettetAktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, aktivitet)
        val aktivitetIdParam = "\$aktivitetId"
        val query = """
            query($aktivitetIdParam: String!) {
                aktivitet(aktivitetId: $aktivitetIdParam) {
                    portefoljeKafkaOffsetAiven
                }
            }
        """.trimIndent().replace("\n", "")
        val result = aktivitetTestService.queryHistorikk(mockBruker, mockVeileder, query, opprettetAktivitet.id)
        assertThat(result.errors).isNull()
        assertThat(result.data?.aktivitet?.portefoljeKafkaOffsetAiven).isNull()
    }

    @Test
    fun `skal serialisere datoer riktig (aktivitet)`() {
        // riktig:  "2024-04-30T22:00:00.000+00:00"
        // feil:    "2024-05-01T00:00+02:00"
        val fraDatoIso = "2024-04-30T22:00:00.000+00:00"
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
            .toBuilder().oppfolgingsperiodeId(mockBruker.oppfolgingsperiodeId).fraDato(DateUtils.dateFromISO8601(fraDatoIso)).build()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, jobbAktivitet)
        aktivitetTestService.oppdaterAktivitetStatus(mockBruker, mockVeileder, aktivitet, AktivitetStatus.GJENNOMFORES)
        val aktivitetIdParam = "\$aktivitetId"
        val query = """
            query($aktivitetIdParam: String!) {
                aktivitet(aktivitetId: $aktivitetIdParam) {
                    fraDato
                }
            }
        """.trimIndent().replace("\n", "")
        val result = aktivitetTestService.queryHistorikkRaw(mockBruker, mockBruker, query, aktivitet.id)
        val resultJson = JsonMapper.defaultObjectMapper().readTree(result)
        assertThat(resultJson["errors"]).isNull()
        val fraDatoString = resultJson["data"]["aktivitet"]["fraDato"].asString()
        assertThat(fraDatoString).isEqualTo(fraDatoIso)
    }

    @Test
    fun `skal kunne lese historisk referat`() {
        val førsteReferat = "første referat"
        val andreReferat = "andre referat"
        val referatAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.SAMTALEREFERAT)
            .toBuilder().oppfolgingsperiodeId(mockBruker.oppfolgingsperiodeId).referat(førsteReferat).build()
        val førsteAktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockVeileder, referatAktivitet)
        aktivitetTestService.oppdaterReferat(førsteAktivitet.setReferat(andreReferat), mockVeileder)

        val aktivitetIdParam = "\$aktivitetId"
        val versjonParam = "\$versjon"
        val query = """
            query($aktivitetIdParam: String!, $versjonParam: String) {
                aktivitet(aktivitetId: $aktivitetIdParam, versjon: $versjonParam) {
                    referat
                }
            }
        """.trimIndent().replace("\n", "")
        val resultFørste = aktivitetTestService.queryHistorikkRaw(mockBruker, mockBruker, query, førsteAktivitet.id, førsteAktivitet.versjon)
        val resultAndre = aktivitetTestService.queryHistorikkRaw(mockBruker, mockBruker, query, førsteAktivitet.id)

        val resultJsonFørste = JsonMapper.defaultObjectMapper().readTree(resultFørste)
        assertThat(resultJsonFørste["errors"]).isNull()
        val førsteReferatActual = resultJsonFørste["data"]["aktivitet"]["referat"].asString()
        assertThat(førsteReferatActual).isEqualTo(førsteReferat)

        val resultJsonAndre = JsonMapper.defaultObjectMapper().readTree(resultAndre)
        assertThat(resultJsonAndre["errors"]).isNull()
        val andreReferatActual = resultJsonAndre["data"]["aktivitet"]["referat"].asString()
        assertThat(andreReferatActual).isEqualTo(andreReferat)
    }

    @Test
    fun `skal serialisere datoer riktig (perioder)`() {
        // riktig:  "2024-04-30T22:00:00.000+00:00"
        // feil:    "2024-05-01T00:00+02:00"
        val fraDatoIso = "2024-04-30T22:00:00.000+00:00"
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
            .toBuilder().oppfolgingsperiodeId(mockBruker.oppfolgingsperiodeId).fraDato(DateUtils.dateFromISO8601(fraDatoIso)).build()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, jobbAktivitet)
        aktivitetTestService.oppdaterAktivitetStatus(mockBruker, mockVeileder, aktivitet, AktivitetStatus.GJENNOMFORES)
        val fnrParam = "\$fnr"
        val aktivitetIdParam = "\$aktivitetId"
        val query = """
            query($fnrParam: String!, $aktivitetIdParam: String!) {
                perioder(fnr: $fnrParam) { 
                    id,
                    aktiviteter { fraDato }
                }
                aktivitet(aktivitetId: $aktivitetIdParam) {
                    fraDato
                }
            }
        """.trimIndent().replace("\n", "")
        val result = aktivitetTestService.queryAllRaw(mockBruker, mockBruker, query, aktivitet.id.toLong())
        val jsonTree = JsonMapper.defaultObjectMapper().readTree(result)
        val fraDatoStringAktivitet = jsonTree["data"]["aktivitet"]["fraDato"].asString()
        val fraDatoStringPerioder = jsonTree["data"]["perioder"][0]["aktiviteter"][0]["fraDato"].asString()
        assertThat(fraDatoStringAktivitet).isEqualTo(fraDatoStringPerioder)
        assertThat(fraDatoStringAktivitet).isEqualTo(fraDatoIso)
        assertThat(fraDatoStringPerioder).isEqualTo(fraDatoIso)
    }

    @Test
    fun `skal serialisere som zonedatetime uten EuropeOslo som suffix (historikk)`() {
        // riktig: 2024-04-30T23:00:00.000+02:00
        // feil: 2024-04-30T23:00:00.000+02:00[Europe/Oslo]
        val nyPeriode = UUID.randomUUID()
        val fraDatoIso = "2024-04-30T21:00:00.000+00:00"
        val jobbAktivitet = AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.IJOBB)
            .toBuilder().oppfolgingsperiodeId(nyPeriode).fraDato(DateUtils.dateFromISO8601(fraDatoIso)).build()
        val aktivitet = aktivitetTestService.opprettAktivitetViaHttp(mockBruker, mockBruker, jobbAktivitet)
        aktivitetTestService.oppdaterAktivitetStatus(mockBruker, mockVeileder, aktivitet, AktivitetStatus.GJENNOMFORES)
        val aktivitetIdParam = "\$aktivitetId"
        val query = """
            query($aktivitetIdParam: String!) {
                aktivitet(aktivitetId: $aktivitetIdParam) {
                    historikk {
                        endringer {
                            endretAvType,
                            endretAv,
                            tidspunkt,
                            beskrivelseForVeileder,
                            beskrivelseForBruker,
                            beskrivelseForArkiv,
                        }
                    }
                }
            }
        """.trimIndent().replace("\n", "")
        val result = aktivitetTestService.queryHistorikkRaw(mockBruker, mockBruker, query, aktivitet.id)
        val fraDatoString = JsonMapper.defaultObjectMapper().readTree(result)["data"]["aktivitet"]["historikk"]["endringer"][0]["tidspunkt"].asString()

        val matchMedTidssone = fraDatoString.matches(Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T([0-9]{2}:){2}[0-9]{2}\\.[0-9]{3}[+|-][0-9]{2}:[0-9]{2}$"))
        val matchZulu = fraDatoString.matches(Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T([0-9]{2}:){2}[0-9]{2}\\.[0-9]{3}[Z]$"))
        assertThat(matchMedTidssone || matchZulu).isTrue()
    }

    @Test
    fun `veileder skal kunne se tolkens navn i lista over møtedeltakere`() {
        val bruker = navMockService.createBruker()
        val veileder = navMockService.createVeilederMedNasjonalTilgang()
        val motedeltakereInput = listOf(
            Motedeltaker(roller = listOf(MotedeltakerRolle.VEILEDER), navn = "Veileder Veiledersen", navIdent = "Z123456"),
            Motedeltaker(roller = listOf(MotedeltakerRolle.BRUKER), navn = "Bruker Brukersen"),
            Motedeltaker(roller = listOf(MotedeltakerRolle.TOLK), navn = "Tolk Tolkesen"),
        )
        aktivitetTestService.opprettAktivitetViaHttp(
            bruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setOppfolgingsperiodeId(bruker.oppfolgingsperiodeId)
                .setMotedeltakere(motedeltakereInput)
        )

        val fnrParam = "\$fnr"
        val query = """
            query($fnrParam: String!) {
                brukersNavn(fnr: $fnrParam) {
                    fulltNavn
                }
                perioder(fnr: $fnrParam) { 
                id,
                aktiviteter {
                    motedeltakere {
                        navn
                        roller
                        navIdent
                        }
                    }                
                }
            }
        """.trimIndent().replace("\n", "")

        val result = aktivitetTestService.queryAktivitetskort(bruker, veileder, query)
        assertThat(result.data?.perioder?.firstOrNull()?.aktiviteter).hasSize(1)
        val motedeltakere = result.data?.perioder?.first()?.aktiviteter?.firstOrNull()?.motedeltakere
        assertThat(motedeltakere).hasSize(3)
        val tolk = motedeltakere?.first { it.roller.contains(MotedeltakerRolle.TOLK) }
        assertThat(tolk?.navn).isEqualTo("Tolk Tolkesen")
        assertThat(motedeltakere?.first { it.roller.contains(MotedeltakerRolle.VEILEDER) }?.navIdent).isEqualTo("Z123456")
        assertThat(result.data?.brukersNavn?.fulltNavn).isEqualTo(bruker.navn.tilFornavnMellomnavnEtternavn())
    }

    @Test
    fun `Bruker skal ikke kunne se tolkens navn i lista over møtedeltakere`() {
        val bruker = navMockService.createBruker()
        val veileder = navMockService.createVeilederMedNasjonalTilgang()
        val motedeltakereInput = listOf(
            Motedeltaker(roller = listOf(MotedeltakerRolle.VEILEDER), navn = "Veileder Veiledersen", navIdent = "Z123456"),
            Motedeltaker(roller = listOf(MotedeltakerRolle.BRUKER), navn = "Bruker Brukersen"),
            Motedeltaker(roller = listOf(MotedeltakerRolle.TOLK), navn = "Tolk Tolkesen"),
        )
        aktivitetTestService.opprettAktivitetViaHttp(
            bruker,
            veileder,
            AktivitetDtoTestBuilder.nyAktivitet(AktivitetTypeDTO.MOTE)
                .setOppfolgingsperiodeId(bruker.oppfolgingsperiodeId)
                .setMotedeltakere(motedeltakereInput)
        )

        val fnrParam = "\$fnr"
        val query = """
            query($fnrParam: String!) {
                perioder(fnr: $fnrParam) { 
                id,
                aktiviteter {
                    motedeltakere {
                        navn
                        roller
                        navIdent
                        }
                    }                
                }
            }
        """.trimIndent().replace("\n", "")

        val result = aktivitetTestService.queryAktivitetskort(bruker, bruker, query)
        assertThat(result.data?.perioder?.firstOrNull()?.aktiviteter).hasSize(1)
        val motedeltakere = result.data?.perioder?.first()?.aktiviteter?.firstOrNull()?.motedeltakere
        assertThat(motedeltakere).hasSize(3)
        val tolk = motedeltakere?.first { it.roller.contains(MotedeltakerRolle.TOLK) }
        assertThat(tolk?.navn).isEqualTo("")
        assertThat(motedeltakere?.first { it.roller.contains(MotedeltakerRolle.VEILEDER) }?.navIdent).isNull()
    }
}
