package no.nav.veilarbaktivitet.oversikten

import no.nav.common.json.JsonUtils
import no.nav.veilarbaktivitet.SpringBootTestBase
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.aktivitet.dto.AktivitetTypeDTO
import no.nav.veilarbaktivitet.testutils.AktivitetDtoTestBuilder
import no.nav.veilarbaktivitet.util.KafkaTestService.DEFAULT_WAIT_TIMEOUT_DURATION
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Value
import org.springframework.kafka.test.utils.KafkaTestUtils
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Date

class SisteMoteKafkaTest : SpringBootTestBase() {

    @Value("\${topic.ut.siste-aktivitet-hendelse}")
    private lateinit var sisteAktivitetHendelseTopic: String

    @ParameterizedTest
    @EnumSource(value = AktivitetTypeDTO::class, names = ["MOTE", "SAMTALEREFERAT"])
    fun `avbrudd publiserer gjeldende aktiviteter og tombstone naar siste aktivitet avbrytes`(type: AktivitetTypeDTO) {
        val bruker = navMockService.createHappyBruker()
        val veileder = navMockService.createVeileder(bruker)
        val tidspunkt = ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS).let {
            if (type == AktivitetTypeDTO.MOTE) it.plusDays(3) else it.minusDays(3)
        }
        val oppsummeringsfelt = if (type == AktivitetTypeDTO.MOTE) "nestePlanlagteMote" else "sisteSamtalereferat"

        kafkaTestService.createStringStringConsumer(sisteAktivitetHendelseTopic).use { consumer ->
            fun assertOppsummering(forventetId: String?) {
                val melding = KafkaTestUtils.getSingleRecord(
                    consumer, sisteAktivitetHendelseTopic, DEFAULT_WAIT_TIMEOUT_DURATION
                )
                assertThat(melding.key()).isEqualTo(bruker.aktorId.get())
                if (forventetId == null) {
                    assertThat(melding.value()).isNull()
                } else {
                    val oppsummering = JsonUtils.getMapper().readTree(melding.value())
                    assertThat(oppsummering.get(oppsummeringsfelt).get("id").asLong())
                        .isEqualTo(forventetId.toLong())
                }
            }

            fun opprettAktivitet(dato: ZonedDateTime) =
                aktivitetTestService.opprettAktivitetViaHttp(
                    bruker,
                    veileder,
                    AktivitetDtoTestBuilder.nyAktivitet(type)
                        .setFraDato(Date.from(dato.toInstant()))
                        .setTilDato(if (type == AktivitetTypeDTO.MOTE) Date.from(dato.plusHours(1).toInstant()) else null)
                )

            val forste = opprettAktivitet(tidspunkt)
            assertOppsummering(forste.id)
            val andre = opprettAktivitet(tidspunkt.plusDays(1))
            assertOppsummering(forste.id)

            val aktiviteter = listOf(forste, andre)
            aktiviteter.forEachIndexed { index, aktivitet ->
                val avbrutt = aktivitetTestService.oppdaterAktivitetStatus(
                    bruker, veileder, aktivitet, AktivitetStatus.AVBRUTT
                )
                assertThat(avbrutt.status).isEqualTo(AktivitetStatus.AVBRUTT)
                assertThat(aktivitetDAO.hentAktivitet(aktivitet.id.toLong()).status)
                    .isEqualTo(AktivitetStatus.AVBRUTT)
                assertOppsummering(aktiviteter.getOrNull(index + 1)?.id)
            }
        }
    }
}
