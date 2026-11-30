package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person.AktorId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.whenever
import java.time.Instant

class PlanlagteMoterBehandlingServiceTest {
    private val dao = mock<PlanlagteMoterDAO>()
    private val oversiktenService = mock<OversiktenService>()
    private val service = PlanlagteMoterBehandlingService(dao, oversiktenService)
    private val aktorId = AktorId("100")
    private val tidspunkt = Instant.parse("2026-11-30T01:00:00Z")

    @Test
    fun `cron oppdaterer ikke pågående møter med samme versjon`() {
        whenever(dao.hentMoterSomStarterForTilBehandling(aktorId, tidspunkt))
            .thenReturn(listOf(møte(1, 2, 2)))

        val publisert = service.behandleMoterSomStarterFor(aktorId, tidspunkt)

        assertThat(publisert).isFalse()
        verify(dao).hentMoterSomStarterForTilBehandling(aktorId, tidspunkt)
        verifyNoMoreInteractions(dao)
        verifyNoInteractions(oversiktenService)
    }

    @Test
    fun `cron publiserer en melding og lagrer nye versjoner bare for endrede pågående møter`() {
        whenever(dao.hentMoterSomStarterForTilBehandling(aktorId, tidspunkt))
            .thenReturn(listOf(møte(1, 3, 2), møte(2, 4, 1), møte(3, 5, 5)))

        val publisert = service.behandleMoterSomStarterFor(aktorId, tidspunkt)

        assertThat(publisert).isTrue()
        val rekkefølge = inOrder(dao, oversiktenService)
        rekkefølge.verify(dao).hentMoterSomStarterForTilBehandling(aktorId, tidspunkt)
        rekkefølge.verify(oversiktenService).lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)
        rekkefølge.verify(dao).oppdaterVersjonForPlanlagtMote(1, 3)
        rekkefølge.verify(dao).oppdaterVersjonForPlanlagtMote(2, 4)
        verifyNoMoreInteractions(dao, oversiktenService)
    }

    @Test
    fun `cron publiserer og fjerner ferdige møter selv om versjonene er like`() {
        whenever(dao.hentMoterSomStarterForTilBehandling(aktorId, tidspunkt))
            .thenReturn(listOf(
                møte(1, 2, 2).copy(tilDato = tidspunkt.minusSeconds(1)),
                møte(2, 3, 3).copy(status = AktivitetStatus.AVBRUTT)
            ))

        val publisert = service.behandleMoterSomStarterFor(aktorId, tidspunkt)

        assertThat(publisert).isTrue()
        verify(dao).hentMoterSomStarterForTilBehandling(aktorId, tidspunkt)
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)
        verify(dao).slettPlanlagteMoter(listOf(1L, 2L))
        verifyNoMoreInteractions(dao, oversiktenService)
    }

    @Test
    fun `cron lagrer ikke ny versjon når publisering feiler`() {
        whenever(dao.hentMoterSomStarterForTilBehandling(aktorId, tidspunkt))
            .thenReturn(listOf(møte(1, 3, 2)))
        doThrow(IllegalStateException("Testfeil")).whenever(oversiktenService)
            .lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)

        assertThrows<IllegalStateException> { service.behandleMoterSomStarterFor(aktorId, tidspunkt) }

        verify(dao).hentMoterSomStarterForTilBehandling(aktorId, tidspunkt)
        verifyNoMoreInteractions(dao)
    }

    private fun møte(id: Long, versjon: Long, lagretVersjon: Long) = PlanlagtMoteTilBehandling(
        id, AktivitetStatus.PLANLAGT, tidspunkt.plusSeconds(3600), false, versjon, lagretVersjon
    )
}
