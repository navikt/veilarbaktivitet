package no.nav.veilarbaktivitet.aktivitet.domain


data class Motedeltaker(
    val roller: List<MotedeltakerRolle>,
    val navn: String,
    val navIdent: String? = null,
) {
    fun viskUtNavn(): Motedeltaker {
        return this.copy(navn = "", navIdent = null)
    }

    fun utenNavIdent(): Motedeltaker = copy(navIdent = null)

    fun utenNavIdentHvisIkkeVeileder(): Motedeltaker =
        if (MotedeltakerRolle.VEILEDER in roller) this else utenNavIdent()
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
