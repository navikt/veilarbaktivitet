package no.nav.veilarbaktivitet.aktivitet

import no.nav.common.types.identer.AktorId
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
import java.util.Date
import java.util.concurrent.ThreadLocalRandom

class PlanlagteMoterDAOTest {
    private val jdbc = NamedParameterJdbcTemplate(LocalDatabaseSingleton.postgres)
    private val dao = AktivitetDAO(jdbc)
    private val planlagteMoterDAO = PlanlagteMoterDAO(jdbc)
    private val aktorId = nyAktorId()
    private val tidspunkt = Date.from(Instant.parse("2026-01-01T12:00:00Z"))

    fun mote(fraDatoIMinutterFraNå: Int,
             historiskTidspunkt: Date? = null,
             status: AktivitetStatus = AktivitetStatus.PLANLAGT,
             aktorId: Person.AktorId = this.aktorId): AktivitetData {
        return AktivitetDataTestBuilder.nyMoteAktivitet()
            .withAktorId(aktorId)
            .withStatus(status)
            .withHistoriskDato(historiskTidspunkt)
            .withFraDato(Date(tidspunkt.time + fraDatoIMinutterFraNå * 60_000))
    }

    @ParameterizedTest
    @EnumSource(AktivitetStatus::class)
    fun `bare moter og samtalereferater i en ikke-ferdig status teller som planlagt`(status: AktivitetStatus) {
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

        val resultat = planlagteMoterDAO.hentPlanlagteMoterOgReferater(aktorId)

        if (status == AktivitetStatus.FULLFORT || status == AktivitetStatus.AVBRUTT) {
            assertThat(resultat).isEmpty()
        } else {
            assertThat(resultat).containsExactlyElementsOf(
                aktiviteter.map { PlanlagtMote(it.id, it.fraDato) }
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

        assertThat(planlagteMoterDAO.hentPlanlagteMoterOgReferater(aktorId))
            .containsExactlyElementsOf(
                forventedeAktiviteter.map { PlanlagtMote(it.id, it.fraDato) }
            )
        assertThat(planlagteMoterDAO.hentPlanlagteMoterOgReferater(nyAktorId()))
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

        assertThat(planlagteMoterDAO.hentPlanlagteMoterOgReferater(aktorId))
            .containsExactly(
                PlanlagtMote(skjult.id, skjult.fraDato, "1234"),
                PlanlagtMote(ogsaSkjult.id, ogsaSkjult.fraDato, "1234"),
                PlanlagtMote(synlig.id, synlig.fraDato, ),
            )
    }

    @Test
    fun `sorterer pa id nar flere moter har samme starttid`() {
        val mote = AktivitetDataTestBuilder.nyMoteAktivitet()
            .withAktorId(aktorId)
            .withFraDato(Date(tidspunkt.time + 60_000))
        val forste = dao.opprettNyAktivitet(mote)
        val andre = dao.opprettNyAktivitet(mote)

        assertThat(planlagteMoterDAO.hentPlanlagteMoterOgReferater(aktorId))
            .containsExactly(
                PlanlagtMote(forste.id, forste.fraDato),
                PlanlagtMote(andre.id, andre.fraDato),
            )
    }

    private fun nyAktorId() = Person.aktorId(
        ThreadLocalRandom.current().nextLong(1_000_000_000_000, 10_000_000_000_000).toString()
    )
}
