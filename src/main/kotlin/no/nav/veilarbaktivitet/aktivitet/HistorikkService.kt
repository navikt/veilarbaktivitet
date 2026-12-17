package no.nav.veilarbaktivitet.aktivitet

import no.nav.veilarbaktivitet.aktivitet.AktivitetendringsType.*
import no.nav.veilarbaktivitet.aktivitet.Målgruppe.*
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetData
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetTransaksjonsType
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetTypeData
import no.nav.veilarbaktivitet.person.Innsender
import no.nav.veilarbaktivitet.stilling_fra_nav.Soknadsstatus
import no.nav.veilarbaktivitet.util.DateUtils
import no.nav.veilarbaktivitet.util.DateUtils.norskDato
import no.nav.veilarbaktivitet.util.DateUtils.norskDatoOgKlokkeslett
import org.springframework.stereotype.Service
import java.time.ZonedDateTime

@Service
class HistorikkService(
    private val aktivitetDAO: AktivitetDAO
) {

    fun hentHistorikk(aktivitetIder: List<AktivitetId>): Map<AktivitetId, Historikk> {
        if (aktivitetIder.isEmpty()) return emptyMap()

        val aktivitetVersjoner: Map<AktivitetId, List<AktivitetData>> =
            aktivitetDAO.hentAktivitetVersjoner(aktivitetIder)
        return lagHistorikkForAktiviteter(aktivitetVersjoner)
    }

}

fun lagHistorikkForAktiviteter(aktivitetVersjoner: Map<AktivitetId, List<AktivitetData>>): Map<AktivitetId, Historikk> {
    return aktivitetVersjoner.map { (aktivitetId, aktivitetVersjoner) ->
        val sorterteAktivitetVersjoner = aktivitetVersjoner.sortedBy { it.versjon }
        val endringer = sorterteAktivitetVersjoner.mapIndexed { index, aktivitetData ->
            val forrigeVersjon = sorterteAktivitetVersjoner.getOrNull(index - 1)
            val endringstyper = utledAktivitetendringsType(forrigeVersjon, aktivitetData)
            Endring(
                endretAvType = aktivitetData.endretAvType,
                endretAv = if (aktivitetData.endretAvType == Innsender.ARBEIDSGIVER) "Arbeidsgiver" else aktivitetData.endretAv,
                tidspunkt = DateUtils.dateToZonedDateTime(aktivitetData.endretDato),
                beskrivelseForVeileder = hentEndringstekster(
                    forrigeVersjon,
                    aktivitetData,
                    VEILEDER,
                    endringstyper
                ),
                beskrivelseForBruker = hentEndringstekster(
                    forrigeVersjon,
                    aktivitetData,
                    BRUKER,
                    endringstyper
                ),
                beskrivelseForArkiv = hentEndringstekster(
                    forrigeVersjon,
                    aktivitetData,
                    ARKIV,
                    endringstyper
                ),
                versjonsId = aktivitetData.versjon,
                forrigeVersjonsId = forrigeVersjon?.id
            )
        }
        val endringerSortertMedNyesteEndringFørst = endringer.sortedByDescending { it.tidspunkt }
        aktivitetId to Historikk(endringer = endringerSortertMedNyesteEndringFørst)
    }.toMap()
}

