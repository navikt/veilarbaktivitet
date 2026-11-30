package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.veilarbaktivitet.person.Person.AktorId
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Instant

class PlanlagteMoterCronJobbTest {
    private val dao = mock<PlanlagteMoterDAO>()
    private val behandlingService = mock<PlanlagteMoterBehandlingService>()
    private val jobb = PlanlagteMoterCronJobb(dao, behandlingService)
    private val tidspunkt = Instant.parse("2026-11-27T01:00:00Z")

    @Test
    fun `daglig jobb behandler alle sider uten å hoppe over aktorer når ferdige møter slettes`() {
        val aktorer = (1..2001).map { AktorId(it.toString()) }
        val gjenståendeAktorer = aktorer.toMutableList()
        whenever(dao.hentAktorerMedMoterSomStarterFoer(eq(tidspunkt), eq(500), any())).thenAnswer {
            val offset = it.getArgument<Int>(2)
            gjenståendeAktorer.drop(offset).take(500)
        }
        whenever(behandlingService.behandleMoterSomStarterFor(any(), eq(tidspunkt))).thenAnswer {
            gjenståendeAktorer.remove(it.getArgument<AktorId>(0))
        }

        jobb.behandleMoterSomStarterFor(tidspunkt)

        aktorer.forEach { verify(behandlingService).behandleMoterSomStarterFor(it, tidspunkt) }
        verify(behandlingService, times(2001)).behandleMoterSomStarterFor(any(), eq(tidspunkt))
        (0..2500 step 500).forEach { offset ->
            verify(dao).hentAktorerMedMoterSomStarterFoer(tidspunkt, 500, offset)
        }
        verify(dao, times(6)).hentAktorerMedMoterSomStarterFoer(eq(tidspunkt), eq(500), any())
    }

    @Test
    fun `feil for en aktor hindrer ikke behandling av neste aktor`() {
        val feilet = AktorId("100")
        val neste = AktorId("200")
        whenever(dao.hentAktorerMedMoterSomStarterFoer(tidspunkt, 500, 0)).thenReturn(listOf(feilet, neste))
        whenever(dao.hentAktorerMedMoterSomStarterFoer(tidspunkt, 500, 500)).thenReturn(emptyList())
        doThrow(IllegalStateException("Testfeil")).whenever(behandlingService)
            .behandleMoterSomStarterFor(feilet, tidspunkt)

        jobb.behandleMoterSomStarterFor(tidspunkt)

        verify(behandlingService).behandleMoterSomStarterFor(feilet, tidspunkt)
        verify(behandlingService).behandleMoterSomStarterFor(neste, tidspunkt)
        verify(dao).hentAktorerMedMoterSomStarterFoer(tidspunkt, 500, 0)
        verify(dao).hentAktorerMedMoterSomStarterFoer(tidspunkt, 500, 500)
    }
}
