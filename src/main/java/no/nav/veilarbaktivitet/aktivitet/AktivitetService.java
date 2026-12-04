package no.nav.veilarbaktivitet.aktivitet;

import lombok.AllArgsConstructor;
import no.nav.common.types.identer.EnhetId;
import no.nav.veilarbaktivitet.aktivitet.domain.*;
import no.nav.veilarbaktivitet.aktivitet.domain.PlanlagtMote;
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.AktivitetsEndring;
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.AktivitetsEndringUtil;
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.AktivitetsOpprettelse;
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.Mote;
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.spesialEndringer.EtikettEndring;
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.spesialEndringer.ReferatEndring;
import no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.spesialEndringer.StatusEndring;
import no.nav.veilarbaktivitet.avtalt_med_nav.AvtaltMedNavService;
import no.nav.veilarbaktivitet.avtalt_med_nav.Forhaandsorientering;
import no.nav.veilarbaktivitet.oppfolging.periode.IngenGjeldendePeriodeException;
import no.nav.veilarbaktivitet.oversikten.OversiktenService;
import no.nav.veilarbaktivitet.person.Innsender;
import no.nav.veilarbaktivitet.person.Person;
import no.nav.veilarbaktivitet.planlagteMoter.PlanlagteMoterDAO;
import no.nav.veilarbaktivitet.stilling_fra_nav.LivslopsStatus;
import no.nav.veilarbaktivitet.util.DateUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

import static java.util.Optional.ofNullable;
import static no.nav.common.utils.StringUtils.nullOrEmpty;
import static no.nav.veilarbaktivitet.aktivitet.domain.AktivitetDomeneReglerKt.erMoteMedPassertSluttdato;
import static no.nav.veilarbaktivitet.aktivitet.domain.AktivitetDomeneReglerKt.erPlanlagtMote;
import static no.nav.veilarbaktivitet.aktivitet.domain.aktiviteter.AktivitetsOpprettelseUtil.tilAktivitetsData;

@Service
@AllArgsConstructor
public class AktivitetService {

    private static final Set<AktivitetTypeData> TYPER_SOM_OPPDATERER_SISTE_AKTIVITET_MELDING =
        Set.of(
                AktivitetTypeData.MOTE,
                AktivitetTypeData.SAMTALEREFERAT
        );

    private final AktivitetDAO aktivitetDAO;
    private final AvtaltMedNavService avtaltMedNavService;
    private final MetricService metricService;
    private final OversiktenService oversiktenService;
    private final PlanlagteMoterDAO planlagteMoterDAO;
    private final no.nav.veilarbaktivitet.aktivitet.PlanlagteMoterDAO planlagteMoterOppslagDAO;

    @Transactional
    public AktivitetData lagreOppdatertAktivitet(AktivitetData aktivitet) {
        var oppdatert = aktivitetDAO.oppdaterAktivitet(aktivitet);
        oppdaterMotePlanlagtStatusHvisRelevant(oppdatert);
        return oppdatert;
    }

    private void oppdaterMotePlanlagtStatusHvisRelevant(AktivitetData aktivitet) {
        if (aktivitet.getAktivitetType() != AktivitetTypeData.MOTE) return;
        if (erPlanlagtMote(aktivitet)) {
            planlagteMoterDAO.lagrePlanlagtMote(
                    aktivitet.getId(), aktivitet.getAktorId(), aktivitet.getVersjon(), aktivitet.getTilDato().toInstant());
        } else {
            planlagteMoterDAO.slettPlanlagtMote(aktivitet.getId());
        }
    }

    private void publiserSisteMoteHvisSluttdatoErPassert(AktivitetData aktivitet) {
        if (erMoteMedPassertSluttdato(aktivitet)) {
            oversiktenService.lagreOppdaterSisteMøteMelding(aktivitet.getAktorId());
        }
    }

    @Transactional
    public void slettPlanlagteMoterForAktor(Person.AktorId aktorId) {
        planlagteMoterDAO.slettPlanlagteMoterForAktor(aktorId);
    }

    public List<PlanlagtMote> hentPlanlagteMoterPersonHarTilgangTil(
            Person.AktorId aktorId, Predicate<EnhetId> harTilgangTilEnhet) {
        // Cache oppslag på enheter hvis det skulle være flere forskjellige, mulig det finnes cache in AuthService via poao-tilgang bibloteket
        Map<EnhetId, Boolean> enheterMedTilgang = new HashMap<>();
        return planlagteMoterOppslagDAO.hentPlanlagteMoter(aktorId, new Date()).stream()
                .filter(mote -> {
                    var enhet = mote.getKontorsperreEnhetId();
                    return enhet == null || enheterMedTilgang.computeIfAbsent(enhet, harTilgangTilEnhet::test);
                })
                .toList();
    }