private fun hentEndringstekster(
    forrigeVersjon: AktivitetData?,
    oppdatertVersjon: AktivitetData,
    målgruppe: Målgruppe,
    endringstyper: List<AktivitetendringsType>,
): String {
    val endretAvTekst = when (målgruppe) {
        VEILEDER -> endretAvTekstTilVeileder(oppdatertVersjon.endretAvType, oppdatertVersjon.endretAv)
        BRUKER -> endretAvTekstTilBruker(oppdatertVersjon.endretAvType)
        ARKIV -> endretAvTekstTilArkiv(oppdatertVersjon.endretAvType, oppdatertVersjon.endretAv)
    }

    val endringstekster = endringstyper.map { endringstype ->
        when (endringstype) {
            BLE_HISTORISK -> "Aktiviteten ble automatisk arkivert"
            OPPRETTET -> "$endretAvTekst opprettet aktiviteten"
            OPPRETTET_SOM_AVTALT -> "$endretAvTekst opprettet aktiviteten. Den er automatisk merket som \"Avtalt med NAV\""
            BLITT_AVTALT -> "$endretAvTekst merket aktiviteten som \"Avtalt med NAV\""
            KASSERT -> "$endretAvTekst kasserte aktiviteten"
            ANTALL_SOKNADER_I_AVTALE_ENDRET -> "$endretAvTekst endret antall søknader fra ${forrigeVersjon?.sokeAvtaleAktivitetData?.antallStillingerIUken} til ${oppdatertVersjon.sokeAvtaleAktivitetData?.antallStillingerIUken}"
            STATUS_ENDRET -> "$endretAvTekst flyttet aktiviteten fra ${forrigeVersjon?.status?.text} til ${oppdatertVersjon.status?.text}"
            TIL_DATO_ENDRET -> {
                val tilDatoString = if (forrigeVersjon?.tilDato !== null) norskDato(forrigeVersjon.tilDato) else "ingen dato"
                "$endretAvTekst endret \"Til dato\" på aktiviteten fra $tilDatoString til ${norskDato(oppdatertVersjon.tilDato)}"
            }
            FRA_DATO_ENDRET -> {
                val fraDatoString = if (forrigeVersjon?.fraDato !== null) norskDato(forrigeVersjon.fraDato) else "ingen dato"
                "$endretAvTekst endret \"Fra dato\" på aktiviteten fra $fraDatoString til ${norskDato(oppdatertVersjon.fraDato)}"
            }
            STILLINGSOK_ETIKETT_ENDRET -> {
                val nyEtikett = oppdatertVersjon.stillingsSoekAktivitetData.stillingsoekEtikett?.text ?: "Ingen"
                "$endretAvTekst endret tilstand til $nyEtikett"
            }
            MOTE_TIDSPUNKT_ENDRET -> {
                val fra = forrigeVersjon?.fraDato?.let { norskDatoOgKlokkeslett(it) } ?: "ingen dato"
                val til = oppdatertVersjon?.fraDato?.let {norskDatoOgKlokkeslett(it)} ?: "ingen dato"
                "$endretAvTekst endret tid for møtet fra $fra til $til"
            }
            MOTE_DELTAGERE_ENDRET -> "$endretAvTekst endret deltakere på møtet"
            MOTE_STED_ENDRET -> "$endretAvTekst endret sted for møtet fra ${forrigeVersjon?.moteData?.adresse ?: "ingen adresse"} til ${oppdatertVersjon.moteData.adresse ?: "ingen adresse"}"
            MOTE_KANAL_ENDRET -> "$endretAvTekst endret kanal for møtet fra ${forrigeVersjon?.moteData?.kanal?.tekst ?: "ingen kanal"} til ${oppdatertVersjon.moteData?.kanal?.tekst ?: "ingen kanal"}"
            MOTE_FORBEREDELSER_ENDRET -> "$endretAvTekst endret møteforberedelser"
            REFERAT_OPPRETTET -> "$endretAvTekst opprettet referat"
            REFERAT_ENDRET -> "$endretAvTekst endret referatet"
            REFERAT_PUBLISERT -> "$endretAvTekst delte referatet"
            FORHAANDSORIENTERING_LEST -> {
                val sittEllerDitt = if (målgruppe == BRUKER) "ditt" else "sitt"
                "$endretAvTekst bekreftet å ha lest informasjon om ansvaret $sittEllerDitt"
            }
            DEL_CV_SVART -> {
                val svar = if (oppdatertVersjon.stillingFraNavData?.cvKanDelesData?.kanDeles ?: false) "Ja" else "Nei"
                "$endretAvTekst svarte '$svar' på spørsmålet \"Er du interessert i denne stillingen?\""
            }
            SOKNADSSTATUS_ENDRET -> {
                val status =
                    if (oppdatertVersjon.stillingFraNavData?.soknadsstatus !== null) oppdatertVersjon.stillingFraNavData.soknadsstatus.text else "Ingen"
                "$endretAvTekst endret tilstand til $status"
            }
            IKKE_FATT_JOBBEN, FATT_JOBBEN ->  "$endretAvTekst avsluttet aktiviteten fordi kandidaten har ${oppdatertVersjon.stillingFraNavData.soknadsstatus.text}"
            TITTEL_ENDRET -> "$endretAvTekst endret tittelen på aktiviteten fra \"${forrigeVersjon?.tittel}\" til \"${oppdatertVersjon.tittel}\""
            BESKRIVELSE_ENDRET -> "$endretAvTekst endret beskrivelsen på aktiviteten fra ${forrigeVersjon?.beskrivelse} til ${oppdatertVersjon.beskrivelse}"
            ARBEIDSGIVER_ENDRET -> "$endretAvTekst endret arbeidsgiver på aktiviteten fra \"${forrigeVersjon?.stillingsSoekAktivitetData?.arbeidsgiver ?: ""}\" til \"${oppdatertVersjon.stillingsSoekAktivitetData?.arbeidsgiver ?: ""}\""
            KONTAKTPERSON_ENDRET -> "$endretAvTekst endret kontaktperson på aktiviteten fra \"${forrigeVersjon?.stillingsSoekAktivitetData?.kontaktPerson ?: ""}\" til \"${oppdatertVersjon.stillingsSoekAktivitetData?.kontaktPerson ?: ""}\""
            ARBEIDSSTED_ENDRET -> "$endretAvTekst endret arbeidssted på aktiviteten fra \"${forrigeVersjon?.stillingsSoekAktivitetData?.arbeidssted ?: ""}\" til \"${oppdatertVersjon.stillingsSoekAktivitetData?.arbeidssted ?: ""}\""
            LENKE_ENDRET -> "$endretAvTekst endret lenke på aktiviteten fra \"${forrigeVersjon?.lenke ?: ""}\" til \"${oppdatertVersjon.lenke ?: ""}\""
            AVTALE_OPPFOLGING_ENDRET -> "$endretAvTekst endret avtaleoppfølging på aktiviteten fra \"${forrigeVersjon?.sokeAvtaleAktivitetData?.avtaleOppfolging ?: ""}\" til \"${oppdatertVersjon.sokeAvtaleAktivitetData?.avtaleOppfolging ?: ""}\""
            DETALJER_ENDRET -> "$endretAvTekst endret detaljer på aktiviteten"
        }
    }
    return slåSammenEndringstekster(endringstekster, endretAvTekst)
}

