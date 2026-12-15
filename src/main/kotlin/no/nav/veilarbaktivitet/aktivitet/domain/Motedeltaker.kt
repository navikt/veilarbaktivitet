package no.nav.veilarbaktivitet.aktivitet.domain

import com.fasterxml.jackson.annotation.JsonProperty


data class Motedeltaker(
    val roller: List<MotedeltakerRolle>,
    val navn: String,
    @get:JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @param:JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    val navIdent: String? = null,
) {
    fun viskUtNavn(): Motedeltaker {
        return this.copy(navn = "")
    }

    override fun toString(): String = "Motedeltaker(roller=$roller, navn=$navn)"
}

enum class MotedeltakerRolle(val rolle: String) {
    ARBEIDSGIVER("Arbeidsgiver"),
    MENTOR_FADDER("Mentor/Fadder"),
    VEILEDER("Veileder"),
    TOLK("Tolk"),
    BRUKER("Bruker"),
    TILTAKSARRANGOR("Tiltaksarrangør"),
    JOBBSPESIALIST("Jobbspesialist"),
    ANNET("Annet");
}
