package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.common.json.JsonUtils
import no.nav.veilarbaktivitet.LocalDatabaseSingleton.postgres
import no.nav.veilarbaktivitet.aktivitet.AktivitetDAO
import no.nav.veilarbaktivitet.aktivitet.AktivitetService
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetData
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.SporingsData
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.spesialEndringer.ReferatEndring
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.spesialEndringer.StatusEndring
import no.nav.veilarbaktivitet.db.DbTestUtils
import no.nav.veilarbaktivitet.outbox.OutboxDao
import no.nav.veilarbaktivitet.outbox.OutboxService
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Innsender
import no.nav.veilarbaktivitet.person.Person.AktorId
import no.nav.veilarbaktivitet.testutils.AktivitetDataTestBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.reset
import org.mockito.kotlin.whenever
import org.springframework.aop.framework.ProxyFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource
import org.springframework.transaction.interceptor.TransactionInterceptor
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.ZonedDateTime
import java.util.Date

class PlanlagteMoterDatabaseTest {
    private val jdbc = NamedParameterJdbcTemplate(postgres)
    private val transactionManager = DataSourceTransactionManager(postgres)
    private val transactionTemplate = TransactionTemplate(transactionManager)
    private val aktivitetDAO = AktivitetDAO(jdbc)
    private val planlagteMoterDAO = PlanlagteMoterDAO(jdbc)
    private val publisher = mock<ApplicationEventPublisher>()
    private val oversiktenService = OversiktenService(
        mock(), mock(), mock(), mock(), aktivitetDAO,
        OutboxService(OutboxDao(jdbc), publisher, mock()), "siste-aktivitet-test"
    )
    private val aktivitetService = medTransaksjoner(
        AktivitetService(aktivitetDAO, mock(), mock(), oversiktenService, planlagteMoterDAO, mock()),
        AktivitetService::class.java
    )
    private val behandlingService = medTransaksjoner(
        PlanlagteMoterBehandlingService(planlagteMoterDAO, oversiktenService),
        PlanlagteMoterBehandlingService::class.java
    )
    private val jobb = PlanlagteMoterCronJobb(planlagteMoterDAO, behandlingService)
    private val now = Instant.now()

    @BeforeEach
    fun setup() {
        DbTestUtils.cleanupTestDb(jdbc.jdbcTemplate)
        jdbc.jdbcTemplate.update("DELETE FROM outbox")
        reset(publisher)
    }

    @Test
    fun `samtalereferat uten sluttdato leses fra aktivitetsdao og mappes til siste aktivitet meldingen`() {
        val referat = requireNotNull(transactionTemplate.execute {
            aktivitetDAO.opprettNyAktivitet(
                AktivitetDataTestBuilder.nySamtaleReferat()
                    .withAktorId(AktorId("100")).withFraDato(Date.from(now.minusSeconds(3600)))
            )
        })

        transactionTemplate.executeWithoutResult {
            oversiktenService.lagreOppdaterSisteMøteMelding(referat.aktorId, now)
        }

        val melding = JsonUtils.getMapper().readTree(meldinger().single().second)
        assertThat(melding.get("sisteSamtalereferat").get("id").asLong()).isEqualTo(referat.id)
        assertThat(melding.get("sisteGjennomforteMote").isNull).isTrue()
        assertThat(melding.get("nestePlanlagteMote").isNull).isTrue()
    }