fun slåSammenEndringstekster(tekster: List<String>, endretAv: String): String {
    if (tekster.isEmpty() || tekster.size == 1) return tekster.firstOrNull() ?: ""
    return tekster.mapIndexed { index, endringstekst ->
        if (index == 0) endringstekst
        else if (index == tekster.size -1) endringstekst.replace(endretAv, " og")
        else endringstekst.replace(endretAv, ",")
    }.joinToString(separator = "")
}

fun endretAvTekstTilArkiv(innsender: Innsender, endretAv: String?) = when (innsender) {
    Innsender.BRUKER -> "Bruker"
    Innsender.ARBEIDSGIVER -> "Arbeidsgiver"
    Innsender.TILTAKSARRANGOER -> "Tiltaksarrangør${endretAv?.let { " $it" } ?: ""}"
    Innsender.NAV, Innsender.ARENAIDENT -> "NAV"
    Innsender.SYSTEM -> "NAV"
}

fun endretAvTekstTilVeileder(innsender: Innsender, endretAv: String?) = when (innsender) {
    Innsender.BRUKER -> "Bruker"
    Innsender.ARBEIDSGIVER -> "Arbeidsgiver"
    Innsender.TILTAKSARRANGOER -> "Tiltaksarrangør${endretAv?.let { " $it" } ?: ""}"
    Innsender.NAV, Innsender.ARENAIDENT -> endretAv?.let { "$endretAv" } ?: "NAV"
    Innsender.SYSTEM -> "NAV"
}

fun endretAvTekstTilBruker(innsender: Innsender) = when (innsender) {
    Innsender.BRUKER -> "Du"
    Innsender.ARBEIDSGIVER -> "Arbeidsgiver"
    Innsender.TILTAKSARRANGOER -> "Tiltaksarrangør"
    Innsender.NAV, Innsender.ARENAIDENT, Innsender.SYSTEM -> "NAV"
}

