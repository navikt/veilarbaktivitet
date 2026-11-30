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
        behandleEndredeEllerGjennomforteMoter(Instant.now())
    }

    fun behandleEndredeEllerGjennomforteMoter(tidspunkt: Instant) {
        val resultater = hentEndredeEllerGjennomforteMoter(tidspunkt)
            .groupBy { it.aktorId }
            .map { (aktorId, møter) -> behandleMoterForAktor(aktorId, møter, tidspunkt) }
        log.info(
            "Planlagte møter: oppdaterte {} aktorer, {} uten endringer, {} feil",
            resultater.count { it == BehandlingsResultat.OPPDATERT },
            resultater.count { it == BehandlingsResultat.UENDRET },
            resultater.count { it == BehandlingsResultat.FEILET }
        )
    }

    private fun hentEndredeEllerGjennomforteMoter(tidspunkt: Instant): List<PlanlagtMote> =
        generateSequence(0) { it + pageSize }
            .map { offset -> dao.hentEndredeEllerGjennomforteMoterFoer(tidspunkt, pageSize, offset) }
            .takeWhile { it.isNotEmpty() }
            .flatMap { it.asSequence() }
            .toList()

    private fun behandleMoterForAktor(
        aktorId: AktorId, møter: List<PlanlagtMote>, tidspunkt: Instant
    ): BehandlingsResultat =
        try {
            when {
                behandlingService.behandleMoterForAktor(aktorId, møter, tidspunkt) -> BehandlingsResultat.OPPDATERT
                else -> BehandlingsResultat.UENDRET
            }
        } catch (e: Exception) {
            log.error("Kunne ikke behandle planlagte møter for en aktor; beholdes for nytt forsøk", e)
            BehandlingsResultat.FEILET
        }

    private enum class BehandlingsResultat { OPPDATERT, UENDRET, FEILET }
}
