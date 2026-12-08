package no.nav.veilarbaktivitet.aktivitet.planlagteMoter

import no.nav.veilarbaktivitet.aktivitet.PlanlagteMoterDAO
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class MoteGjennomFortCronJobTest {
    private val dao = mock<PlanlagteMoterDAO>()
    private val oversiktenService = mock<OversiktenService>()
    private val transactionManager = mock<PlatformTransactionManager> {
        on { getTransaction(any()) } doAnswer { SimpleTransactionStatus() }
    }
    private val jobb = MoteGjennomFortCronJob(dao, oversiktenService, TransactionTemplate(transactionManager))
    private val tidspunkt = Instant.parse("2026-01-01T12:00:00Z")

    private fun mote(id: Long, fraDato: Instant = tidspunkt.minusSeconds(60)) =
        PlanlagtMoteIKo(Person.aktorId((1_000_000_000_000L + id).toString()), id, fraDato)

    private fun hentBatch(etter: PlanlagtMoteIKo? = null) =
        dao.hentPlanlagteMoterSomErGjennomfort(tidspunkt, jobb.batchSize, etter)

    @Test
    fun `tom kø starter ingen transaksjoner og sender ingen meldinger`() {
        whenever(hentBatch()).thenReturn(emptyList())

        jobb.handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt)

        verify(dao).hentPlanlagteMoterSomErGjennomfort(tidspunkt, jobb.batchSize, null)
        verifyNoMoreInteractions(dao)
        verifyNoInteractions(transactionManager, oversiktenService)
    }

    @Test
    fun `går videre til neste batch selv om et møte ikke slettes fra køen`() {
        val forste = mote(1)
        val andre = mote(2)
        val tredje = mote(3, tidspunkt.minusSeconds(30))
        whenever(hentBatch()).thenReturn(listOf(forste, andre), emptyList())
        whenever(hentBatch(andre)).thenReturn(listOf(tredje))
        whenever(hentBatch(tredje)).thenReturn(emptyList())
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(forste.id, tidspunkt)).thenReturn(true)
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(andre.id, tidspunkt)).thenReturn(false)
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(tredje.id, tidspunkt)).thenReturn(true)

        jobb.handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt)

        verify(oversiktenService).lagreOppdaterSisteMøteMelding(forste.aktorId)
        verify(oversiktenService, never()).lagreOppdaterSisteMøteMelding(andre.aktorId)
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(tredje.aktorId)
        verify(dao).hentPlanlagteMoterSomErGjennomfort(tidspunkt, jobb.batchSize, andre)
        verify(dao).hentPlanlagteMoterSomErGjennomfort(tidspunkt, jobb.batchSize, tredje)
        verify(transactionManager, times(3)).commit(any())
        verify(transactionManager, never()).rollback(any())
    }

    @Test
    fun `feil ved sletting stopper ikke behandlingen av neste møte eller neste batch`() {
        val forste = mote(1)
        val andre = mote(2)
        val tredje = mote(3)
        whenever(hentBatch()).thenReturn(listOf(forste, andre), emptyList())
        whenever(hentBatch(andre)).thenReturn(listOf(tredje))
        whenever(hentBatch(tredje)).thenReturn(emptyList())
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(forste.id, tidspunkt))
            .thenThrow(DataIntegrityViolationException("Kunne ikke slette"))
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(andre.id, tidspunkt)).thenReturn(true)
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(tredje.id, tidspunkt)).thenReturn(true)

        jobb.handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt)

        verify(oversiktenService, never()).lagreOppdaterSisteMøteMelding(forste.aktorId)
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(andre.aktorId)
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(tredje.aktorId)
        verify(transactionManager).rollback(any())
        verify(transactionManager, times(2)).commit(any())
    }

    @Test
    fun `går videre når siste møte i en batch feiler og prøver møtet igjen ved neste kjøring`() {
        val feiler = mote(1)
        val neste = mote(2)
        whenever(hentBatch()).thenReturn(listOf(feiler), listOf(feiler), emptyList())
        whenever(hentBatch(feiler)).thenReturn(listOf(neste), emptyList())
        whenever(hentBatch(neste)).thenReturn(emptyList())
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(feiler.id, tidspunkt)).thenReturn(true)
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(neste.id, tidspunkt)).thenReturn(true)
        doThrow(DataIntegrityViolationException("Kunne ikke lagre i outbox"))
            .doNothing().whenever(oversiktenService).lagreOppdaterSisteMøteMelding(feiler.aktorId)

        jobb.handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt)
        jobb.handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt)

        verify(dao, times(2)).hentPlanlagteMoterSomErGjennomfort(tidspunkt, jobb.batchSize, null)
        verify(dao, times(2)).slettPlanlagtMoteHvisTidspunktErPassert(feiler.id, tidspunkt)
        verify(oversiktenService, times(2)).lagreOppdaterSisteMøteMelding(feiler.aktorId)
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(neste.aktorId)
        val rekkefolge = inOrder(transactionManager)
        rekkefolge.verify(transactionManager).getTransaction(any())
        rekkefolge.verify(transactionManager).rollback(any<TransactionStatus>())
        rekkefolge.verify(transactionManager).getTransaction(any())
        rekkefolge.verify(transactionManager).commit(any())
        rekkefolge.verify(transactionManager).getTransaction(any())
        rekkefolge.verify(transactionManager).commit(any())
    }

    @Test
    fun `avslutter kjøringen selv om alle møter feiler uten å behandle samme batch på nytt`() {
        val batch = (1L..jobb.batchSize.toLong()).map { mote(it) }
        whenever(hentBatch()).thenReturn(batch, emptyList())
        whenever(hentBatch(batch.last())).thenReturn(emptyList())
        whenever(dao.slettPlanlagtMoteHvisTidspunktErPassert(any(), eq(tidspunkt)))
            .thenThrow(DataIntegrityViolationException("Kunne ikke slette"))

        jobb.handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt)

        verify(dao).hentPlanlagteMoterSomErGjennomfort(tidspunkt, jobb.batchSize, null)
        verify(dao).hentPlanlagteMoterSomErGjennomfort(tidspunkt, jobb.batchSize, batch.last())
        batch.forEach { verify(dao).slettPlanlagtMoteHvisTidspunktErPassert(it.id, tidspunkt) }
        verifyNoMoreInteractions(dao)
        verify(transactionManager, times(jobb.batchSize)).rollback(any())
        verify(transactionManager, never()).commit(any())
        verifyNoInteractions(oversiktenService)
    }

    @Test
    fun `avbryter kjøringen hvis neste batch ikke kan hentes`() {
        whenever(hentBatch()).thenThrow(DataIntegrityViolationException("Kunne ikke hente"))

        assertThrows<DataIntegrityViolationException> {
            jobb.handterPlanlagteMoterHvorTidspunktErPassert(tidspunkt)
        }

        verifyNoInteractions(transactionManager, oversiktenService)
    }
}
