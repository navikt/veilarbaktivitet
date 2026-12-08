package no.nav.veilarbaktivitet.aktivitet.planlagteMoter

import no.nav.veilarbaktivitet.person.Person
import java.time.Instant

data class PlanlagtMoteIKo(
    val aktorId: Person.AktorId,
    val id: Long,
    val fraDato: Instant,
)