    public List<PlanlagtMote> hentIkkeFerdigstilteMoterOgReferaterPersonHarTilgangTil(
            Person.AktorId aktorId, Predicate<EnhetId> harTilgangTilEnhet) {
        // Cache oppslag på enheter hvis det skulle være flere forskjellige, mulig det finnes cache in AuthService via poao-tilgang bibloteket
        Map<EnhetId, Boolean> enheterMedTilgang = new HashMap<>();
        return planlagteMoterDAO.hentIkkeFerdigstilteMoterOgReferater(aktorId).stream()
                .filter(mote -> {
                    var enhet = mote.getKontorsperreEnhetId();
                    return enhet == null || enheterMedTilgang.computeIfAbsent(enhet, harTilgangTilEnhet::test);
                })
                .toList();
    }

    public List<AktivitetData> hentAktiviteterForAktorId(Person.AktorId aktorId) {
        var aktiviteter = aktivitetDAO.hentAktiviteterForAktorId(aktorId);
        var fhoIder = aktiviteter.stream().map(AktivitetData::getFhoId).toList();
        var forhaandsorienteringer = avtaltMedNavService.hentFHO(fhoIder);

        var aktivitetVersjoner = aktiviteter.stream()
                .map(aktivitet -> new AktivitetDAO.AktivitetVersjon(aktivitet.getId(), aktivitet.getVersjon()))
                .toList();

        var deltakerePerVersjon = aktivitetDAO.hentMotedeltakere(aktivitetVersjoner);

        return aktiviteter.stream()
                .map(mergeMedForhaandsorientering(forhaandsorienteringer))
                .map(mergeMedMotedeltakere(deltakerePerVersjon))
                .toList();
    }

    public AktivitetData hentAktivitetMedForhaandsorientering(long id) {
        var aktivitet = aktivitetDAO.hentAktivitet(id);
        var fho = avtaltMedNavService.hentFHO(aktivitet.getFhoId());

        return aktivitet
                .withForhaandsorientering(fho)
                .withFhoId(fho == null ? null : fho.getId());
    }

    public Long hentPortefoljeKafkaOffsetAiven(long aktivitetId, long versjon) {
        return aktivitetDAO.hentPortefoljeKafkaOffsetAiven(aktivitetId, versjon);
    }

    public AktivitetData hentAktivitetVersjon(long aktivitetId, long versjon) {
        return aktivitetDAO.hentAktivitetVersion(aktivitetId, versjon);
    }

    public List<AktivitetData> hentAktivitetVersjoner(long id) {
        return aktivitetDAO.hentAktivitetVersjoner(id);
    }

    @Transactional
    public AktivitetData opprettAktivitetIDB(AktivitetsOpprettelse aktivitet) throws IngenGjeldendePeriodeException {
        var nyAktivivitet = tilAktivitetsData(aktivitet);
        var opprettetAktivitet = aktivitetDAO.opprettNyAktivitet(nyAktivivitet);
        oppdaterMotePlanlagtStatusHvisRelevant(opprettetAktivitet);

        if (TYPER_SOM_OPPDATERER_SISTE_AKTIVITET_MELDING.contains(opprettetAktivitet.getAktivitetType())) {
            oversiktenService.lagreOppdaterSisteMøteMelding(opprettetAktivitet.getAktorId());
        }

        metricService.opprettNyAktivitetMetrikk(opprettetAktivitet);
        return opprettetAktivitet;
    }

