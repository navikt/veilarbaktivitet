package no.nav.veilarbaktivitet.oversikten.backfill

import no.nav.common.json.JsonUtils
import no.nav.veilarbaktivitet.LocalDatabaseSingleton
import no.nav.veilarbaktivitet.aktivitet.AktivitetDAO
import no.nav.veilarbaktivitet.aktivitet.PlanlagteMoterDAO
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetData
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetTypeData
import no.nav.veilarbaktivitet.outbox.OutboxDao
import no.nav.veilarbaktivitet.outbox.OutboxService
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Person
import no.nav.veilarbaktivitet.testutils.AktivitetDataTestBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom

class SisteKontaktpunktBackfillDatabaseTest {
    private val dataSource = LocalDatabaseSingleton.postgres
    private val jdbc = NamedParameterJdbcTemplate(dataSource)
    private val aktivitetDAO = AktivitetDAO(jdbc)
    private val planlagteMoterDAO = PlanlagteMoterDAO(jdbc)
    private val repository = SisteKontaktpunktBackfillRepository(jdbc)
    private val transaction = TransactionTemplate(DataSourceTransactionManager(dataSource))
    private val topic = "backfill-test"
    private val outboxService = OutboxService(OutboxDao(jdbc), mock(), mock())
    private val oversiktenService = OversiktenService(
        mock(), mock(), mock(), mock(), aktivitetDAO, outboxService, topic
    )
    private val service = SisteKontaktpunktBackfillService(repository, oversiktenService, transaction)
    private val tidspunkt = Instant.now().truncatedTo(ChronoUnit.MILLIS)

