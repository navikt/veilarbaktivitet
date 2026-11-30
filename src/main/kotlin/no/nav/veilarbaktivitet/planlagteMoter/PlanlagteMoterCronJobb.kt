package no.nav.veilarbaktivitet.planlagteMoter

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import no.nav.veilarbaktivitet.person.Person.AktorId
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.time.Instant

@Service
class PlanlagteMoterCronJobb(
    private val dao: PlanlagteMoterDAO,
    private val behandlingService: PlanlagteMoterBehandlingService
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val pageSize = 500

    @Scheduled(cron = "0 0 2 * * *", zone = "Europe/Oslo")
    @SchedulerLock(name = "planlagte_moter", lockAtLeastFor = "PT2H", lockAtMostFor = "PT4H")
    fun behandlePlanlagteMoter() {
        behandleMoterSomStarterFor(Instant.now())
    }

    fun behandleMoterSomStarterFor(tidspunkt: Instant) {
        val resultater = hentAktorerMedMoterSomStarterFor(tidspunkt)
            .toList()
            .map { behandleMoterForAktor(it, tidspunkt) }
        log.info(
            "Planlagte møter: oppdaterte {} aktorer, {} uten ferdige møter, {} feil",
            resultater.count { it == BehandlingsResultat.OPPDATERT },
            resultater.count { it == BehandlingsResultat.IKKE_FERDIG },
            resultater.count { it == BehandlingsResultat.FEILET }
        )
    }

    private fun hentAktorerMedMoterSomStarterFor(tidspunkt: Instant): Sequence<AktorId> =
        generateSequence(0) { it + pageSize }
            .map { offset -> dao.hentAktorerMedMoterSomStarterFoer(tidspunkt, pageSize, offset) }
            .takeWhile { it.isNotEmpty() }
            .flatMap { it.asSequence() }

    private fun behandleMoterForAktor(aktorId: AktorId, tidspunkt: Instant): BehandlingsResultat =
        try {
            when {
                behandlingService.behandleMoterSomStarterFor(aktorId, tidspunkt) -> BehandlingsResultat.OPPDATERT
                else -> BehandlingsResultat.IKKE_FERDIG
            }
        } catch (e: Exception) {
            log.error("Kunne ikke behandle planlagte møter for en aktor; beholdes for nytt forsøk", e)
            BehandlingsResultat.FEILET
        }

    private enum class BehandlingsResultat { OPPDATERT, IKKE_FERDIG, FEILET }
}
