package no.nav.veilarbaktivitet.oversikten

import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class SisteAktivitetTidspunkterTest {
    private val now = Instant.parse("2026-11-27T01:00:00Z")

    @Test
    fun `et pågående møte skal fortsatt være neste planlagte møte`() {
        val møte = mote(1, now.minusSeconds(3600), now.plusSeconds(3600))

        val melding = listOf(møte).finnTidspunkter(now)!!

        assertThat(melding.sisteGjennomforteMote).isNull()
        assertThat(melding.nestePlanlagteMote).isEqualTo(MoteDto(møte.tidspunkt, møte.id))
    }

    @Test
    fun `møtet blir gjennomført først når sluttidspunktet er passert`() {
        val møte = mote(1, now.minusSeconds(3600), now)

        val vedSlutt = listOf(møte).finnTidspunkter(now)!!
        val etterSlutt = listOf(møte).finnTidspunkter(now.plusNanos(1))!!

        assertThat(vedSlutt.sisteGjennomforteMote).isNull()
        assertThat(vedSlutt.nestePlanlagteMote).isEqualTo(MoteDto(møte.tidspunkt, møte.id))
        assertThat(etterSlutt.sisteGjennomforteMote).isEqualTo(MoteDto(møte.tidspunkt, møte.id))
        assertThat(etterSlutt.nestePlanlagteMote).isNull()
    }

    @Test
    fun `velger siste avsluttede og neste planlagte møte etter sluttidspunkt uten å endre fraDato i meldingen`() {
        val gjennomført = mote(1, now.minusSeconds(7200), now.minusSeconds(3600))
        val pågående = mote(2, now.minusSeconds(1800), now.plusSeconds(1800))
        val fremtidig = mote(3, now.plusSeconds(3600), now.plusSeconds(7200))

        val melding = listOf(fremtidig, pågående, gjennomført).finnTidspunkter(now)!!

        assertThat(melding.sisteGjennomforteMote).isEqualTo(MoteDto(gjennomført.tidspunkt, gjennomført.id))
        assertThat(melding.nestePlanlagteMote).isEqualTo(MoteDto(pågående.tidspunkt, pågående.id))
    }

    @Test
    fun `samtalereferat uten sluttidspunkt skal fortsatt være med i meldingen`() {
        val referat = AktivitetsplanMote(1, now.minusSeconds(3600), MoteEllerSamtalereferatType.SAMTALEREFERAT, null, AktivitetStatus.FULLFORT)

        val melding = listOf(referat).finnTidspunkter(now)!!

        assertThat(melding.sisteSamtalereferat).isEqualTo(SisteSamtalereferatDto(referat.tidspunkt, referat.id))
        assertThat(melding.sisteGjennomforteMote).isNull()
        assertThat(melding.nestePlanlagteMote).isNull()
    }

    private fun mote(id: Long, fra: Instant, til: Instant) =
        AktivitetsplanMote(id, fra, MoteEllerSamtalereferatType.MOTE, til, AktivitetStatus.PLANLAGT)

    @Test
    fun `fullført møte er gjennomført selv om tilDato ikke har passert`() {
        val møte = mote(1, now.plusSeconds(3600), now.plusSeconds(7200)).copy(status = AktivitetStatus.FULLFORT)

        val melding = listOf(møte).finnTidspunkter(now)!!

        assertThat(melding.sisteGjennomforteMote).isEqualTo(MoteDto(møte.tidspunkt, møte.id))
        assertThat(melding.nestePlanlagteMote).isNull()
    }
}
