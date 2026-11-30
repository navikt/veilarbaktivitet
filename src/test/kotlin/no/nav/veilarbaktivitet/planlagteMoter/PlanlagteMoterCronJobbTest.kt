package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.person.Person.AktorId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.time.Instant

class PlanlagteMoterCronJobbTest {
    private val dao = mock<PlanlagteMoterDAO>()
    private val behandlingService = mock<PlanlagteMoterBehandlingService>()
    private val jobb = PlanlagteMoterCronJobb(dao, behandlingService)
    private val tidspunkt = Instant.parse("2026-11-27T01:00:00Z")

    @Test
    fun `daglig jobb samler alle sider før sletting og behandler aktor på tvers av sidegrenser en gang`() {
        val møter = (1..2001).map { møte(it.toLong(), ((it - 1) / 600).toString()) }
        val gjenstående = møter.toMutableList()
        whenever(dao.hentEndredeEllerGjennomforteMoterFoer(eq(tidspunkt), eq(500), any())).thenAnswer {
            val offset = it.getArgument<Int>(2)
            gjenstående.drop(offset).take(500)
        }
        whenever(behandlingService.behandleMoterForAktor(any(), any(), eq(tidspunkt))).thenAnswer {
            gjenstående.removeAll(it.getArgument<List<PlanlagtMote>>(1).toSet())
        }

        jobb.behandleEndredeEllerGjennomforteMoter(tidspunkt)

        møter.groupBy { it.aktorId }.forEach { (aktor, gruppe) ->
            verify(behandlingService).behandleMoterForAktor(aktor, gruppe, tidspunkt)
        }
        verify(behandlingService, times(4)).behandleMoterForAktor(any(), any(), eq(tidspunkt))
        (0..2500 step 500).forEach { offset ->
            verify(dao).hentEndredeEllerGjennomforteMoterFoer(tidspunkt, 500, offset)
        }
        verify(dao, times(6)).hentEndredeEllerGjennomforteMoterFoer(eq(tidspunkt), eq(500), any())
        assertThat(gjenstående).isEmpty()
    }

    @Test
    fun `feil for en aktor hindrer ikke behandling av neste aktor`() {
        val feilet = møte(1, "100")
        val neste = møte(2, "200")
        whenever(dao.hentEndredeEllerGjennomforteMoterFoer(tidspunkt, 500, 0)).thenReturn(listOf(feilet, neste))
        whenever(dao.hentEndredeEllerGjennomforteMoterFoer(tidspunkt, 500, 500)).thenReturn(emptyList())
        doThrow(IllegalStateException("Testfeil")).whenever(behandlingService)
            .behandleMoterForAktor(feilet.aktorId, listOf(feilet), tidspunkt)

        jobb.behandleEndredeEllerGjennomforteMoter(tidspunkt)

        verify(behandlingService).behandleMoterForAktor(feilet.aktorId, listOf(feilet), tidspunkt)
        verify(behandlingService).behandleMoterForAktor(neste.aktorId, listOf(neste), tidspunkt)
    }

    @Test
    fun `ingen kandidater gir ingen aktorbehandling`() {
        whenever(dao.hentEndredeEllerGjennomforteMoterFoer(tidspunkt, 500)).thenReturn(emptyList())

        jobb.behandleEndredeEllerGjennomforteMoter(tidspunkt)

        verifyNoInteractions(behandlingService)
    }

    private fun møte(id: Long, aktor: String) = PlanlagtMote(
        AktorId(aktor), id, AktivitetStatus.PLANLAGT, tidspunkt.minusSeconds(1),
        false, 1, 1, tidspunkt.minusSeconds(1)
    )
}
