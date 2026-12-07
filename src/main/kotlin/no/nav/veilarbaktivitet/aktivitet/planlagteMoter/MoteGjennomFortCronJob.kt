package no.nav.veilarbaktivitet.aktivitet.planlagteMoter

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import no.nav.veilarbaktivitet.aktivitet.PlanlagteMoterDAO
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Service
class MoteGjennomFortCronJob(
    val planlagteMoterDAO: PlanlagteMoterDAO,
    val oversiktenService: OversiktenService,
    val transaction: TransactionTemplate
) {

    val batchSize = 500

    @Scheduled(cron = "0 */2 * * * *", zone = "Europe/Oslo")
    @SchedulerLock(name = "planlagte_moter", lockAtLeastFor = "PT1M", lockAtMostFor = "PT4H") // TODO: endre til lockAtLeastFor = "PT2H" før prodsetting
    fun behandlePlanlagteMoter() {
        handterPlanlagteMoterHvorTidspunktErPassert(Instant.now())
    }

    fun handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt: Instant) {
        generateSequence {
            planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(tidspunkt, batchSize, 0)
                .takeIf { it.isNotEmpty() }
        }.forEach { batch ->
            batch.forEach {
                handterPlanlagtMoteHvorTidspunktErPassert(Person.aktorId(it.aktorId.get()), it.id, tidspunkt)
            }
        }
    }

    fun handterPlanlagtMoteHvorTidspunktErPassert(aktorId: Person.AktorId, aktivitetId: Long, tidspunkt: Instant) {
        transaction.execute {
            if (planlagteMoterDAO.slettPlanlagtMoteHvisTidspunktErPassert(aktivitetId, tidspunkt)) {
                oversiktenService.lagreOppdaterSisteMøteMelding(aktorId)
            }
        }
    }

}