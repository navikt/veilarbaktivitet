package no.nav.veilarbaktivitet.aktivitet

import no.nav.common.types.identer.EnhetId
import no.nav.veilarbaktivitet.aktivitet.domain.PlanlagtMote
import no.nav.veilarbaktivitet.person.Person
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.whenever
import java.time.Instant
import java.util.Date

class PlanlagtMoteServiceTest {
    private val dao = mock<PlanlagteMoterDAO>()
    private val service = AktivitetService(mock(), mock(), mock(), mock(), dao)
    private val aktorId = Person.aktorId("1234567890123")
    private val fraDato = Date.from(Instant.parse("2026-01-01T12:00:00Z"))

    @Test
    fun `moter uten kontorsperre krever ikke enhetssjekk`() {
        val mote = PlanlagtMote(1L, fraDato)
        whenever(dao.hentPlanlagteMoterForPerson(eq(aktorId), any())).thenReturn(listOf(mote))

        val resultat = service.hentPlanlagteMoterPersonHarTilgangTil(aktorId) {
            error("Skal ikke sjekke enhetstilgang for et mote uten kontorsperre")
        }

        assertThat(resultat).containsExactly(mote)
    }

    @Test
    fun `henter alle tilgjengelige moter med ett DAO-oppslag og en sjekk per enhet`() {
        val utenTilgang = EnhetId.of("1234")
        val medTilgang = EnhetId.of("5678")
        val skjult = PlanlagtMote(1L, fraDato, utenTilgang)
        val ogsaSkjult = PlanlagtMote(2L, Date(fraDato.time + 60_000), utenTilgang)
        val synlig = PlanlagtMote(3L, Date(fraDato.time + 120_000), medTilgang)
        val senere = PlanlagtMote(4L, Date(fraDato.time + 180_000))
        whenever(dao.hentPlanlagteMoterForPerson(eq(aktorId), any()))
            .thenReturn(listOf(skjult, ogsaSkjult, synlig, senere))
        val sjekkedeEnheter = mutableListOf<EnhetId>()

        val resultat = service.hentPlanlagteMoterPersonHarTilgangTil(aktorId) {
            sjekkedeEnheter.add(it)
            it == medTilgang
        }

        assertThat(resultat).containsExactly(synlig, senere)
        assertThat(sjekkedeEnheter).containsExactly(utenTilgang, medTilgang)
        verify(dao).hentPlanlagteMoterForPerson(eq(aktorId), any())
        verifyNoMoreInteractions(dao)
    }

    @Test
    fun `returnerer tomt nar ingen moter er synlige for person pga kontorsperre`() {
        val mote = PlanlagtMote(1L, fraDato, EnhetId.of("1234"))
        whenever(dao.hentPlanlagteMoterForPerson(eq(aktorId), any())).thenReturn(listOf(mote))

        val resultat = service.hentPlanlagteMoterPersonHarTilgangTil(aktorId) { false }

        assertThat(resultat).isEmpty()
    }

    @Test
    fun `returnerer tomt nar bruker ikke har planlagte moter`() {
        whenever(dao.hentPlanlagteMoterForPerson(eq(aktorId), any())).thenReturn(emptyList())

        val resultat = service.hentPlanlagteMoterPersonHarTilgangTil(aktorId) {
            error("Skal ikke sjekke enhetstilgang nar det ikke finnes moter")
        }

        assertThat(resultat).isEmpty()
    }

    @Test
    fun `henter uferdige moter og referater med startdato for i dag`() {
        val enhet = EnhetId.of("1234")
        val tidligere = PlanlagtMote(1L, Date.from(Instant.parse("2026-06-01T12:00:00Z")), enhet)
        val senere = PlanlagtMote(2L, Date.from(Instant.parse("2026-07-02T12:00:00Z")), enhet)
        whenever(dao.hentIkkeFerdigstilteMoterEllerReferater(aktorId))
            .thenReturn(listOf(tidligere, senere))

        val resultat = service.hentIkkeFerdigstilteMoterEllerReferaterPersonHarTilgangTil(aktorId) { true }

        assertThat(resultat).containsExactly(tidligere, senere)
        verify(dao).hentIkkeFerdigstilteMoterEllerReferater(aktorId)
    }

