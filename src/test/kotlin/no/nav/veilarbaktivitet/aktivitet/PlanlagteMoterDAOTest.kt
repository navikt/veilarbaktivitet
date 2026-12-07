package no.nav.veilarbaktivitet.aktivitet

import no.nav.common.types.identer.EnhetId
import no.nav.veilarbaktivitet.LocalDatabaseSingleton
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetData
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.aktivitet.domain.PlanlagtMote
import no.nav.veilarbaktivitet.person.Person
import no.nav.veilarbaktivitet.testutils.AktivitetDataTestBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.time.Instant
import java.util.*
import java.util.concurrent.ThreadLocalRandom

class PlanlagteMoterDAOTest {
    private val jdbc = NamedParameterJdbcTemplate(LocalDatabaseSingleton.postgres)
    private val dao = AktivitetDAO(jdbc)
    private val planlagteMoterDAO = PlanlagteMoterDAO(jdbc)
    private val aktorId = nyAktorId()
    private val tidspunkt = Date.from(Instant.parse("2026-01-01T12:00:00Z"))

    fun mote(fraDatoIMinutterFraNå: Int?,
             historiskTidspunkt: Date? = null,
             status: AktivitetStatus = AktivitetStatus.PLANLAGT,
             aktorId: Person.AktorId = this.aktorId): AktivitetData {
        return AktivitetDataTestBuilder.nyMoteAktivitet()
            .withAktorId(aktorId)
            .withStatus(status)
            .withHistoriskDato(historiskTidspunkt)
            .withFraDato(fraDatoIMinutterFraNå?.let { Date(tidspunkt.time + it * 60_000) })
    }

