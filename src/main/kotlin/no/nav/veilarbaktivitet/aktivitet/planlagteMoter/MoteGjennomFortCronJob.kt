package no.nav.veilarbaktivitet.aktivitet.planlagteMoter

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import no.nav.veilarbaktivitet.aktivitet.PlanlagteMoterDAO
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person
import org.slf4j.LoggerFactory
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

    private val log = LoggerFactory.getLogger(javaClass)
    val batchSize = 500

    @Scheduled(cron = "0 */2 * * * *", zone = "Europe/Oslo")
    @SchedulerLock(name = "planlagte_moter", lockAtLeastFor = "PT1M", lockAtMostFor = "PT4H") // TODO: endre til lockAtLeastFor = "PT2H" før prodsetting
    fun behandlePlanlagteMoter() {
        handterPlanlagteMoterHvorTidspunktErPassert(Instant.now())
    }

    fun handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt: Instant) {
        var sistLesteMote: PlanlagtMoteIKo? = null
        while (true) {
            val batch = planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(tidspunkt, batchSize, sistLesteMote)
            if (batch.isEmpty()) break
            batch.forEach { mote ->
                try {
                    handterPlanlagtMoteHvorTidspunktErPassert(mote.aktorId, mote.id, tidspunkt)
                } catch (e: Exception) {
                    log.error("Kunne ikke behandle planlagt møte ${mote.id}; beholdes til neste kjøring", e)
                }
            }
            sistLesteMote = batch.last()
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