typealias AktivitetId = Long

data class Historikk(
    val endringer: List<Endring>
)

data class Endring(
    val endretAvType: Innsender,
    val endretAv: String?,
    val tidspunkt: ZonedDateTime,
    val beskrivelseForVeileder: String,
    val beskrivelseForBruker: String,
    val beskrivelseForArkiv: String,
    val versjonsId: Long,
    val forrigeVersjonsId: Long?,
)

private enum class Målgruppe {
    VEILEDER,
    BRUKER,
    ARKIV
}

fun utledAktivitetendringsType(forrigeVersjon: AktivitetData?, oppdatertVersjon: AktivitetData): List<AktivitetendringsType> {
    // Endringer som bare oppstår alene
    if (forrigeVersjon == null) {
        return if (oppdatertVersjon.isAvtalt) listOf(OPPRETTET_SOM_AVTALT)
        else listOf(OPPRETTET)
    }
    if (forrigeVersjon.historiskDato == null && oppdatertVersjon.historiskDato != null) return listOf(BLE_HISTORISK)
    if (oppdatertVersjon.transaksjonsType == AktivitetTransaksjonsType.KASSERT) return listOf(KASSERT)

    val endringer = mutableListOf<AktivitetendringsType>()
    if (forrigeVersjon.status != oppdatertVersjon.status) endringer.add(STATUS_ENDRET)
    if (!forrigeVersjon.isAvtalt && oppdatertVersjon.isAvtalt) endringer.add(BLITT_AVTALT)
    if (oppdatertVersjon.aktivitetType != AktivitetTypeData.MOTE && forrigeVersjon.tilDato != oppdatertVersjon.tilDato)
        endringer.add(TIL_DATO_ENDRET)
    if (oppdatertVersjon.aktivitetType != AktivitetTypeData.MOTE && forrigeVersjon.fraDato != oppdatertVersjon.fraDato)
        endringer.add(FRA_DATO_ENDRET)
    if (erMøtetidspunktEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(MOTE_TIDSPUNKT_ENDRET)
    if (erMoteDeltakereEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(MOTE_DELTAGERE_ENDRET)
    if (erMøtestedEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(MOTE_STED_ENDRET)
    if (erMøtekanalEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(MOTE_KANAL_ENDRET)
    if (erMøteForberedelserEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(MOTE_FORBEREDELSER_ENDRET)
    if (erReferatOpprettet(forrigeVersjon, oppdatertVersjon)) endringer.add(REFERAT_OPPRETTET)
    if (erReferatEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(REFERAT_ENDRET)
    if (erReferatPublisert(forrigeVersjon, oppdatertVersjon)) endringer.add(REFERAT_PUBLISERT)
    if (erStillingsokEtikettEndret(forrigeVersjon, oppdatertVersjon)) { endringer.add(STILLINGSOK_ETIKETT_ENDRET) }
    if (erForhaandsorienteringBlittLest(oppdatertVersjon)) endringer.add(FORHAANDSORIENTERING_LEST)
    if (harCvDeltBlittBesvart(forrigeVersjon, oppdatertVersjon)) endringer.add(DEL_CV_SVART)
    if (erSøknadsstatusEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(SOKNADSSTATUS_ENDRET)
    if (erEndretTilIkkeFåttJobben(forrigeVersjon, oppdatertVersjon)) endringer.add(IKKE_FATT_JOBBEN)
    if (erEndretTilFåttJobben(forrigeVersjon, oppdatertVersjon)) endringer.add(FATT_JOBBEN)
    if (forrigeVersjon.tittel != oppdatertVersjon.tittel) endringer.add(TITTEL_ENDRET)
    if (forrigeVersjon.beskrivelse != oppdatertVersjon.beskrivelse) endringer.add(BESKRIVELSE_ENDRET)
    if (erDetaljerEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(DETALJER_ENDRET)
    if (erAntallSoknaderIAvtaleEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(ANTALL_SOKNADER_I_AVTALE_ENDRET)
    if (erArbeidsgiverEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(ARBEIDSGIVER_ENDRET)
    if (erKontaktpersonEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(KONTAKTPERSON_ENDRET)
    if (erArbeidsstedEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(ARBEIDSSTED_ENDRET)
    if (erLenkeEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(LENKE_ENDRET)
    if (erAvtaleOppfolgingEndret(forrigeVersjon, oppdatertVersjon)) endringer.add(AVTALE_OPPFOLGING_ENDRET)
    return endringer
}

private fun erMøtetidspunktEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE) return false
    val startTidspunktEndret = forrigeVersjon.fraDato != oppdatertVersjon.fraDato
    val sluttTidspunktEndret = forrigeVersjon.tilDato != oppdatertVersjon.tilDato
    return startTidspunktEndret || sluttTidspunktEndret
}

private fun erMoteDeltakereEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE) return false

    fun deltakerInnhold(aktivitet: AktivitetData) =
        aktivitet.moteData.motedeltakere
            .groupingBy { Triple(it.navn, it.roller.toSet(), it.navIdent) }
            .eachCount()

    return deltakerInnhold(forrigeVersjon) != deltakerInnhold(oppdatertVersjon)
}

private fun erMøtestedEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE) return false
    return forrigeVersjon.moteData.adresse != oppdatertVersjon.moteData.adresse
}

private fun erMøtekanalEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE) return false
    return forrigeVersjon.moteData.kanal != oppdatertVersjon.moteData.kanal
}

private fun erMøteForberedelserEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE) return false
    return forrigeVersjon.moteData.forberedelser != oppdatertVersjon.moteData.forberedelser
}

private fun erReferatOpprettet(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE && forrigeVersjon.aktivitetType != AktivitetTypeData.SAMTALEREFERAT) return false
    return forrigeVersjon.moteData.referat.isNullOrEmpty() && !oppdatertVersjon.moteData.referat.isNullOrEmpty()
}

private fun erReferatEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE && forrigeVersjon.aktivitetType != AktivitetTypeData.SAMTALEREFERAT) return false
    return !forrigeVersjon.moteData.referat.isNullOrEmpty() &&
            (forrigeVersjon.moteData.referat != oppdatertVersjon.moteData.referat)
}