    @Test
    fun `backfill fyller alle fremtidige møter og publiserer ett oppdatert kontaktpunkt per person`() {
        val person = nyPerson()
        val gjennomfort = aktivitet(person, tidspunkt.minus(1, ChronoUnit.DAYS))
        val eldsteReferat = aktivitet(
            person, tidspunkt.minus(3, ChronoUnit.DAYS), AktivitetTypeData.SAMTALEREFERAT
        )
        val sisteReferat = aktivitet(
            person, tidspunkt.minus(2, ChronoUnit.DAYS), AktivitetTypeData.SAMTALEREFERAT
        )
        val neste = aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))
        val senere = aktivitet(person, tidspunkt.plus(7, ChronoUnit.DAYS))
        aktivitet(person, tidspunkt.plus(2, ChronoUnit.DAYS), status = AktivitetStatus.AVBRUTT)
        aktivitet(person, tidspunkt.plus(3, ChronoUnit.DAYS), historisk = true)

        assertThat(service.backfillPerson(person)).isTrue()

        assertThat(koIds(person)).containsExactlyInAnyOrder(neste.id, senere.id)
        assertThat(antallFullfort(person)).isEqualTo(1)
        val melding = melding(person)
        assertThat(melding.get("sisteGjennomforteMote").get("id").asLong()).isEqualTo(gjennomfort.id)
        assertThat(melding.get("sisteSamtalereferat").get("id").asLong()).isEqualTo(sisteReferat.id)
        assertThat(sisteReferat.id).isNotEqualTo(eldsteReferat.id)
        assertThat(melding.get("nestePlanlagteMote").get("id").asLong()).isEqualTo(neste.id)

        assertThat(service.backfillPerson(person)).isFalse()
        assertThat(antallMeldinger(person)).isEqualTo(1)
        assertThat(koIds(person)).containsExactlyInAnyOrder(neste.id, senere.id)
    }

    @Test
    fun `møter og samtalereferater uten startdato blokkerer ikke backfill`() {
        val person = nyPerson()
        aktivitet(person, null)
        aktivitet(person, null, AktivitetTypeData.SAMTALEREFERAT)
        val neste = aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))

        assertThat(service.backfillPerson(person)).isTrue()

        assertThat(koIds(person)).containsExactly(neste.id)
        assertThat(antallFullfort(person)).isEqualTo(1)
        assertThat(antallMeldinger(person)).isEqualTo(1)
        assertThat(melding(person).get("nestePlanlagteMote").get("id").asLong()).isEqualTo(neste.id)
    }

    @Test
    fun `personer med bare samtalereferat eller bare fremtidige møter får også melding`() {
        val medReferat = nyPerson()
        val referat = aktivitet(
            medReferat, tidspunkt.minus(1, ChronoUnit.DAYS), AktivitetTypeData.SAMTALEREFERAT
        )
        val medMote = nyPerson()
        val mote = aktivitet(medMote, tidspunkt.plus(1, ChronoUnit.DAYS))

        service.backfillPerson(medReferat)
        service.backfillPerson(medMote)

        assertThat(melding(medReferat).get("sisteSamtalereferat").get("id").asLong()).isEqualTo(referat.id)
        assertThat(koIds(medReferat)).isEmpty()
        assertThat(melding(medMote).get("nestePlanlagteMote").get("id").asLong()).isEqualTo(mote.id)
        assertThat(koIds(medMote)).containsExactly(mote.id)
    }

    @Test
    fun `person med bare avbrutte møter får tombstone og ingen køoppføringer`() {
        val person = nyPerson()
        aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS), status = AktivitetStatus.AVBRUTT)
        assertThat(repository.hentNestePersoner(null, 100_000)).contains(person)

        assertThat(service.backfillPerson(person)).isTrue()

        assertThat(koIds(person)).isEmpty()
        assertThat(antallMeldinger(person)).isEqualTo(1)
        assertThat(antallFullfort(person)).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT payload IS NULL FROM outbox WHERE topic = :topic AND key = :id",
                mapOf("topic" to topic, "id" to person.aktorId.get()), Boolean::class.java,
            )
        ).isTrue()
    }

    @Test
    fun `køfylling bruker gjeldende versjon og overskriver ikke eksisterende køoppføringer`() {
        val person = nyPerson()
        val gammel = aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))
        val flyttet = aktivitetDAO.oppdaterAktivitet(
            gammel.withFraDato(Date.from(tidspunkt.plus(5, ChronoUnit.DAYS)))
        )
        planlagteMoterDAO.lagrePlanlagtMote(flyttet)
        val opprinneligOppdatert = Timestamp.from(Instant.parse("2020-01-01T00:00:00Z"))
        jdbc.update(
            "UPDATE planlagte_moter SET updated_at = :tidspunkt WHERE aktivitet_id = :id",
            mapOf("tidspunkt" to opprinneligOppdatert, "id" to flyttet.id),
        )
        aktivitet(person, tidspunkt.minusSeconds(1))
        aktivitet(person, tidspunkt)
        aktivitet(person, null)
        aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS), status = AktivitetStatus.AVBRUTT)
        aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS), historisk = true)
        aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS), AktivitetTypeData.SAMTALEREFERAT)
        val annenPerson = nyPerson()
        aktivitet(annenPerson, tidspunkt.plus(1, ChronoUnit.DAYS))

        assertThat(repository.leggManglendeFremtidigeMoterIKo(person.aktorId, tidspunkt)).isZero()
        assertThat(koIds(person)).containsExactly(flyttet.id)
        val oppforing = jdbc.queryForMap(
            "SELECT versjon, fra_dato, updated_at FROM planlagte_moter WHERE aktivitet_id = :id",
            mapOf("id" to flyttet.id),
        )
        assertThat(oppforing["versjon"]).isEqualTo(flyttet.versjon)
        assertThat(oppforing["fra_dato"]).isEqualTo(Timestamp.from(flyttet.fraDato.toInstant()))
        assertThat(oppforing["updated_at"]).isEqualTo(opprinneligOppdatert)
        assertThat(koIds(annenPerson)).isEmpty()
    }

    @Test
    fun `utvalget omfatter bare aktive personer med kontaktpunkter som ikke er backfillet`() {
        val medMote = nyPerson()
        aktivitet(medMote, tidspunkt.plus(1, ChronoUnit.DAYS))
        val medReferat = nyPerson()
        aktivitet(medReferat, tidspunkt.minus(1, ChronoUnit.DAYS), AktivitetTypeData.SAMTALEREFERAT)
        val avsluttet = nyPerson(aktiv = false)
        aktivitet(avsluttet, tidspunkt.plus(1, ChronoUnit.DAYS))
        val utenAktiviteter = nyPerson()
        val bareAnnenType = nyPerson()
        aktivitet(bareAnnenType, tidspunkt, AktivitetTypeData.EGENAKTIVITET)
        val bareHistorisk = nyPerson()
        aktivitet(bareHistorisk, tidspunkt, historisk = true)
        val ferdig = nyPerson()
        aktivitet(ferdig, tidspunkt)
        repository.markerSomFullfort(ferdig)
        val egne = listOf(medMote, medReferat, avsluttet, utenAktiviteter, bareAnnenType, bareHistorisk, ferdig)

        val kandidater = repository.hentNestePersoner(null, 100_000).filter { it in egne }

        assertThat(kandidater).containsExactlyElementsOf(listOf(medMote, medReferat).sortedBy { it.aktorId.get() })
        val sortert = kandidater.sortedBy { it.aktorId.get() }
        assertThat(repository.hentNestePersoner(sortert.first().aktorId.get(), 100_000).filter { it in egne })
            .containsExactly(sortert.last())
        assertThat(repository.hentNestePersoner(null, 1)).hasSize(1)
    }

    @Test
    fun `feil etter outboxlagring ruller tilbake kø og melding og tillater nytt forsøk`() {
        val person = nyPerson()
        val mote = aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))
        val feiler = spy(repository)
        doThrow(DataIntegrityViolationException("Kunne ikke lagre fremdrift"))
            .`when`(feiler).markerSomFullfort(person)
        val feiletService = SisteKontaktpunktBackfillService(feiler, oversiktenService, transaction)

        assertThrows<DataIntegrityViolationException> { feiletService.backfillPerson(person) }

        assertThat(koIds(person)).isEmpty()
        assertThat(antallMeldinger(person)).isZero()
        assertThat(antallFullfort(person)).isZero()
        assertThat(repository.hentNestePersoner(null, 100_000)).contains(person)

        assertThat(service.backfillPerson(person)).isTrue()
        assertThat(koIds(person)).containsExactly(mote.id)
        assertThat(antallMeldinger(person)).isEqualTo(1)
        assertThat(antallFullfort(person)).isEqualTo(1)
    }

    @Test
    fun `periode som avsluttes etter kandidatlesing blir ikke publisert eller kølagt`() {
        val person = nyPerson()
        aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))
        assertThat(repository.hentNestePersoner(null, 100_000)).contains(person)
        jdbc.update(
            "UPDATE siste_oppfolgingsperiode SET sluttdato = current_timestamp WHERE aktorid = :id",
            mapOf("id" to person.aktorId.get()),
        )

        assertThat(service.backfillPerson(person)).isFalse()

        assertThat(koIds(person)).isEmpty()
        assertThat(antallMeldinger(person)).isZero()
        assertThat(antallFullfort(person)).isZero()
    }

    @Test
    fun `ny periode behandles selv om forrige periode er backfillet`() {
        val gammel = nyPerson()
        aktivitet(gammel, tidspunkt.minus(1, ChronoUnit.DAYS))
        service.backfillPerson(gammel)
        val ny = gammel.copy(oppfolgingsperiodeId = UUID.randomUUID())
        jdbc.update(
            "UPDATE siste_oppfolgingsperiode SET periode_uuid = :periodeId WHERE aktorid = :id",
            mapOf("periodeId" to ny.oppfolgingsperiodeId.toString(), "id" to ny.aktorId.get()),
        )

        assertThat(repository.hentNestePersoner(null, 100_000)).contains(ny).doesNotContain(gammel)
        assertThat(service.backfillPerson(gammel)).isFalse()
        assertThat(service.backfillPerson(ny)).isTrue()
        assertThat(antallFullfort(ny)).isEqualTo(1)
        assertThat(antallMeldinger(ny)).isEqualTo(2)
    }

    @Test
    fun `backfill kan behandle en aktivitet mens den er låst for oppdatering`() {
        val person = nyPerson()
        val mote = aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement(
                    "SELECT aktivitet_id FROM aktivitet WHERE aktivitet_id = ? AND gjeldende = 1 FOR NO KEY UPDATE"
                ).use { statement ->
                    statement.setLong(1, mote.id)
                    statement.executeQuery().use { assertThat(it.next()).isTrue() }
                }

                assertThat(service.backfillPerson(person)).isTrue()
                assertThat(koIds(person)).containsExactly(mote.id)
                assertThat(antallMeldinger(person)).isEqualTo(1)
                assertThat(antallFullfort(person)).isEqualTo(1)
            } finally {
                connection.rollback()
            }
        }
    }

    @Test
    fun `aktivitet kan oppdateres mens backfill holder transaksjonen åpen`() {
        val person = nyPerson()
        val mote = aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))

        transaction.executeWithoutResult {
            assertThat(service.backfillPerson(person)).isTrue()

            dataSource.connection.use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { statement ->
                        statement.execute("SET LOCAL lock_timeout = '2s'")
                    }
                    val annenJdbc = NamedParameterJdbcTemplate(SingleConnectionDataSource(connection, true))
                    val oppdatert = AktivitetDAO(annenJdbc).oppdaterAktivitet(
                        mote.withBeskrivelse("Endret mens backfill pågår")
                    )
                    assertThat(oppdatert.beskrivelse).isEqualTo("Endret mens backfill pågår")
                } finally {
                    connection.rollback()
                }
            }
        }
    }

    @Test
    fun `oppfølging kan avsluttes mens backfill holder transaksjonen åpen`() {
        val person = nyPerson()
        aktivitet(person, tidspunkt.plus(1, ChronoUnit.DAYS))

        transaction.executeWithoutResult {
            assertThat(service.backfillPerson(person)).isTrue()

            dataSource.connection.use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { statement ->
                        statement.execute("SET LOCAL lock_timeout = '2s'")
                    }
                    connection.prepareStatement(
                        "UPDATE siste_oppfolgingsperiode SET sluttdato = current_timestamp WHERE aktorid = ?"
                    ).use { statement ->
                        statement.setString(1, person.aktorId.get())
                        assertThat(statement.executeUpdate()).isEqualTo(1)
                    }
                } finally {
                    connection.rollback()
                }
            }
        }
    }

    private fun nyPerson(aktiv: Boolean = true): PersonTilKontaktpunktBackfill {
        val person = PersonTilKontaktpunktBackfill(
            Person.aktorId(ThreadLocalRandom.current().nextLong(1_000_000_000_000, 9_000_000_000_000).toString()),
            UUID.randomUUID(),
        )
        jdbc.update(
            """
                INSERT INTO siste_oppfolgingsperiode (aktorid, periode_uuid, startdato, sluttdato)
                VALUES (:aktorId, :periodeId, :start, :slutt)
            """.trimIndent(),
            mapOf(
                "aktorId" to person.aktorId.get(),
                "periodeId" to person.oppfolgingsperiodeId.toString(),
                "start" to Timestamp.from(tidspunkt.minus(30, ChronoUnit.DAYS)),
                "slutt" to if (aktiv) null else Timestamp.from(tidspunkt),
            ),
        )
        return person
    }

    private fun aktivitet(
        person: PersonTilKontaktpunktBackfill,
        fraDato: Instant?,
        type: AktivitetTypeData = AktivitetTypeData.MOTE,
        status: AktivitetStatus = AktivitetStatus.PLANLAGT,
        historisk: Boolean = false,
    ): AktivitetData = aktivitetDAO.opprettNyAktivitet(
        AktivitetDataTestBuilder.nyAktivitet(type)
            .withAktorId(person.aktorId)
            .withOppfolgingsperiodeId(person.oppfolgingsperiodeId)
            .withFraDato(fraDato?.let { Date.from(it) })
            .withStatus(status)
            .withHistoriskDato(if (historisk) Date.from(tidspunkt) else null)
    )

    private fun koIds(person: PersonTilKontaktpunktBackfill) = jdbc.queryForList(
        "SELECT aktivitet_id FROM planlagte_moter WHERE aktor_id = :id",
        mapOf("id" to person.aktorId.get()), Long::class.java,
    )

    private fun antallFullfort(person: PersonTilKontaktpunktBackfill) = jdbc.queryForObject(
        """
            SELECT count(*) FROM siste_kontaktpunkt_backfill
            WHERE aktor_id = :id AND oppfolgingsperiode_id = :periodeId
        """.trimIndent(),
        mapOf("id" to person.aktorId.get(), "periodeId" to person.oppfolgingsperiodeId.toString()), Long::class.java,
    )

    private fun antallMeldinger(person: PersonTilKontaktpunktBackfill) = jdbc.queryForObject(
        "SELECT count(*) FROM outbox WHERE topic = :topic AND key = :id",
        mapOf("topic" to topic, "id" to person.aktorId.get()), Long::class.java,
    )

    private fun melding(person: PersonTilKontaktpunktBackfill) = JsonUtils.getMapper().readTree(
        jdbc.queryForObject(
            "SELECT payload FROM outbox WHERE topic = :topic AND key = :id",
            mapOf("topic" to topic, "id" to person.aktorId.get()), String::class.java,
        )
    )
}
