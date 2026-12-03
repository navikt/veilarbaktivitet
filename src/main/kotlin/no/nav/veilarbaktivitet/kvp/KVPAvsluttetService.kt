package no.nav.veilarbaktivitet.kvp

import no.nav.veilarbaktivitet.aktivitet.AktivitetDAO
import no.nav.veilarbaktivitet.aktivitet.AktivitetService
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetData
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetTransaksjonsType
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetTypeData
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.SporingsData
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.spesialEndringer.StatusEndring
import no.nav.veilarbaktivitet.oversikten.OversiktenService
import no.nav.veilarbaktivitet.person.Innsender
import no.nav.veilarbaktivitet.person.Person
import org.springframework.stereotype.Service
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.*

@Service
class KVPAvsluttetService(
    private val aktivitetDAO: AktivitetDAO,
    private val oversiktenService: OversiktenService,
    private val aktivitetService: AktivitetService
) {

    private fun settAktiviteterInomKVPPeriodeTilAvbrutt(
        aktoerId: Person.AktorId,
        avsluttetBegrunnelse: String,
        kvpAvsluttetTidspunkt: Date
    ) {
        val avbrutteAktiviteter = aktivitetDAO.hentAktiviteterForAktorId(aktoerId)
            .filter(::filtrerKontorSperretOgStatusErIkkeAvBruttEllerFullfort)
            .filter(::filtrerEksterneAktiviteter)
            .filter { aktivitet -> aktivitet.opprettetDato.before(kvpAvsluttetTidspunkt) }
            .map { aktivitet ->
                aktivitetService.oppdaterStatus(
                    aktivitet, StatusEndring(
                        aktivitet.id,
                        aktivitet.versjon,
                        sporingsData = SporingsData(
                            "System",
                            Innsender.SYSTEM,
                            ZonedDateTime.now(ZoneOffset.UTC)
                        ),
                        AktivitetStatus.AVBRUTT,
                        avsluttetBegrunnelse
                    )
                )
            }
            .onEach { aktivitet ->
                if (erAvbruttMoteEllerSamtalereferat(aktivitet)) {
                    oversiktenService.lagreStoppMeldingOmUdeltSamtalereferatIUtboks(
                        aktivitet.aktorId, aktivitet.id
                    )
                }
            }

        if (avbrutteAktiviteter.any(::erAvbruttMoteEllerSamtalereferat)) {
            oversiktenService.lagreOppdaterSisteMøteMelding(aktoerId)
        }
    }

    fun håndterKvpAvsluttet(aktoerId: Person.AktorId, begrunnelse: Optional<String>, sluttDato: Optional<Date>) {
        val kvpAvsluttetTidspunkt =
            sluttDato.orElseThrow { IllegalArgumentException("Mangler sluttDato/avsluttet for KVP AVSLUTTET") }
        settAktiviteterInomKVPPeriodeTilAvbrutt(aktoerId, begrunnelse.orElse("KVP avsluttet"), kvpAvsluttetTidspunkt)
    }


    private fun filtrerKontorSperretOgStatusErIkkeAvBruttEllerFullfort(aktivitetData: AktivitetData): Boolean {
        return aktivitetData.kontorsperreEnhetId != null && erAktiv(aktivitetData)
    }

    private fun erAktiv(aktivitetData: AktivitetData): Boolean {
        val aktivitetStatus = aktivitetData.status
        return aktivitetStatus != AktivitetStatus.AVBRUTT && aktivitetStatus != AktivitetStatus.FULLFORT
    }

    private fun filtrerEksterneAktiviteter(aktivitetData: AktivitetData): Boolean {
        return AktivitetTypeData.EKSTERNAKTIVITET != aktivitetData.aktivitetType
    }

    private fun erAvbruttMoteEllerSamtalereferat(aktivitet: AktivitetData): Boolean {
        return (aktivitet.aktivitetType == AktivitetTypeData.MOTE ||
                aktivitet.aktivitetType == AktivitetTypeData.SAMTALEREFERAT) &&
                aktivitet.status == AktivitetStatus.AVBRUTT
    }
}