private fun erReferatPublisert(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType != AktivitetTypeData.MOTE && forrigeVersjon.aktivitetType != AktivitetTypeData.SAMTALEREFERAT) return false
    return !forrigeVersjon.moteData.isReferatPublisert && oppdatertVersjon.moteData.isReferatPublisert
}

private fun erStillingsokEtikettEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.stillingsSoekAktivitetData == null) return false
    return forrigeVersjon.stillingsSoekAktivitetData?.stillingsoekEtikett != oppdatertVersjon.stillingsSoekAktivitetData?.stillingsoekEtikett
}

private fun erForhaandsorienteringBlittLest(oppdatertVersjon: AktivitetData): Boolean {
    return oppdatertVersjon.transaksjonsType == AktivitetTransaksjonsType.FORHAANDSORIENTERING_LEST
}

private fun harCvDeltBlittBesvart(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (oppdatertVersjon.stillingFraNavData?.cvKanDelesData == null) return false
    return forrigeVersjon.stillingFraNavData?.cvKanDelesData?.kanDeles == null && oppdatertVersjon.stillingFraNavData.cvKanDelesData.kanDeles != null
}

private fun erSøknadsstatusEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.stillingFraNavData?.soknadsstatus == null) return false
    return forrigeVersjon.stillingFraNavData.soknadsstatus != oppdatertVersjon.stillingFraNavData?.soknadsstatus
}

private fun erEndretTilIkkeFåttJobben(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.stillingFraNavData == null) return false
    return forrigeVersjon.stillingFraNavData?.soknadsstatus != Soknadsstatus.IKKE_FATT_JOBBEN && oppdatertVersjon.stillingFraNavData?.soknadsstatus == Soknadsstatus.IKKE_FATT_JOBBEN
}

