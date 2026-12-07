package no.nav.veilarbaktivitet.aktivitet.domain

import no.nav.common.types.identer.AktorId
import no.nav.common.types.identer.EnhetId
import java.util.*

data class PlanlagtMote(
    val aktorId: AktorId,
    val id: Long,
    val fraDato: Date,
    val kontorsperreEnhetId: EnhetId? = null,
) {
    companion object {
        @JvmField
        val IKKE_LENGER_PLANLAGT_STATUSER = listOf(AktivitetStatus.AVBRUTT, AktivitetStatus.FULLFORT)
    }
}