    @Test
    fun `uferdige moter og referater uten kontorsperre krever ikke enhetssjekk`() {
        val forsteMote = PlanlagtMote(1L, fraDato)
        val andreMote = PlanlagtMote(2L, Date(fraDato.time + 60_000))
        whenever(dao.hentIkkeFerdigstilteMoterEllerReferater(aktorId))
            .thenReturn(listOf(forsteMote, andreMote))

        val resultat = service.hentIkkeFerdigstilteMoterEllerReferaterPersonHarTilgangTil(aktorId) {
            error("Skal ikke sjekke enhetstilgang for moter og referater uten kontorsperre")
        }

        assertThat(resultat).containsExactly(forsteMote, andreMote)
        verify(dao).hentIkkeFerdigstilteMoterEllerReferater(aktorId)
    }

    @Test
    fun `henter bare tilgjengelige uferdige moter og referater med en sjekk per enhet`() {
        val utenTilgang = EnhetId.of("1234")
        val medTilgang = EnhetId.of("5678")
        val skjultMote = PlanlagtMote(1L, fraDato, utenTilgang)
        val synligMote = PlanlagtMote(2L, Date(fraDato.time + 160_000), medTilgang)
        val utenKontorsperretMote = PlanlagtMote(3L, Date(fraDato.time + 120_000))
        val skjultMote2 = PlanlagtMote(4L, Date(fraDato.time + 180_000), utenTilgang)
        val synligMote2 = PlanlagtMote(5L, Date(fraDato.time + 240_000), medTilgang)
        whenever(dao.hentIkkeFerdigstilteMoterEllerReferater(aktorId))
            .thenReturn(listOf(skjultMote, synligMote, utenKontorsperretMote, skjultMote2, synligMote2))
        val sjekkedeEnheter = mutableListOf<EnhetId>()

        val resultat = service.hentIkkeFerdigstilteMoterEllerReferaterPersonHarTilgangTil(aktorId) {
            sjekkedeEnheter.add(it)
            it == medTilgang
        }

        assertThat(resultat).containsExactly(synligMote, utenKontorsperretMote, synligMote2)
        assertThat(sjekkedeEnheter).containsExactly(utenTilgang, medTilgang)
        verify(dao).hentIkkeFerdigstilteMoterEllerReferater(aktorId)
    }

    @Test
    fun `returnerer tomt nar veileder ikke har enhetstilgang til uferdige moter eller referater`() {
        val forsteMote = PlanlagtMote(1L, fraDato, EnhetId.of("1234"))
        val andreMote = PlanlagtMote(2L, Date(fraDato.time + 60_000), EnhetId.of("5678"))
        whenever(dao.hentIkkeFerdigstilteMoterEllerReferater(aktorId))
            .thenReturn(listOf(forsteMote, andreMote))
        val sjekkedeEnheter = mutableListOf<EnhetId>()

        val resultat = service.hentIkkeFerdigstilteMoterEllerReferaterPersonHarTilgangTil(aktorId) {
            sjekkedeEnheter.add(it)
            false
        }

        assertThat(resultat).isEmpty()
        assertThat(sjekkedeEnheter).containsExactly(EnhetId.of("1234"), EnhetId.of("5678"))
        verify(dao).hentIkkeFerdigstilteMoterEllerReferater(aktorId)
    }

    @Test
    fun `returnerer tomt uten enhetssjekk nar bruker ikke har uferdige moter eller referater`() {
        whenever(dao.hentIkkeFerdigstilteMoterEllerReferater(aktorId)).thenReturn(emptyList())

        val resultat = service.hentIkkeFerdigstilteMoterEllerReferaterPersonHarTilgangTil(aktorId) {
            error("Skal ikke sjekke enhetstilgang nar det ikke finnes moter eller referater")
        }

        assertThat(resultat).isEmpty()
        verify(dao).hentIkkeFerdigstilteMoterEllerReferater(aktorId)
    }
}