private fun erEndretTilFåttJobben(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.stillingFraNavData == null) return false
    return forrigeVersjon.stillingFraNavData?.soknadsstatus != Soknadsstatus.FATT_JOBBEN && oppdatertVersjon.stillingFraNavData?.soknadsstatus == Soknadsstatus.FATT_JOBBEN
}

private fun erAntallSoknaderIAvtaleEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.sokeAvtaleAktivitetData == null) return false
    return forrigeVersjon.sokeAvtaleAktivitetData.antallStillingerIUken != oppdatertVersjon.sokeAvtaleAktivitetData?.antallStillingerIUken
}

private fun erArbeidsgiverEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType == AktivitetTypeData.JOBBSOEKING &&
        forrigeVersjon.stillingsSoekAktivitetData?.arbeidsgiver != oppdatertVersjon.stillingsSoekAktivitetData?.arbeidsgiver) return true
    return false;
}

private fun erKontaktpersonEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType == AktivitetTypeData.JOBBSOEKING &&
        forrigeVersjon.stillingsSoekAktivitetData?.kontaktPerson != oppdatertVersjon.stillingsSoekAktivitetData?.kontaktPerson) return true
    return false;
}

private fun erArbeidsstedEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType == AktivitetTypeData.JOBBSOEKING &&
        forrigeVersjon.stillingsSoekAktivitetData?.arbeidssted != oppdatertVersjon.stillingsSoekAktivitetData?.arbeidssted) return true
    return false;
}

private fun erLenkeEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.lenke != oppdatertVersjon.lenke) return true
    return false;
}

private fun erAvtaleOppfolgingEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    if (forrigeVersjon.aktivitetType == AktivitetTypeData.SOKEAVTALE &&
        forrigeVersjon.sokeAvtaleAktivitetData.avtaleOppfolging != oppdatertVersjon.sokeAvtaleAktivitetData.avtaleOppfolging) return true
    return false;
}

// TODO: Kanskje teste denne grundig?
private fun erDetaljerEndret(forrigeVersjon: AktivitetData, oppdatertVersjon: AktivitetData): Boolean {
    val egenAktivitetDataEndret = forrigeVersjon.egenAktivitetData != oppdatertVersjon.egenAktivitetData
    val iJobbAktivitetDataEndret = forrigeVersjon.iJobbAktivitetData != oppdatertVersjon.iJobbAktivitetData
    val behandlingAktivitetDataEndret = forrigeVersjon.behandlingAktivitetData != oppdatertVersjon.behandlingAktivitetData
    val eksternAktivitetDataEndret = forrigeVersjon.eksternAktivitetData != oppdatertVersjon.eksternAktivitetData
    return egenAktivitetDataEndret || iJobbAktivitetDataEndret || behandlingAktivitetDataEndret || eksternAktivitetDataEndret
}


enum class AktivitetendringsType {
    // Endringer som opptrer alene
    BLE_HISTORISK,
    OPPRETTET,
    OPPRETTET_SOM_AVTALT,
    KASSERT,

    // Endringer som kan opptre sammen med andre endringer
    STATUS_ENDRET,
    BLITT_AVTALT,
    TIL_DATO_ENDRET,
    FRA_DATO_ENDRET,
    STILLINGSOK_ETIKETT_ENDRET,
    MOTE_TIDSPUNKT_ENDRET,
    MOTE_DELTAGERE_ENDRET,
    MOTE_STED_ENDRET,
    MOTE_KANAL_ENDRET,
    MOTE_FORBEREDELSER_ENDRET,
    REFERAT_OPPRETTET,
    REFERAT_ENDRET,
    REFERAT_PUBLISERT,
    FORHAANDSORIENTERING_LEST,
    DEL_CV_SVART,
    SOKNADSSTATUS_ENDRET,
    IKKE_FATT_JOBBEN,
    FATT_JOBBEN,
    TITTEL_ENDRET,
    BESKRIVELSE_ENDRET,
    DETALJER_ENDRET,
    ANTALL_SOKNADER_I_AVTALE_ENDRET,
    ARBEIDSGIVER_ENDRET,
    KONTAKTPERSON_ENDRET,
    ARBEIDSSTED_ENDRET,
    LENKE_ENDRET,
    AVTALE_OPPFOLGING_ENDRET,
}
