package no.nav.veilarbaktivitet.planlagteMoter

import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person.AktorId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class PlanlagteMoterBehandlingService(
    private val planlagteMoterDAO: PlanlagteMoterDAO,
    private val oversiktenService: OversiktenService
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun behandleMoterSomStarterFor(aktorId: AktorId, tidspunkt: Instant): Boolean {
        val møter = planlagteMoterDAO.hentMoterSomStarterForTilBehandling(aktorId, tidspunkt)
            .map {
                it to when {
                    it.status == AktivitetStatus.AVBRUTT ||
                    it.status == AktivitetStatus.FULLFORT -> PlanlagtMoteStatus.ErAvbrutt
                    it.historisk -> PlanlagtMoteStatus.ErHistorisk
                    it.tilDato!!.isBefore(tidspunkt) -> PlanlagtMoteStatus.ErGjennomfort
                    else -> PlanlagtMoteStatus.ErPlanlagt
                }
            }

        val møterMedNyVersjon = møter.filter {
            it.second == PlanlagtMoteStatus.ErPlanlagt && it.first.versjon != it.first.lagretVersjon
        }
        val ferdigeMøter = møter.filter { it.second != PlanlagtMoteStatus.ErPlanlagt }
        val skalPublisere = ferdigeMøter.isNotEmpty() || møterMedNyVersjon.isNotEmpty()
        if (skalPublisere) {
            oversiktenService.lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)
        }
        møterMedNyVersjon.forEach {
            planlagteMoterDAO.oppdaterVersjonForPlanlagtMote(it.first.aktivitetId, it.first.versjon)
        }
        if (ferdigeMøter.isNotEmpty()) {
            planlagteMoterDAO.slettPlanlagteMoter(ferdigeMøter.map { it.first.aktivitetId })
        }
        return skalPublisere
    }

    enum class PlanlagtMoteStatus {
        ErHistorisk,
        ErAvbrutt,
        ErGjennomfort,
        ErPlanlagt,
    }
}
