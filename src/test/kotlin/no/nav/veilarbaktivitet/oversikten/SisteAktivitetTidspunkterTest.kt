package no.nav.veilarbaktivitet.oversikten

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class SisteAktivitetTidspunkterTest {
    private val tidspunkt = Instant.now()

    @Test
    fun `velger nyeste samtalereferat uavhengig av rekkefølge og ID`() {
        val nyeste = AktivitetsplanMote(
            10L, tidspunkt.minus(1, ChronoUnit.DAYS), MoteEllerSamtalereferatType.SAMTALEREFERAT
        )
        val eldste = AktivitetsplanMote(
            30L, tidspunkt.minus(3, ChronoUnit.DAYS), MoteEllerSamtalereferatType.SAMTALEREFERAT
        )
        val mellomste = AktivitetsplanMote(
            20L, tidspunkt.minus(2, ChronoUnit.DAYS), MoteEllerSamtalereferatType.SAMTALEREFERAT
        )
        val gjennomfort = AktivitetsplanMote(
            40L, tidspunkt.minus(1, ChronoUnit.HOURS), MoteEllerSamtalereferatType.MOTE
        )
        val neste = AktivitetsplanMote(
            50L, tidspunkt.plus(1, ChronoUnit.DAYS), MoteEllerSamtalereferatType.MOTE
        )
        val senere = AktivitetsplanMote(
            60L, tidspunkt.plus(7, ChronoUnit.DAYS), MoteEllerSamtalereferatType.MOTE
        )

        val resultat = requireNotNull(
            listOf(nyeste, senere, eldste, gjennomfort, mellomste, neste).finnTidspunkter()
        )

        assertThat(resultat.sisteSamtalereferat).isEqualTo(SisteSamtalereferatDto(nyeste.tidspunkt, nyeste.id))
        assertThat(resultat.sisteGjennomforteMote).isEqualTo(MoteDto(gjennomfort.tidspunkt, gjennomfort.id))
        assertThat(resultat.nestePlanlagteMote).isEqualTo(MoteDto(neste.tidspunkt, neste.id))
    }

    @Test
    fun `returnerer det eneste samtalereferatet når personen ikke har møter`() {
        val referat = AktivitetsplanMote(
            10L, tidspunkt.minus(1, ChronoUnit.DAYS), MoteEllerSamtalereferatType.SAMTALEREFERAT
        )

        val resultat = requireNotNull(listOf(referat).finnTidspunkter())

        assertThat(resultat.sisteSamtalereferat).isEqualTo(SisteSamtalereferatDto(referat.tidspunkt, referat.id))
        assertThat(resultat.sisteGjennomforteMote).isNull()
        assertThat(resultat.nestePlanlagteMote).isNull()
    }

    @Test
    fun `returnerer null for siste samtalereferat når personen bare har møter`() {
        val mote = AktivitetsplanMote(
            10L, tidspunkt.minus(1, ChronoUnit.DAYS), MoteEllerSamtalereferatType.MOTE
        )

        val resultat = requireNotNull(listOf(mote).finnTidspunkter())

        assertThat(resultat.sisteSamtalereferat).isNull()
        assertThat(resultat.sisteGjennomforteMote).isEqualTo(MoteDto(mote.tidspunkt, mote.id))
        assertThat(resultat.nestePlanlagteMote).isNull()
    }
}
