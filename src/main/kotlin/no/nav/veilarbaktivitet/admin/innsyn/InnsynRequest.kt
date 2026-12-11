package no.nav.veilarbaktivitet.admin.innsyn

import java.time.LocalDate

data class InnsynRequest(
    val fnr: String,
    val fraDato: LocalDate?,
    val tilDato: LocalDate?,
)
