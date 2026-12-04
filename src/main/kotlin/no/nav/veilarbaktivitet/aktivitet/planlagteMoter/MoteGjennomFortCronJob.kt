package no.nav.veilarbaktivitet.aktivitet.planlagteMoter

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import no.nav.veilarbaktivitet.aktivitet.PlanlagteMoterDAO
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person
import org.springframework.scheduling.annotation.Scheduled
import java.time.Instant

class MoteGjennomFortCronJob(
    val planlagteMoterDAO: PlanlagteMoterDAO,
    val oversiktenService: OversiktenService
) {

    val batchSize = 500

    @Scheduled(cron = "0 0 2 * * *", zone = "Europe/Oslo")
    @SchedulerLock(name = "planlagte_moter", lockAtLeastFor = "PT2H", lockAtMostFor = "PT4H")
    fun behandlePlanlagteMoter() {
        handterGjennomforteMoter(Instant.now())
    }

    fun handterGjennomforteMoter(tidspunkt: Instant) {
        generateSequence(0) { offset ->
            planlagteMoterDAO.hentPlanlagteMoterSomErGjennomfort(offset, batchSize)
        }
    }

    fun handterGjennfortMote(aktorId: Person.AktorId, aktivitetId: Long) {
        // Slett fra planlagt mote tabell
        planlagteMoterDAO.slettPlanlagtMote(aktivitetId)
        // Publiser på kafka siste aktivitet (lagre i outbox)
        oversiktenService.lagreOppdaterSisteMøteMelding(aktorId)
    }

}