package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person.AktorId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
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
        val møter = listOf(møte(1, 2, 2))
        whenever(dao.lasOgValiderGjeldendeMoter(aktorId, møter)).thenReturn(møter)

        val publisert = service.behandleMoterForAktor(aktorId, møter, tidspunkt)

        assertThat(publisert).isFalse()
        verify(dao).lasOgValiderGjeldendeMoter(aktorId, møter)
        verifyNoMoreInteractions(dao)
        verifyNoInteractions(oversiktenService)
    }

    @Test
    fun `cron publiserer en melding og lagrer versjon og sluttdato bare for endrede pågående møter`() {
        val møter = listOf(møte(1, 3, 2), møte(2, 4, 1), møte(3, 5, 5))
        whenever(dao.lasOgValiderGjeldendeMoter(aktorId, møter)).thenReturn(møter)

        val publisert = service.behandleMoterForAktor(aktorId, møter, tidspunkt)

        assertThat(publisert).isTrue()
        verify(dao).lasOgValiderGjeldendeMoter(aktorId, møter)
        verify(dao).oppdaterVersjonOgSluttdato(1, 3, tidspunkt.plusSeconds(3600))
        verify(dao).oppdaterVersjonOgSluttdato(2, 4, tidspunkt.plusSeconds(3600))
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)
        verifyNoMoreInteractions(dao, oversiktenService)
    }

    @Test
    fun `cron publiserer en gang for endrede og ferdige møter selv om ferdige har samme versjon`() {
        val møter = listOf(
            møte(1, 2, 2).copy(tilDato = tidspunkt.minusSeconds(1)),
            møte(2, 3, 3).copy(status = AktivitetStatus.AVBRUTT),
            møte(3, 4, 4).copy(status = AktivitetStatus.FULLFORT),
            møte(4, 5, 5).copy(historisk = true),
            møte(5, 6, 5)
        )
        whenever(dao.lasOgValiderGjeldendeMoter(aktorId, møter)).thenReturn(møter)

        val publisert = service.behandleMoterForAktor(aktorId, møter, tidspunkt)

        assertThat(publisert).isTrue()
        verify(dao).lasOgValiderGjeldendeMoter(aktorId, møter)
        verify(dao).slettPlanlagteMoter(listOf(1L, 2L, 3L, 4L))
        verify(dao).oppdaterVersjonOgSluttdato(5, 6, tidspunkt.plusSeconds(3600))
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)
        verifyNoMoreInteractions(dao, oversiktenService)
    }

    @Test
    fun `utdaterte eller fjernede kandidater fører ikke til skriving eller publisering`() {
        val kandidater = listOf(møte(1, 3, 2))
        whenever(dao.lasOgValiderGjeldendeMoter(aktorId, kandidater)).thenReturn(emptyList())

        val publisert = service.behandleMoterForAktor(aktorId, kandidater, tidspunkt)

        assertThat(publisert).isFalse()
        verify(dao).lasOgValiderGjeldendeMoter(aktorId, kandidater)
        verifyNoMoreInteractions(dao)
        verifyNoInteractions(oversiktenService)
    }

    @Test
    fun `bare fortsatt gjeldende kandidater behandles`() {
        val kandidater = listOf(møte(1, 3, 2), møte(2, 4, 3))
        whenever(dao.lasOgValiderGjeldendeMoter(aktorId, kandidater)).thenReturn(kandidater.takeLast(1))

        val publisert = service.behandleMoterForAktor(aktorId, kandidater, tidspunkt)

        assertThat(publisert).isTrue()
        verify(dao).lasOgValiderGjeldendeMoter(aktorId, kandidater)
        verify(dao).oppdaterVersjonOgSluttdato(2, 4, tidspunkt.plusSeconds(3600))
        verify(oversiktenService).lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)
        verifyNoMoreInteractions(dao, oversiktenService)
    }

    private fun møte(id: Long, versjon: Long, lagretVersjon: Long) = PlanlagtMote(
        aktorId, id, AktivitetStatus.PLANLAGT, tidspunkt.plusSeconds(3600),
        false, versjon, lagretVersjon, tidspunkt.plusSeconds(1800)
    )
}
