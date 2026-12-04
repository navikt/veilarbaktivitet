package no.nav.veilarbaktivitet.aktivitet.domain

import no.nav.common.types.identer.AktorId
import no.nav.common.types.identer.EnhetId
import java.time.Instant
import java.util.Date

data class PlanlagtMote(
    val aktorId: AktorId,
    val id: Long,
    val tilDato: Instant,
    val kontorsperreEnhetId: EnhetId? = null,
) {

    constructor(id: Long, fraDato: Date, kontorsperreEnhetId: String?):
            this(id, fraDato, kontorsperreEnhetId?.let { EnhetId(it) })

    companion object {
        @JvmField
        val IKKE_LENGER_PLANLAGT_STATUSER = listOf(AktivitetStatus.AVBRUTT, AktivitetStatus.FULLFORT)
    }
}
