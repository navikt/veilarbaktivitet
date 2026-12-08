package no.nav.veilarbaktivitet.oversikten.backfill

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant

@Service
@ConditionalOnProperty(name = ["app.backfill.siste-kontaktpunkt.enabled"], havingValue = "true")
class SisteKontaktpunktBackfillJobb(
    private val repository: SisteKontaktpunktBackfillRepository,
    private val service: SisteKontaktpunktBackfillService,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val batchSize = 500

    @Scheduled(cron = "0 */15 * * * *", zone = "Europe/Oslo")
    @SchedulerLock(name = "backfill_siste_kontaktpunkt", lockAtMostFor = "PT10M")
    fun backfillSisteKontaktpunkt() {
        backfillFremTil(Instant.now().plus(Duration.ofMinutes(9)))
    }

    fun backfillFremTil(stoppTidspunkt: Instant) {
        var sistLesteAktorId: String? = null
        var antallFullfort = 0
        var antallFeilet = 0
        while (Instant.now().isBefore(stoppTidspunkt)) {
            val personer = repository.hentNestePersoner(sistLesteAktorId, batchSize)
            if (personer.isEmpty()) break
            for (person in personer) {
                if (!Instant.now().isBefore(stoppTidspunkt)) break
                try {
                    if (service.backfillPerson(person)) antallFullfort++
                } catch (e: Exception) {
                    antallFeilet++
                    log.error("Backfill feilet for periode ${person.oppfolgingsperiodeId}; forsøkes igjen ved neste kjøring", e)
                }
            }
            sistLesteAktorId = personer.last().aktorId.get()
        }
        log.info("Backfill siste kontaktpunkt: {} fullført, {} feilet", antallFullfort, antallFeilet)
    }
}