    @Transactional
    public AktivitetData oppdaterStatus(AktivitetData originalAktivitet, StatusEndring aktivitet) {
        var nyAktivitet = originalAktivitet
                .toBuilder()
                .status(aktivitet.getStatus())
                .endretAv(aktivitet.getSporingsData().getEndretAv())
                .endretAvType(aktivitet.getSporingsData().getEndretAvType())
                .endretDato(DateUtils.zonedDateTimeToDate(aktivitet.getSporingsData().getEndretDato()))
                .avsluttetKommentar(aktivitet.getAvsluttetKommentar())
                .transaksjonsType(AktivitetTransaksjonsType.STATUS_ENDRET)
                .build();

        if(nyAktivitet.getStatus() == AktivitetStatus.AVBRUTT || nyAktivitet.getStatus() == AktivitetStatus.FULLFORT){
            avtaltMedNavService.settVarselFerdig(originalAktivitet.getFhoId());
        }

        var oppdatertAktivitet = lagreOppdatertAktivitet(nyAktivitet);
        if(erAvbruttMoteEllerSamtalereferat(oppdatertAktivitet)){
            oversiktenService.lagreStoppMeldingOmUdeltSamtalereferatIUtboks(nyAktivitet.getAktorId(), nyAktivitet.getId());
        }
        if (TYPER_SOM_OPPDATERER_SISTE_AKTIVITET_MELDING.contains(oppdatertAktivitet.getAktivitetType())
                && (oppdatertAktivitet.getStatus() == AktivitetStatus.AVBRUTT
                || oppdatertAktivitet.getStatus() == AktivitetStatus.FULLFORT
                || erMoteMedPassertSluttdato(oppdatertAktivitet))) {
            oversiktenService.lagreOppdaterSisteMøteMelding(oppdatertAktivitet.getAktorId());
        }
        return oppdatertAktivitet;
    }

    private boolean erAvbruttMoteEllerSamtalereferat(AktivitetData aktivitet){
        return (aktivitet.getAktivitetType() == AktivitetTypeData.MOTE ||
                aktivitet.getAktivitetType() == AktivitetTypeData.SAMTALEREFERAT) &&
                aktivitet.getStatus() == AktivitetStatus.AVBRUTT;
    }

    public AktivitetData avsluttStillingFraNav(AktivitetData originalAktivitet, Ident endretAv) {
        final var originalStillingFraNav = originalAktivitet.getStillingFraNavData();
        final var nyStillingFraNav = originalStillingFraNav.withLivslopsStatus(LivslopsStatus.AVBRUTT_AV_SYSTEM);

        final var nyAktivitet = originalAktivitet
                .toBuilder()
                .endretAv(endretAv.ident())
                .endretAvType(endretAv.identType().toInnsender())
                .endretDato(new Date())
                .status(AktivitetStatus.AVBRUTT)
                .avsluttetKommentar("Avsluttet fordi svarfrist har utløpt")
                .transaksjonsType(AktivitetTransaksjonsType.STATUS_ENDRET)
                .stillingFraNavData(nyStillingFraNav)
                .build();

        return aktivitetDAO.oppdaterAktivitet(nyAktivitet);
    }

    public void oppdaterEtikett(AktivitetData originalAktivitet, EtikettEndring aktivitet) {
        final var nyEtikett = aktivitet.getStillingsokEtikettData();
        final var originalStillingsAktivitet = originalAktivitet.getStillingsSoekAktivitetData();
        final var nyStillingsAktivitet = originalStillingsAktivitet.withStillingsoekEtikett(nyEtikett);
        final var nyAktivitet = originalAktivitet
                .toBuilder()
                .endretAvType(aktivitet.getSporingsData().getEndretAvType())
                .endretAv(aktivitet.getSporingsData().getEndretAv())
                .endretDato(DateUtils.zonedDateTimeToDate(aktivitet.getSporingsData().getEndretDato()))
                .stillingsSoekAktivitetData(nyStillingsAktivitet)
                .transaksjonsType(AktivitetTransaksjonsType.ETIKETT_ENDRET)
                .build();
        aktivitetDAO.oppdaterAktivitet(nyAktivitet);
    }

    public void oppdaterAktivitetFrist(AktivitetData originalAktivitet, AktivitetsEndring aktivitetData) {
        final var oppdatertAktivitetMedNyFrist = originalAktivitet
                .toBuilder()
                .endretAvType(aktivitetData.getSporing().getEndretAvType())
                .endretAv(aktivitetData.getSporing().getEndretAv())
                .endretDato(DateUtils.zonedDateTimeToDate(aktivitetData.getSporing().getEndretDato()))
                .transaksjonsType(AktivitetTransaksjonsType.AVTALT_DATO_ENDRET)
                .tilDato(aktivitetData.getMuterbareFelter().getTilDato())
                .build();
        var lagret = lagreOppdatertAktivitet(oppdatertAktivitetMedNyFrist);
        publiserSisteMoteHvisSluttdatoErPassert(lagret);
    }