    @Test
    fun `endring av møte lagrer den nye aktivitetsversjonen i planlagte møter`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(3600))
        val versjonVedOpprettelse = hentLagretVersjon(møte.id)

        val oppdatert = lagre(møte.withTittel("Endret møtetittel"))

        assertThat(versjonVedOpprettelse).isEqualTo(møte.versjon)
        assertThat(hentLagretVersjon(møte.id)).isEqualTo(oppdatert.versjon)
        assertThat(oppdatert.versjon).isNotEqualTo(møte.versjon)
    }

    @Test
    fun `cron publiserer en melding for endrede pågående møter og lagrer gjeldende versjoner`() {
        val første = opprettIndeksertMote("100", now.plusSeconds(3600))
        val andre = opprettIndeksertMote("100", now.plusSeconds(3600))
        val oppdatertFørste = oppdaterUtenÅEndreIndeksen(første.withTittel("Endret første møte"))
        val oppdatertAndre = oppdaterUtenÅEndreIndeksen(andre.withTittel("Endret andre møte"))

        jobb.behandleMoterSomStarterFor(now.plusSeconds(60))
        jobb.behandleMoterSomStarterFor(now.plusSeconds(60))

        assertThat(meldinger().map { it.first }).containsExactly("100")
        assertThat(hentLagretVersjon(første.id)).isEqualTo(oppdatertFørste.versjon)
        assertThat(hentLagretVersjon(andre.id)).isEqualTo(oppdatertAndre.versjon)
        assertThat(getIndekserteMoterFromDb()).containsExactlyInAnyOrder(første.id, andre.id)
    }

    @Test
    fun `publiseringsfeil beholder gammel versjon for pågående møte og retry publiserer på nytt`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(3600))
        val oppdatert = oppdaterUtenÅEndreIndeksen(møte.withTittel("Endret møte"))
        doAnswer { throw IllegalStateException("Testfeil etter utboks lagring") }.whenever(publisher)
            .publishEvent(any<OutboxService.OutboxMeldingLagretEvent>())

        assertThrows<IllegalStateException> {
            behandlingService.behandleMoterSomStarterFor(møte.aktorId, now.plusSeconds(60))
        }
        val versjonEtterFeil = hentLagretVersjon(møte.id)
        val meldingerEtterFeil = meldinger()
        reset(publisher)
        jobb.behandleMoterSomStarterFor(now.plusSeconds(60))

        assertThat(versjonEtterFeil).isEqualTo(møte.versjon)
        assertThat(meldingerEtterFeil).isEmpty()
        assertThat(hentLagretVersjon(møte.id)).isEqualTo(oppdatert.versjon)
        assertThat(meldinger().map { it.first }).containsExactly("100")
        assertThat(getIndekserteMoterFromDb()).containsExactly(møte.id)
    }

    @Test
    fun `daglig behandling publiserer en melding per aktor og sletter bare ferdige møter`() {
        val siste = opprettIndeksertMote("100", now.plusSeconds(3600))
        opprettIndeksertMote("100", now.plusSeconds(1800))
        val neste = opprettIndeksertMote("100", now.plusSeconds(7200))
        val pågående = opprettIndeksertMote("200", now.plusSeconds(5000))
        val fremtidig = opprettIndeksertMote("300", now.plusSeconds(10800))
        val tidspunkt = now.plusSeconds(4000)

        jobb.behandleMoterSomStarterFor(tidspunkt)
        jobb.behandleMoterSomStarterFor(tidspunkt)

        assertThat(getIndekserteMoterFromDb()).containsExactlyInAnyOrder(neste.id, pågående.id, fremtidig.id)
        assertThat(meldinger().map { it.first }).containsExactly("100")
        val melding = JsonUtils.getMapper().readTree(meldinger().single().second)
        assertThat(melding.get("sisteGjennomforteMote").get("id").asLong()).isEqualTo(siste.id)
        assertThat(melding.get("nestePlanlagteMote").get("id").asLong()).isEqualTo(neste.id)
        assertThat(aktivitetDAO.hentAktivitet(siste.id).status).isEqualTo(AktivitetStatus.PLANLAGT)
    }

    @Test
    fun `behandling finner nye datoer ved flytting uten kopierte datoer`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(3600))
        val flyttet = lagre(møte.withTilDato(Date.from(now.plusSeconds(86400))))

        jobb.behandleMoterSomStarterFor(now.plusSeconds(3601))
        val meldingerVedOpprinneligSlutt = meldinger()
        jobb.behandleMoterSomStarterFor(now.plusSeconds(86401))

        assertThat(meldingerVedOpprinneligSlutt).isEmpty()
        assertThat(meldinger().map { it.first }).containsExactly("100")
        assertThat(getIndekserteMoterFromDb()).isEmpty()
        assertThat(aktivitetDAO.hentAktivitet(møte.id).versjon).isEqualTo(flyttet.versjon)
    }

    @Test
    fun `oppdatering fjerner møte med passert sluttdato og registrerer det igjen når det flyttes frem`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(3600))

        val utgått = lagre(møte.withTilDato(Date.from(now.minusSeconds(60))))
        val etterUtgått = getIndekserteMoterFromDb()
        lagre(utgått.withTilDato(Date.from(now.plusSeconds(86400))))

        assertThat(etterUtgått).isEmpty()
        assertThat(getIndekserteMoterFromDb()).containsExactly(møte.id)
    }

    @Test
    fun `referatoppdatering etter sluttdato publiserer gjennomført møte selv om det fjernes fra indeksen`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(3600))
        val avsluttet = requireNotNull(transactionTemplate.execute {
            aktivitetDAO.oppdaterAktivitet(møte.withTilDato(Date.from(now.minusSeconds(60))))
        })

        aktivitetService.oppdaterReferat(
            avsluttet, ReferatEndring(
                avsluttet.id, avsluttet.versjon, SporingsData("test", Innsender.NAV, ZonedDateTime.now()),
                avsluttet.moteData!!.withReferat("Referat")
            )
        )
        jobb.behandleMoterSomStarterFor(now.plusSeconds(3601))

        val melding = JsonUtils.getMapper().readTree(meldinger().single().second)
        assertThat(melding.get("sisteGjennomforteMote").get("id").asLong()).isEqualTo(møte.id)
        assertThat(getIndekserteMoterFromDb()).isEmpty()
    }

    @Test
    fun `fullført før sluttdato publiseres umiddelbart og fjernes fra planlagte møter`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(86400))

        endreStatus(møte, AktivitetStatus.FULLFORT)
        jobb.behandleMoterSomStarterFor(now.plusSeconds(86401))

        val melding = JsonUtils.getMapper().readTree(meldinger().single().second)
        assertThat(melding.get("sisteGjennomforteMote").get("id").asLong()).isEqualTo(møte.id)
        assertThat(melding.get("nestePlanlagteMote").isNull).isTrue()
        assertThat(getIndekserteMoterFromDb()).isEmpty()
        assertThat(aktivitetDAO.hentAktivitet(møte.id).status).isEqualTo(AktivitetStatus.FULLFORT)
    }

    @Test
    fun `avbrutt før start publiseres umiddelbart og fjernes uansett dato`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(86400))

        endreStatus(møte, AktivitetStatus.AVBRUTT)

        assertThat(getIndekserteMoterFromDb()).isEmpty()
        assertThat(meldinger().single().second).isNull()
        assertThat(aktivitetDAO.hentAktivitet(møte.id).status).isEqualTo(AktivitetStatus.AVBRUTT)
    }

    @Test
    fun `behandling av gjenværende avbrutt møte publiserer tombstone og sletter indeksen`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(3600))
        transactionTemplate.executeWithoutResult {
            aktivitetDAO.oppdaterAktivitet(møte.withStatus(AktivitetStatus.AVBRUTT))
        }

        jobb.behandleMoterSomStarterFor(now.plusSeconds(3601))

        assertThat(meldinger().single().second).isNull()
        assertThat(getIndekserteMoterFromDb()).isEmpty()
    }

    @Test
    fun `et uindeksert møte blir ikke automatisk registrert av jobb eller kafka publisering`() {
        val møte = opprettMoteUtenIndeks("100", now.plusSeconds(3600))

        transactionTemplate.executeWithoutResult {
            oversiktenService.lagreOppdaterSisteMøteMelding(møte.aktorId, now)
        }
        jobb.behandleMoterSomStarterFor(now.plusSeconds(3601))

        assertThat(getIndekserteMoterFromDb()).isEmpty()
        assertThat(meldinger()).hasSize(1)
    }

    @Test
    fun `sletting av planlagte møter for avsluttet oppfølging fjerner bare denne aktorens møter`() {
        val avsluttet = opprettIndeksertMote("100", now.plusSeconds(3600))
        val annen = opprettIndeksertMote("200", now.plusSeconds(3600))

        transactionTemplate.executeWithoutResult {
            aktivitetService.slettPlanlagteMoterForAktor(avsluttet.aktorId)
            oversiktenService.sendTombstoneForSiteMøteMelding(avsluttet.aktorId)
        }
        jobb.behandleMoterSomStarterFor(now.plusSeconds(3601))

        assertThat(meldinger().map { it.first }).containsExactly("100", "200")
        assertThat(meldinger().first().second).isNull()
        assertThat(getIndekserteMoterFromDb()).isEmpty()
        assertThat(aktivitetDAO.hentAktivitet(annen.id).status).isEqualTo(AktivitetStatus.PLANLAGT)
    }

    @Test
    fun `publiseringsfeil beholder planlagte møter og retry gjentar ikke vellykkede oppdateringer`() {
        val feilet = opprettIndeksertMote("100", now.plusSeconds(3600))
        opprettIndeksertMote("200", now.plusSeconds(3600))
        doAnswer {
            val event = it.getArgument<OutboxService.OutboxMeldingLagretEvent>(0)
            if (event.key == "100") throw IllegalStateException("Testfeil etter utboks lagring")
            null
        }.whenever(publisher).publishEvent(any<OutboxService.OutboxMeldingLagretEvent>())

        jobb.behandleMoterSomStarterFor(now.plusSeconds(3601))
        val etterFeil = getIndekserteMoterFromDb()
        val meldingerEtterFeil = meldinger()
        reset(publisher)
        jobb.behandleMoterSomStarterFor(now.plusSeconds(3601))

        assertThat(etterFeil).containsExactly(feilet.id)
        assertThat(meldingerEtterFeil.map { it.first }).containsExactly("200")
        assertThat(meldinger().map { it.first }).containsExactly("200", "100")
        assertThat(getIndekserteMoterFromDb()).isEmpty()
    }

    @Test
    fun `feil ved status publisering ruller tilbake aktivitet og fjerning fra indeksen`() {
        val møte = opprettIndeksertMote("100", now.plusSeconds(86400))
        doAnswer { throw IllegalStateException("Testfeil") }.whenever(publisher)
            .publishEvent(any<OutboxService.OutboxMeldingLagretEvent>())

        assertThrows<IllegalStateException> { endreStatus(møte, AktivitetStatus.FULLFORT) }

        assertThat(getIndekserteMoterFromDb()).containsExactly(møte.id)
        assertThat(aktivitetDAO.hentAktivitet(møte.id).status).isEqualTo(AktivitetStatus.PLANLAGT)
        assertThat(meldinger()).isEmpty()
    }

    @Test
    fun `feil ved registrering av planlagt møte ruller tilbake aktivitetsoppdateringen`() {
        val møte = opprettMoteUtenIndeks("100", now.plusSeconds(3600))
        val feilendeDAO = mock<PlanlagteMoterDAO>()
        doThrow(IllegalStateException("Testfeil ved registrering")).whenever(feilendeDAO)
            .lagrePlanlagtMote(eq(møte.id), eq(møte.aktorId), any())
        val service = medTransaksjoner(
            AktivitetService(aktivitetDAO, mock(), mock(), oversiktenService, feilendeDAO, mock()),
            AktivitetService::class.java
        )

        assertThrows<IllegalStateException> {
            service.lagreOppdatertAktivitet(møte.withTilDato(Date.from(now.plusSeconds(7200))))
        }

        assertThat(aktivitetDAO.hentAktivitet(møte.id).versjon).isEqualTo(møte.versjon)
        assertThat(aktivitetDAO.hentAktivitet(møte.id).tilDato).isEqualTo(møte.tilDato)
        assertThat(getIndekserteMoterFromDb()).isEmpty()
    }

    private fun <T : Any> medTransaksjoner(target: T, type: Class<T>): T = type.cast(
        ProxyFactory(target).apply {
            isProxyTargetClass = true
            addAdvice(TransactionInterceptor().apply {
                setTransactionManager(this@PlanlagteMoterDatabaseTest.transactionManager)
                setTransactionAttributeSource(AnnotationTransactionAttributeSource())
            })
        }.proxy
    )

    private fun opprettIndeksertMote(aktorId: String, tilDato: Instant): AktivitetData =
        lagre(opprettMoteUtenIndeks(aktorId, tilDato))

    private fun opprettMoteUtenIndeks(aktorId: String, tilDato: Instant): AktivitetData {
        val møte = AktivitetDataTestBuilder.nyMoteAktivitet().withAktorId(AktorId(aktorId))
            .withFraDato(Date.from(tilDato.minusSeconds(3600))).withTilDato(Date.from(tilDato))
        return requireNotNull(transactionTemplate.execute { aktivitetDAO.opprettNyAktivitet(møte) })
    }

    private fun lagre(møte: AktivitetData): AktivitetData =
        aktivitetService.lagreOppdatertAktivitet(møte)

    private fun oppdaterUtenÅEndreIndeksen(møte: AktivitetData): AktivitetData =
        requireNotNull(transactionTemplate.execute { aktivitetDAO.oppdaterAktivitet(møte) })

    private fun hentLagretVersjon(aktivitetId: Long): Long = requireNotNull(jdbc.queryForObject(
        "SELECT versjon FROM planlagte_moter WHERE aktivitet_id = :id",
        mapOf("id" to aktivitetId), Long::class.javaObjectType
    ))

    private fun endreStatus(møte: AktivitetData, status: AktivitetStatus) {
        aktivitetService.oppdaterStatus(
            møte, StatusEndring(møte.id, møte.versjon, SporingsData("test", Innsender.NAV, ZonedDateTime.now()), status, null)
        )
    }

    private fun getIndekserteMoterFromDb(): List<Long> = jdbc.query(
        "SELECT aktivitet_id FROM planlagte_moter ORDER BY aktivitet_id", emptyMap<String, Any>()
    ) { rs, _ -> rs.getLong("aktivitet_id") }

    private fun meldinger(): List<Pair<String, String?>> = jdbc.query(
        "SELECT key, payload FROM outbox WHERE topic = :topic ORDER BY id", mapOf("topic" to "siste-aktivitet-test")
    ) { rs, _ -> rs.getString("key") to rs.getString("payload") }
}