    fun `mote med passert starttidspunkt ligger i kø og fjerner det etter behandling`() {
        val mote = dao.opprettNyAktivitet(mote(-1))

        planlagteMoterDAO.lagrePlanlagtMote(mote)

        assertThat(
            planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(tidspunkt.toInstant(), 500, 0)
                .filter { it.id == mote.id }
        ).containsExactly(planlagtMote(mote))

        val lagretVersjon = jdbc.queryForObject(
            "SELECT versjon FROM planlagte_moter WHERE aktivitet_id = :id AND aktor_id = :aktorId",
            mapOf("id" to mote.id, "aktorId" to aktorId.get()),
            Long::class.java,
        )
        assertThat(lagretVersjon).isEqualTo(mote.versjon)

        planlagteMoterDAO.slettPlanlagtMote(mote.id)

        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM planlagte_moter WHERE aktivitet_id = :id",
            mapOf("id" to mote.id),
            Long::class.java,
        )).isZero()
    }

    @Test
    fun `fremtidig mote lagres i ko men hentes ikke for tidspunktet passerer`() {
        val mote = dao.opprettNyAktivitet(mote(1))
        planlagteMoterDAO.lagrePlanlagtMote(mote)

        assertThat(
            planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(tidspunkt.toInstant(), 500, 0)
                .filter { it.id == mote.id }
        ).isEmpty()
        assertThat(
            planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(
                mote.fraDato.toInstant().plusSeconds(1), 500, 0
            ).filter { it.id == mote.id }
        ).containsExactly(planlagtMote(mote))

        planlagteMoterDAO.slettPlanlagtMote(mote.id)
    }

    @Test
    fun `møte som er flyttet til senere blir ikke slettet fra køen for tidlig`() {
        val opprinnelig = dao.opprettNyAktivitet(mote(-1))
        planlagteMoterDAO.lagrePlanlagtMote(opprinnelig)
        val kandidat = planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(tidspunkt.toInstant(), 500, 0)
            .single { it.id == opprinnelig.id }
        val flyttet = dao.oppdaterAktivitet(opprinnelig.withFraDato(mote(60).fraDato))

        planlagteMoterDAO.lagrePlanlagtMote(flyttet)

        assertThat(planlagteMoterDAO.slettPlanlagtMoteHvisTidspunktErPassert(kandidat.id, tidspunkt.toInstant())).isFalse()
        assertThat(planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(tidspunkt.toInstant(), 500, 0))
            .noneMatch { it.id == flyttet.id }
        assertThat(planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(flyttet.fraDato.toInstant().plusSeconds(1), 500, 0))
            .contains(planlagtMote(flyttet))
        assertThat(planlagteMoterDAO.slettPlanlagtMoteHvisTidspunktErPassert(flyttet.id, flyttet.fraDato.toInstant().plusSeconds(1)))
            .isTrue()

        val flyttetIgjen = dao.oppdaterAktivitet(flyttet.withFraDato(mote(120).fraDato))
        planlagteMoterDAO.lagrePlanlagtMote(flyttetIgjen)
        assertThat(planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(flyttetIgjen.fraDato.toInstant().plusSeconds(1), 500, 0))
            .contains(planlagtMote(flyttetIgjen))
    }

    @ParameterizedTest
    @EnumSource(AktivitetStatus::class)
    fun `bare moter i en ikke-ferdig status teller som planlagt`(status: AktivitetStatus) {
        val mote = dao.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(aktorId)
                .withFraDato(Date(tidspunkt.time + 60_000))
                .withStatus(status)
        )

        val resultat = planlagteMoterDAO.hentPlanlagteMoterForPerson(aktorId, tidspunkt)

        if (status == AktivitetStatus.FULLFORT || status == AktivitetStatus.AVBRUTT) {
            assertThat(resultat).isEmpty()
        } else {
            assertThat(resultat).containsExactly(planlagtMote(mote))
        }
    }

    @Test
    fun `henter bare gjeldende fremtidige uferdige moter for riktig bruker`() {
        dao.opprettNyAktivitet(mote(-1))
        dao.opprettNyAktivitet(mote(0))
        dao.opprettNyAktivitet(mote(null))
        dao.opprettNyAktivitet(mote(1, historiskTidspunkt = tidspunkt))
        dao.opprettNyAktivitet(mote(1, status = AktivitetStatus.FULLFORT))
        dao.opprettNyAktivitet(mote(1, status = AktivitetStatus.AVBRUTT))
        dao.opprettNyAktivitet(mote(1, aktorId = nyAktorId()))
        dao.opprettNyAktivitet(
            AktivitetDataTestBuilder.nySamtaleReferat().withAktorId(aktorId).withFraDato(mote(1).fraDato)
        )
        val avbrutt = dao.opprettNyAktivitet(mote(1))
        dao.oppdaterAktivitet(avbrutt.withStatus(AktivitetStatus.AVBRUTT))
        val flyttet = dao.opprettNyAktivitet(mote(1))
        val flyttetMote = dao.oppdaterAktivitet(flyttet.withFraDato(mote(10).fraDato))
        val senere = dao.opprettNyAktivitet(mote(5))
        val neste = dao.opprettNyAktivitet(mote(2).withStatus(AktivitetStatus.GJENNOMFORES))

        assertThat(planlagteMoterDAO.hentPlanlagteMoterForPerson(aktorId, tidspunkt))
            .containsExactly(
                planlagtMote(neste),
                planlagtMote(senere),
                planlagtMote(flyttetMote),
            )
        assertThat(planlagteMoterDAO.hentPlanlagteMoterForPerson(nyAktorId(), tidspunkt))
            .isEmpty()
    }

    @Test
    fun `henter alle planlagte moter uavhengig av kontorsperre`() {
        val skjult = dao.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(aktorId)
                .withFraDato(Date(tidspunkt.time + 60_000))
                .withKontorsperreEnhetId("1234")
        )
        val ogsaSkjult = dao.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(aktorId)
                .withFraDato(Date(tidspunkt.time + 90_000))
                .withKontorsperreEnhetId("1234")
        )
        val synlig = dao.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyMoteAktivitet()
                .withAktorId(aktorId)
                .withFraDato(Date(tidspunkt.time + 120_000))
        )

        assertThat(planlagteMoterDAO.hentPlanlagteMoterForPerson(aktorId, tidspunkt))
            .containsExactly(
                planlagtMote(skjult),
                planlagtMote(ogsaSkjult),
                planlagtMote(synlig),
            )
    }

    @Test
    fun `sorterer pa id nar flere moter har samme starttid`() {
        val mote = AktivitetDataTestBuilder.nyMoteAktivitet()
            .withAktorId(aktorId)
            .withFraDato(Date(tidspunkt.time + 60_000))
        val forste = dao.opprettNyAktivitet(mote)
        val andre = dao.opprettNyAktivitet(mote)

        assertThat(planlagteMoterDAO.hentPlanlagteMoterForPerson(aktorId, tidspunkt))
            .containsExactly(
                planlagtMote(forste),
                planlagtMote(andre),
            )
    }


    @ParameterizedTest
    @EnumSource(AktivitetStatus::class)
    fun `Kun ikke ferdigstilte moter og samtalereferater med status planlagt eller gjennomfører`(status: AktivitetStatus) {
        val aktiviteter = listOf(
            AktivitetDataTestBuilder.nyMoteAktivitet(),
            AktivitetDataTestBuilder.nySamtaleReferat(),
            AktivitetDataTestBuilder.nyMoteAktivitet(),
            AktivitetDataTestBuilder.nySamtaleReferat(),
        ).mapIndexed { index, aktivitet ->
            dao.opprettNyAktivitet(
                aktivitet
                    .withAktorId(aktorId)
                    .withFraDato(Date(tidspunkt.time + (index + 1) * 60_000))
                    .withStatus(status)
            )
        }

        val resultat = planlagteMoterDAO.hentIkkeFerdigstilteMoterEllerReferater(aktorId)

        if (status == AktivitetStatus.FULLFORT || status == AktivitetStatus.AVBRUTT) {
            assertThat(resultat).isEmpty()
        } else {
            assertThat(resultat).containsExactlyElementsOf(
                aktiviteter.map { planlagtMote(it) }
            )
        }
    }

    @Test
    fun `henter bare gjeldende ikke-historiske moter og referater for riktig bruker`() {
        val forventedeAktiviteter = listOf(
            AktivitetDataTestBuilder.nyMoteAktivitet(),
            AktivitetDataTestBuilder.nySamtaleReferat(),
        ).flatMap { aktivitet ->
            val planlagt = aktivitet
                .withAktorId(aktorId)
                .withStatus(AktivitetStatus.PLANLAGT)
                .withFraDato(mote(1).fraDato)

            dao.opprettNyAktivitet(planlagt.withHistoriskDato(tidspunkt))
            dao.opprettNyAktivitet(planlagt.withAktorId(nyAktorId()))

            val avbrutt = dao.opprettNyAktivitet(planlagt)
            dao.oppdaterAktivitet(avbrutt.withStatus(AktivitetStatus.AVBRUTT))

            val flyttet = dao.opprettNyAktivitet(planlagt)
            val flyttetAktivitet = dao.oppdaterAktivitet(flyttet.withFraDato(mote(10).fraDato))
            val tidligere = dao.opprettNyAktivitet(planlagt.withFraDato(mote(-1).fraDato))
            val samtidig = dao.opprettNyAktivitet(planlagt.withFraDato(tidspunkt))
            val senere = dao.opprettNyAktivitet(
                planlagt.withFraDato(mote(5).fraDato).withStatus(AktivitetStatus.GJENNOMFORES)
            )

            listOf(tidligere, samtidig, senere, flyttetAktivitet)
        }.sortedWith(compareBy({ it.fraDato }, { it.id }))

        dao.opprettNyAktivitet(
            AktivitetDataTestBuilder.nyEgenaktivitet()
                .withAktorId(aktorId)
                .withStatus(AktivitetStatus.PLANLAGT)
                .withFraDato(tidspunkt)
        )

        assertThat(planlagteMoterDAO.hentIkkeFerdigstilteMoterEllerReferater(aktorId))
            .containsExactlyElementsOf(
                forventedeAktiviteter.map { planlagtMote(it) }
            )
        assertThat(planlagteMoterDAO.hentIkkeFerdigstilteMoterEllerReferater(nyAktorId()))
            .isEmpty()
    }

    private fun planlagtMote(aktivitet: AktivitetData) = PlanlagtMote(
        aktorId = aktivitet.aktorId.otherAktorId(),
        id = aktivitet.id,
        fraDato = aktivitet.fraDato,
        kontorsperreEnhetId = aktivitet.kontorsperreEnhetId?.let { EnhetId.of(it) },
    )

    private fun nyAktorId() = Person.aktorId(
        ThreadLocalRandom.current().nextLong(1_000_000_000_000, 10_000_000_000_000).toString()
    )
}