    public void oppdaterMoteTidStedOgKanal(AktivitetData originalAktivitet, Mote.Endre aktivitetData) {
        final var oppdatertAktivitet = originalAktivitet
                .toBuilder()
                .endretAvType(aktivitetData.getSporing().getEndretAvType())
                .endretAv(aktivitetData.getSporing().getEndretAv())
                .endretDato(DateUtils.zonedDateTimeToDate(aktivitetData.getSporing().getEndretDato()))
                .transaksjonsType(AktivitetTransaksjonsType.MOTE_TID_OG_STED_ENDRET)
                .fraDato(aktivitetData.getMuterbareFelter().getFraDato())
                .tilDato(aktivitetData.getMuterbareFelter().getTilDato())
                .moteData(ofNullable(originalAktivitet.getMoteData()).map(moteData ->
                        moteData.withAdresse(aktivitetData.getMoteData().getAdresse())
                                .withKanal(aktivitetData.getMoteData().getKanal())
                ).orElse(null))
                .build();
        lagreOppdatertAktivitet(oppdatertAktivitet);
        oversiktenService.lagreOppdaterSisteMøteMelding(originalAktivitet.getAktorId());
    }

    public void oppdaterMoteDetaljer(AktivitetData originalAktivitet, Mote.Endre aktivitetData) {
        final var oppdatertAktivitet = originalAktivitet
                .toBuilder()
                .tittel(aktivitetData.getMuterbareFelter().getTittel())
                .beskrivelse(aktivitetData.getMuterbareFelter().getBeskrivelse())
                .endretAvType(aktivitetData.getSporing().getEndretAvType())
                .endretAv(aktivitetData.getSporing().getEndretAv())
                .endretDato(DateUtils.zonedDateTimeToDate(aktivitetData.getSporing().getEndretDato()))
                .transaksjonsType(AktivitetTransaksjonsType.DETALJER_ENDRET)
                .moteData(ofNullable(originalAktivitet.getMoteData())
                        .map(moteData -> moteData
                                .withForberedelser(aktivitetData.getMoteData().getForberedelser())
                                .withMotedeltakere(aktivitetData.getMoteData().getMotedeltakere()))
                        .orElse(null))
                .build();
        var lagret = lagreOppdatertAktivitet(oppdatertAktivitet);
        publiserSisteMoteHvisSluttdatoErPassert(lagret);
    }

    public AktivitetData oppdaterReferat(
            AktivitetData originalAktivitet,
            ReferatEndring referatEndring
    ) {
        final var transaksjon = getReferatTransakjsonType(originalAktivitet, referatEndring);
        var lagret = lagreOppdatertAktivitet(originalAktivitet
                .withEndretDato(DateUtils.zonedDateTimeToDate(referatEndring.getSporingsData().getEndretDato()))
                .withEndretAv(referatEndring.getSporingsData().getEndretAv())
                .withEndretAvType(Innsender.NAV) // Bare NAV kan endre referat
                .withTransaksjonsType(transaksjon)
                .withMoteData(mergeReferat(originalAktivitet.getMoteData(), referatEndring.getMoteData()))
        );
        publiserSisteMoteHvisSluttdatoErPassert(lagret);
        return lagret;
    }

    private AktivitetTransaksjonsType getReferatTransakjsonType(AktivitetData originalAktivitet,
                                                                ReferatEndring aktivitetData) {
        final var transaksjon = nullOrEmpty(originalAktivitet.getMoteData().getReferat())
                ? AktivitetTransaksjonsType.REFERAT_OPPRETTET : AktivitetTransaksjonsType.REFERAT_ENDRET;

        if (!originalAktivitet.getMoteData().isReferatPublisert() && aktivitetData.getMoteData().isReferatPublisert()) {
            return AktivitetTransaksjonsType.REFERAT_PUBLISERT;
        }
        return transaksjon;
    }

    private MoteData mergeReferat(MoteData originalMoteData, MoteData moteData) {
        return originalMoteData
                .withReferat(moteData.getReferat())
                .withReferatPublisert(moteData.isReferatPublisert());
    }

    public void svarPaaKanCvDeles(AktivitetData originalAktivitet, AktivitetData aktivitet) {
        aktivitetDAO.oppdaterAktivitet(originalAktivitet
                .withEndretAv(aktivitet.getEndretAv())
                .withEndretAvType(aktivitet.getEndretAvType())
                .withEndretDato(new Date())
                .withTransaksjonsType(AktivitetTransaksjonsType.DEL_CV_SVART)
                .withStillingFraNavData(aktivitet.getStillingFraNavData()));
    }

