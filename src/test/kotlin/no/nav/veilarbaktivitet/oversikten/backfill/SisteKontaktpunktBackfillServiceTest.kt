package no.nav.veilarbaktivitet.oversikten.backfill

import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.UUID

class SisteKontaktpunktBackfillServiceTest {
    private val repository = mock<SisteKontaktpunktBackfillRepository>()
    private val oversiktenService = mock<OversiktenService>()
    private val transaksjonsstatus = SimpleTransactionStatus()
    private val transactionManager = mock<PlatformTransactionManager> {
        on { getTransaction(any()) } doReturn transaksjonsstatus
    }
    private val service = SisteKontaktpunktBackfillService(
        repository,
        oversiktenService,
        TransactionTemplate(transactionManager),
    )
    private val person = PersonTilKontaktpunktBackfill(Person.aktorId("1000000000001"), UUID.randomUUID())

    @Test
    fun `låser perioden og aktivitetene før køfylling og outbox og markerer fremdrift før commit`() {
        whenever(repository.lasAktivPeriodeSomIkkeErBackfillet(person)).thenReturn(true)
        val før = Instant.now()

        assertTrue(service.backfillPerson(person))

        val etter = Instant.now()
        val tidspunkt = argumentCaptor<Instant>()
        val rekkefølge = inOrder(transactionManager, repository, oversiktenService)
        rekkefølge.verify(transactionManager).getTransaction(any())
        rekkefølge.verify(repository).lasAktivPeriodeSomIkkeErBackfillet(person)
        rekkefølge.verify(repository).lasKontaktpunkter(person.aktorId)
        rekkefølge.verify(repository).leggManglendeFremtidigeMoterIKo(eq(person.aktorId), tidspunkt.capture())
        rekkefølge.verify(oversiktenService).lagreOppdaterSisteMøteMelding(person.aktorId)
        rekkefølge.verify(repository).markerSomFullfort(person)
        rekkefølge.verify(transactionManager).commit(transaksjonsstatus)
        assertFalse(tidspunkt.firstValue.isBefore(før))
        assertFalse(tidspunkt.firstValue.isAfter(etter))
        verify(transactionManager, never()).rollback(any())
        verifyNoMoreInteractions(repository, oversiktenService, transactionManager)
    }

    @Test
    fun `hopper over avsluttet erstattet eller allerede fullført periode når periodelåsen returnerer false`() {
        whenever(repository.lasAktivPeriodeSomIkkeErBackfillet(person)).thenReturn(false)

        assertFalse(service.backfillPerson(person))

        val rekkefølge = inOrder(transactionManager, repository)
        rekkefølge.verify(transactionManager).getTransaction(any())
        rekkefølge.verify(repository).lasAktivPeriodeSomIkkeErBackfillet(person)
        rekkefølge.verify(transactionManager).commit(transaksjonsstatus)
        verifyNoInteractions(oversiktenService)
        verifyNoMoreInteractions(repository, transactionManager)
    }

    @Test
    fun `outboxfeil utløser rollback uten å markere fremdrift eller returnere suksess`() {
        whenever(repository.lasAktivPeriodeSomIkkeErBackfillet(person)).thenReturn(true)
        val feil = DataIntegrityViolationException("Kunne ikke lagre i outbox")
        doThrow(feil).whenever(oversiktenService).lagreOppdaterSisteMøteMelding(person.aktorId)

        val kastet = assertThrows<DataIntegrityViolationException> { service.backfillPerson(person) }

        assertSame(feil, kastet)
        val rekkefølge = inOrder(transactionManager, repository, oversiktenService)
        rekkefølge.verify(transactionManager).getTransaction(any())
        rekkefølge.verify(repository).lasAktivPeriodeSomIkkeErBackfillet(person)
        rekkefølge.verify(repository).lasKontaktpunkter(person.aktorId)
        rekkefølge.verify(repository).leggManglendeFremtidigeMoterIKo(eq(person.aktorId), any())
        rekkefølge.verify(oversiktenService).lagreOppdaterSisteMøteMelding(person.aktorId)
        rekkefølge.verify(transactionManager).rollback(transaksjonsstatus)
        verify(repository, never()).markerSomFullfort(any())
        verify(transactionManager, never()).commit(any())
        verifyNoMoreInteractions(repository, oversiktenService, transactionManager)
    }

    @Test
    fun `feil ved fremdriftsmarkering etter outbox utløser rollback uten å returnere suksess`() {
        whenever(repository.lasAktivPeriodeSomIkkeErBackfillet(person)).thenReturn(true)
        val feil = DataIntegrityViolationException("Kunne ikke markere som fullført")
        doThrow(feil).whenever(repository).markerSomFullfort(person)

        val kastet = assertThrows<DataIntegrityViolationException> { service.backfillPerson(person) }

        assertSame(feil, kastet)
        val rekkefølge = inOrder(transactionManager, repository, oversiktenService)
        rekkefølge.verify(transactionManager).getTransaction(any())
        rekkefølge.verify(repository).lasAktivPeriodeSomIkkeErBackfillet(person)
        rekkefølge.verify(repository).lasKontaktpunkter(person.aktorId)
        rekkefølge.verify(repository).leggManglendeFremtidigeMoterIKo(eq(person.aktorId), any())
        rekkefølge.verify(oversiktenService).lagreOppdaterSisteMøteMelding(person.aktorId)
        rekkefølge.verify(repository).markerSomFullfort(person)
        rekkefølge.verify(transactionManager).rollback(transaksjonsstatus)
        verify(transactionManager, never()).commit(any())
        verifyNoMoreInteractions(repository, oversiktenService, transactionManager)
    }
}
