package no.nav.veilarbaktivitet.oversikten.backfill

import no.nav.veilarbaktivitet.person.Person
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import java.util.UUID

class SisteKontaktpunktBackfillJobbTest {
    private val repository = mock<SisteKontaktpunktBackfillRepository>()
    private val service = mock<SisteKontaktpunktBackfillService>()
    private val jobb = SisteKontaktpunktBackfillJobb(repository, service)

    private fun person(id: Long) =
        PersonTilKontaktpunktBackfill(Person.aktorId((1_000_000_000_000L + id).toString()), UUID.randomUUID())

    private fun forventSider(vararg sider: Pair<String?, List<PersonTilKontaktpunktBackfill>>) {
        val forventede = sider.iterator()
        whenever(repository.hentNestePersoner(anyOrNull(), any())).thenAnswer { kall ->
            assertTrue(forventede.hasNext(), "Uventet sidehenting; kjøringen skulle vært avsluttet")
            val (markør, personer) = forventede.next()
            assertEquals(markør, kall.getArgument<String?>(0), "Feil markør ved sidehenting")
            assertEquals(500, kall.getArgument<Int>(1))
            personer
        }
    }

    @Test
    fun `går gjennom flere sider med siste aktør som markør og avslutter ved tom side`() {
        val første = person(1)
        val andre = person(2)
        val tredje = person(3)
        forventSider(
            null to listOf(første, andre),
            andre.aktorId.get() to listOf(tredje),
            tredje.aktorId.get() to emptyList(),
        )
        whenever(service.backfillPerson(første)).thenReturn(true)
        whenever(service.backfillPerson(andre)).thenReturn(false)
        whenever(service.backfillPerson(tredje)).thenReturn(true)

        jobb.backfillFremTil(Instant.MAX)

        val rekkefølge = inOrder(repository, service)
        rekkefølge.verify(repository).hentNestePersoner(null, 500)
        rekkefølge.verify(service).backfillPerson(første)
        rekkefølge.verify(service).backfillPerson(andre)
        rekkefølge.verify(repository).hentNestePersoner(andre.aktorId.get(), 500)
        rekkefølge.verify(service).backfillPerson(tredje)
        rekkefølge.verify(repository).hentNestePersoner(tredje.aktorId.get(), 500)
        verifyNoMoreInteractions(repository, service)
    }

    @Test
    fun `feil for én person stopper ikke senere personer eller neste side selv når siste person feiler`() {
        val første = person(1)
        val andre = person(2)
        val tredje = person(3)
        val fjerde = person(4)
        forventSider(
            null to listOf(første, andre, tredje),
            tredje.aktorId.get() to listOf(fjerde),
            fjerde.aktorId.get() to emptyList(),
        )
        whenever(service.backfillPerson(første)).thenThrow(DataIntegrityViolationException("Første person feiler"))
        whenever(service.backfillPerson(andre)).thenReturn(true)
        whenever(service.backfillPerson(tredje)).thenThrow(DataIntegrityViolationException("Siste person feiler"))
        whenever(service.backfillPerson(fjerde)).thenReturn(true)

        jobb.backfillFremTil(Instant.MAX)

        val rekkefølge = inOrder(repository, service)
        rekkefølge.verify(repository).hentNestePersoner(null, 500)
        rekkefølge.verify(service).backfillPerson(første)
        rekkefølge.verify(service).backfillPerson(andre)
        rekkefølge.verify(service).backfillPerson(tredje)
        rekkefølge.verify(repository).hentNestePersoner(tredje.aktorId.get(), 500)
        rekkefølge.verify(service).backfillPerson(fjerde)
        rekkefølge.verify(repository).hentNestePersoner(fjerde.aktorId.get(), 500)
        verifyNoMoreInteractions(repository, service)
    }

    @Test
    fun `neste kjøring nullstiller markøren og prøver en feilet person på nytt`() {
        val feiler = person(1)
        val neste = person(2)
        forventSider(
            null to listOf(feiler),
            feiler.aktorId.get() to listOf(neste),
            neste.aktorId.get() to emptyList(),
            null to listOf(feiler),
            feiler.aktorId.get() to emptyList(),
        )
        whenever(service.backfillPerson(feiler))
            .thenThrow(DataIntegrityViolationException("Prøv igjen ved neste kjøring"))
            .thenReturn(true)
        whenever(service.backfillPerson(neste)).thenReturn(true)

        jobb.backfillFremTil(Instant.MAX)
        jobb.backfillFremTil(Instant.MAX)

        val rekkefølge = inOrder(repository, service)
        rekkefølge.verify(repository).hentNestePersoner(null, 500)
        rekkefølge.verify(service).backfillPerson(feiler)
        rekkefølge.verify(repository).hentNestePersoner(feiler.aktorId.get(), 500)
        rekkefølge.verify(service).backfillPerson(neste)
        rekkefølge.verify(repository).hentNestePersoner(neste.aktorId.get(), 500)
        rekkefølge.verify(repository).hentNestePersoner(null, 500)
        rekkefølge.verify(service).backfillPerson(feiler)
        rekkefølge.verify(repository).hentNestePersoner(feiler.aktorId.get(), 500)
        verifyNoMoreInteractions(repository, service)
    }

    @Test
    fun `tom første side avslutter kjøringen uten å behandle personer`() {
        forventSider(null to emptyList())

        jobb.backfillFremTil(Instant.MAX)

        verify(repository).hentNestePersoner(null, 500)
        verifyNoMoreInteractions(repository)
        verifyNoInteractions(service)
    }

    @Test
    fun `utløpt tidsbudsjett starter verken sidehenting eller behandling`() {
        forventSider()

        jobb.backfillFremTil(Instant.MIN)

        verifyNoInteractions(repository, service)
    }

    @Test
    fun `feil ved henting av neste side avbryter kjøringen og kastes videre`() {
        val første = person(1)
        val feil = DataIntegrityViolationException("Kunne ikke hente neste side")
        var antallHentinger = 0
        whenever(repository.hentNestePersoner(anyOrNull(), any())).thenAnswer { kall ->
            antallHentinger++
            assertTrue(antallHentinger <= 2, "Sidehentingsfeil skal ikke forsøkes på nytt i samme kjøring")
            assertEquals(500, kall.getArgument<Int>(1))
            if (antallHentinger == 1) {
                assertEquals(null, kall.getArgument<String?>(0))
                listOf(første)
            } else {
                assertEquals(første.aktorId.get(), kall.getArgument<String?>(0))
                throw feil
            }
        }
        whenever(service.backfillPerson(første)).thenReturn(true)

        val kastet = assertThrows<DataIntegrityViolationException> { jobb.backfillFremTil(Instant.MAX) }

        assertSame(feil, kastet)
        val rekkefølge = inOrder(repository, service)
        rekkefølge.verify(repository).hentNestePersoner(null, 500)
        rekkefølge.verify(service).backfillPerson(første)
        rekkefølge.verify(repository).hentNestePersoner(første.aktorId.get(), 500)
        verifyNoMoreInteractions(repository, service)
    }
}