    public AktivitetData oppdaterAktivitet(AktivitetData originalAktivitet, AktivitetsEndring aktivitet) {
        var oppdatertAktivitetBuilder = originalAktivitet
                .toBuilder()
                .beskrivelse(aktivitet.getMuterbareFelter().getBeskrivelse())
                .endretAv(aktivitet.getSporing().getEndretAv())
                .endretDato(DateUtils.zonedDateTimeToDate(aktivitet.getSporing().getEndretDato()))
                .fraDato(aktivitet.getMuterbareFelter().getFraDato())
                .endretAvType(aktivitet.getSporing().getEndretAvType())
                .lenke(aktivitet.getMuterbareFelter().getLenke())
                .tilDato(aktivitet.getMuterbareFelter().getTilDato())
                .tittel(aktivitet.getMuterbareFelter().getTittel())
                .transaksjonsType(AktivitetTransaksjonsType.DETALJER_ENDRET).build();
        var oppdatertAktivitet = AktivitetsEndringUtil.berikMedAktivitetsTypeSpesifikkData(oppdatertAktivitetBuilder, aktivitet);
        final var result = lagreOppdatertAktivitet(oppdatertAktivitet);

        if (TYPER_SOM_OPPDATERER_SISTE_AKTIVITET_MELDING.contains(aktivitet.getAktivitetType())) {
            oversiktenService.lagreOppdaterSisteMøteMelding(originalAktivitet.getAktorId());
        }

        metricService.oppdaterAktivitetMetrikk(result, false, originalAktivitet.isAutomatiskOpprettet());
        return result;
    }

    public AktivitetData settAvtalt(AktivitetData originalAktivitet, Ident endretAv, LocalDateTime endretTidspunkt) {
        if (!originalAktivitet.endringTillatt()) throw new IllegalStateException(String.format("Ikke lov å endre aktivtet med id %s", originalAktivitet.getId()));
        var lagret = lagreOppdatertAktivitet(
                originalAktivitet
                        .withEndretDato(DateUtils.localDateTimeToDate(endretTidspunkt))
                        .withAvtalt(true)
                        .withTransaksjonsType(AktivitetTransaksjonsType.AVTALT)
                        .withEndretAv(endretAv.ident())
                        .withEndretAvType(endretAv.identType().toInnsender())
                );
        publiserSisteMoteHvisSluttdatoErPassert(lagret);
        return lagret;
    }

    @Transactional
    public void settAktiviteterTilHistoriske(UUID oppfolgingsperiodeId, ZonedDateTime sluttDato) {
        Date sluttDatoDate = new Date(sluttDato.toInstant().toEpochMilli());
        aktivitetDAO.hentAktiviteterForOppfolgingsperiodeId(oppfolgingsperiodeId)
                .stream()
                .filter(it -> it.getHistoriskDato() == null)
                .map(aktivitet -> aktivitet
                        .withTransaksjonsType(AktivitetTransaksjonsType.BLE_HISTORISK)
                        .withHistoriskDato(sluttDatoDate)
                        .withEndretDato(new Date())
                        .withEndretAvType(Innsender.SYSTEM)
                        .withEndretAv("veilarbaktivitet")
                )
                .forEach(aktivitet -> {
                    avtaltMedNavService.settVarselFerdig(aktivitet.getFhoId());
                    lagreOppdatertAktivitet(aktivitet);
                });
    }

    @Transactional
    public AktivitetData settLestAvBrukerTidspunkt(Long aktivitetId) {
        aktivitetDAO.insertLestAvBrukerTidspunkt(aktivitetId);
        return hentAktivitetMedForhaandsorientering(aktivitetId);
    }

    private Function<AktivitetData, AktivitetData> mergeMedForhaandsorientering(List<Forhaandsorientering> forhaandsorienteringData) {
        return aktivitetData -> aktivitetData.withForhaandsorientering(forhaandsorienteringData
                .stream()
                .filter(fhoData -> fhoData.getId().equals(aktivitetData.getFhoId()))
                .findAny()
                .orElse(null)
        );
    }

    private Function<AktivitetData, AktivitetData> mergeMedMotedeltakere(Map<AktivitetDAO.AktivitetVersjon, List<Motedeltaker>> motedeltakerePerVersjon) {
        return aktivitetData -> {
            if (aktivitetData.getMoteData() == null) return aktivitetData;
            var aktivitetVersjon = new AktivitetDAO.AktivitetVersjon(aktivitetData.getId(), aktivitetData.getVersjon());

            return aktivitetData.withMoteData(aktivitetData.getMoteData().
                    withMotedeltakere(motedeltakerePerVersjon.getOrDefault(aktivitetVersjon, List.of())));
        };

    }


}
