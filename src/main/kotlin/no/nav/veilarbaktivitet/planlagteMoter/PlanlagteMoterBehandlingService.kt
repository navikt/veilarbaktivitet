package no.nav.veilarbaktivitet.planlagteMoter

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
    fun behandleMoterForAktor(aktorId: AktorId, kandidater: List<PlanlagtMote>, tidspunkt: Instant): Boolean {
        require(kandidater.all { it.aktorId == aktorId }) { "Møtene må tilhøre samme aktor" }
        val møter = planlagteMoterDAO.lasOgValiderGjeldendeMoter(aktorId, kandidater)
        val (ferdige, pågående) = møter.partition { it.skalSlettes(tidspunkt) }
        val endrede = pågående.filter { it.versjon != it.lagretVersjon }
        if (ferdige.isEmpty() && endrede.isEmpty()) return false

        if (ferdige.isNotEmpty()) {
            planlagteMoterDAO.slettPlanlagteMoter(ferdige.map { it.aktivitetId })
        }
        endrede.forEach {
            planlagteMoterDAO.oppdaterVersjonOgSluttdato(
                it.aktivitetId, it.versjon, requireNotNull(it.tilDato) { "Planlagt møte mangler tilDato" }
            )
        }
        oversiktenService.lagreOppdaterSisteMøteMelding(aktorId, tidspunkt)
        return true
    }
}
