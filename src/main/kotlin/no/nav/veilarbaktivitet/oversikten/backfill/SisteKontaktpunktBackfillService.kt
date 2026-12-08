package no.nav.veilarbaktivitet.oversikten.backfill

import no.nav.veilarbaktivitet.oversikten.OversiktenService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Service
class SisteKontaktpunktBackfillService(
    private val repository: SisteKontaktpunktBackfillRepository,
    private val oversiktenService: OversiktenService,
    private val transaction: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun backfillPerson(person: PersonTilKontaktpunktBackfill): Boolean =
        checkNotNull(transaction.execute {
            if (!repository.lasAktivPeriodeSomIkkeErBackfillet(person)) {
                log.info("Hopper over backfill for avsluttet, erstattet eller ferdig behandlet periode {}", person.oppfolgingsperiodeId)
                return@execute false
            }
            repository.lasKontaktpunkter(person.aktorId)
            repository.leggManglendeFremtidigeMoterIKo(person.aktorId, Instant.now())
            oversiktenService.lagreOppdaterSisteMøteMelding(person.aktorId)
            repository.markerSomFullfort(person)
            true
        })
}
