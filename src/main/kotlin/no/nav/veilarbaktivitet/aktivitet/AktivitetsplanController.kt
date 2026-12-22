package no.nav.veilarbaktivitet.aktivitet

import lombok.extern.slf4j.Slf4j
import no.nav.common.types.identer.EnhetId
import no.nav.poao.dab.spring_a2_annotations.auth.AuthorizeFnr
import no.nav.poao.dab.spring_a2_annotations.auth.OnlyInternBruker
import no.nav.poao.dab.spring_auth.IAuthService
import no.nav.poao.dab.spring_auth.TilgangsType
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetData
import no.nav.veilarbaktivitet.aktivitet.dto.AktivitetDTO
import no.nav.veilarbaktivitet.aktivitet.dto.AktivitetsplanDTO
import no.nav.veilarbaktivitet.aktivitet.dto.EtikettTypeDTO
import no.nav.veilarbaktivitet.aktivitet.dto.KanalDTO
import no.nav.veilarbaktivitet.aktivitet.mappers.AktivitetDTOMapper
import no.nav.veilarbaktivitet.aktivitet.mappers.AktivitetDataMapperService
import no.nav.veilarbaktivitet.config.AktivitetResource
import no.nav.veilarbaktivitet.config.OppfolgingsperiodeResource
import no.nav.veilarbaktivitet.config.ownerProviders.OwnerProviderDAO
import no.nav.veilarbaktivitet.kvp.KvpService
import no.nav.veilarbaktivitet.person.UserInContext
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.*
import kotlin.jvm.optionals.getOrNull
import no.nav.veilarbaktivitet.util.InputSanitizer

@Slf4j
@RestController
@RequestMapping("/api/aktivitet")
class AktivitetsplanController(
    private val authService: IAuthService,
    private val appService: AktivitetAppService,
    private val aktivitetDataMapperService: AktivitetDataMapperService,
    private val userInContext: UserInContext,
    private val kvpService: KvpService,
    private val ownerProviderDAO: OwnerProviderDAO,
) {
    @Deprecated("Bruk graphql endepunkt")
    @GetMapping
    @AuthorizeFnr(auditlogMessage = "hent aktivitesplan")
    fun hentAktivitetsplan(): AktivitetsplanDTO {
        val userFnr = userInContext.getAktorId()
        val erEksternBruker = authService.erEksternBruker()
        val aktiviter = appService
            .hentAktiviteterForIdent(userFnr)
            .stream()
            .filter { aktivitet -> filtrerKontorsperret(aktivitet) }
            .map { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, erEksternBruker) }
            .toList()
        return AktivitetsplanDTO().setAktiviteter(aktiviter)
    }

    @GetMapping("/{id}") //kan ikke bruke anotasjonen pga kasserings endepunktet
    @AuthorizeFnr(auditlogMessage = "hent aktivitet", resourceIdParamName = "id", resourceType = AktivitetResource::class, tilgangsType = TilgangsType.LESE)
    fun hentAktivitet(@PathVariable("id") aktivitetId: Long): AktivitetDTO {
        val erEksternBruker = authService.erEksternBruker()
        return Optional.of(appService.hentAktivitet(aktivitetId))
            .filter {
                authService.sjekkTilgangTilPerson(it.aktorId.eksternBrukerId(), TilgangsType.LESE)
                true
            }
            .map { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, erEksternBruker) }
            .orElseThrow {
                ResponseStatusException(HttpStatus.NOT_FOUND)
            }
    }

    @GetMapping("/{id}/versjoner")
    @AuthorizeFnr(auditlogMessage = "hent aktivitet historikk", resourceIdParamName = "id", resourceType = AktivitetResource::class)
    fun hentAktivitetVersjoner(@PathVariable("id") aktivitetId: Long): List<AktivitetDTO> {
        sjekkSkrivetilgangTilAktivitet(aktivitetId)
        return appService.hentAktivitetVersjoner(aktivitetId)
            .stream()
            .map { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, authService.erEksternBruker()) }
            .toList()
    }

    @PostMapping("/{oppfolgingsperiodeId}/ny")
    @AuthorizeFnr(auditlogMessage = "opprett aktivitet", allowlist = ["dab:veilarbdirigent"], resourceIdParamName = "oppfolgingsperiodeId", resourceType = OppfolgingsperiodeResource::class)
    fun opprettNyAktivitetPaOppfolgingsPeriode(
        @RequestBody aktivitetDto: AktivitetDTO,
        @RequestParam(required = false, defaultValue = "false") automatisk: Boolean
    ): AktivitetDTO {
        if (authService.erInternBruker()) {
            sjekkKvpTilgangTilPerson()
        }
        val aktivitet = sanitiserInput(aktivitetDto)
        return aktivitetDataMapperService.mapTilOpprettAktivitetData(aktivitet, automatisk)
            .let { aktivitetData -> appService.opprettNyAktivitet(aktivitetData) }
            .let { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, authService.erEksternBruker()) }
    }

    @PutMapping("/{id}")
    @AuthorizeFnr(auditlogMessage = "oppdater aktivitet", resourceIdParamName = "id", resourceType = AktivitetResource::class)
    fun oppdaterAktivitet(@PathVariable("id") aktivitetId: Long, @RequestBody aktivitetDto: AktivitetDTO): AktivitetDTO {
        sjekkAtIdIUrlErLikIdIBody(aktivitetId, aktivitetDto)
        sjekkSkrivetilgangTilAktivitet(aktivitetId)
        val erEksternBruker = authService.erEksternBruker()
        val aktivitet = sanitiserInput(aktivitetDto)
        return Optional.of(aktivitet)
            .map { aktivitetDTO -> aktivitetDataMapperService.mapTilOppdaterAktivitetData(aktivitetDTO) }
            .map { aktivitet -> appService.oppdaterAktivitet(aktivitet) }
            .map { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, erEksternBruker) }
            .orElseThrow { RuntimeException() }
    }

    @PutMapping("/{id}/etikett")
    @AuthorizeFnr(auditlogMessage = "oppdater aktivitet etikett", resourceIdParamName = "id", resourceType = AktivitetResource::class)
    fun oppdaterEtikett(@PathVariable("id") aktivitetId: Long, @RequestBody aktivitetDto: AktivitetDTO): AktivitetDTO {
        sjekkAtIdIUrlErLikIdIBody(aktivitetId, aktivitetDto)
        sjekkSkrivetilgangTilAktivitet(aktivitetId)
        val erEksternBruker = authService.erEksternBruker()
        val aktivitet = sanitiserInput(aktivitetDto)
        return Optional.of(aktivitet)
            .map { aktivitetDTO -> aktivitetDataMapperService.mapTilOppdaterEtikett(aktivitetDTO) }
            .map { aktivitet -> appService.oppdaterEtikett(aktivitet) }
            .map { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, erEksternBruker) }
            .orElseThrow { RuntimeException() }
    }

    @PutMapping("/{id}/status")
    @AuthorizeFnr(auditlogMessage = "oppdater aktivitet status", resourceIdParamName = "id", resourceType = AktivitetResource::class)
    fun oppdaterStatus(@PathVariable("id") aktivitetId: Long, @RequestBody aktivitetDto: AktivitetDTO): AktivitetDTO {
        sjekkAtIdIUrlErLikIdIBody(aktivitetId, aktivitetDto)
        sjekkSkrivetilgangTilAktivitet(aktivitetId)
        val erEksternBruker = authService.erEksternBruker()
        val aktivitet = sanitiserInput(aktivitetDto)
        return Optional.of(aktivitet)
            .map { aktivitetDTO -> aktivitetDataMapperService.mapTilOppdaterStatus(aktivitetDTO) }
            .map { aktivitet -> appService.oppdaterStatus(aktivitet) }
            .map { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, erEksternBruker) }
            .orElseThrow { RuntimeException() }
    }

    @PutMapping("/{aktivitetId}/referat")
    @AuthorizeFnr(auditlogMessage = "oppdater referat", resourceIdParamName = "aktivitetId", resourceType = AktivitetResource::class)
    @OnlyInternBruker
    fun oppdaterReferat(@PathVariable("aktivitetId") aktivitetId: Long, @RequestBody aktivitetDTO: AktivitetDTO): AktivitetDTO {
        sjekkAtIdIUrlErLikIdIBody(aktivitetId, aktivitetDTO)
        sjekkSkrivetilgangTilAktivitet(aktivitetId)
        val aktivitet = sanitiserInput(aktivitetDTO)
        return Optional.of(aktivitet)
            .map { aktivitetDTO -> aktivitetDataMapperService.mapTilOppdaterReferat(aktivitetDTO) }
            .map { aktivitet -> appService.oppdaterReferat(aktivitet) }
            .map { a -> AktivitetDTOMapper.mapTilAktivitetDTO(a, false) }
            .orElseThrow { RuntimeException() }
    }

    @AuthorizeFnr(auditlogMessage = "publiser referat", resourceIdParamName = "aktivitetId", resourceType = AktivitetResource::class)
    @OnlyInternBruker
    @PutMapping("/{aktivitetId}/referat/publiser")
    fun publiserReferat(@PathVariable("aktivitetId") aktivitetId: Long, @RequestBody aktivitetDTO: AktivitetDTO): AktivitetDTO {
        return oppdaterReferat(aktivitetId, aktivitetDTO)
    }

    @GetMapping("/etiketter")
    fun hentEtiketter(): List<EtikettTypeDTO> {
        return Arrays.asList(*EtikettTypeDTO.values())
    }

    @GetMapping("/kanaler")
    fun hentKanaler(): List<KanalDTO> {
        return Arrays.asList(*KanalDTO.values())
    }

    private fun filtrerKontorsperret(aktivitet: AktivitetData): Boolean {
        return aktivitet.kontorsperreEnhetId == null || authService.harTilgangTilEnhet(EnhetId.of(aktivitet.kontorsperreEnhetId))
    }

    private fun sjekkAtIdIUrlErLikIdIBody(aktivitetIdIUrl: Long, aktivitet: AktivitetDTO) {
        if (aktivitet.id?.toLongOrNull() != aktivitetIdIUrl) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Aktivitet-id i URL er ikke lik aktivitet-id i body")
        }
    }

    private fun sjekkSkrivetilgangTilAktivitet(aktivitetId: Long) {
        val eier = ownerProviderDAO.getAktivitetOwner(aktivitetId)
            ?.takeIf { it.get() != null }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        authService.sjekkTilgangTilPerson(eier.eksternBrukerId(), TilgangsType.SKRIVE)
    }

    private fun sjekkKvpTilgangTilPerson() {
        val aktorId = userInContext.getAktorId()
        val kontorsperreEnhet = kvpService.getKontorSperreEnhet(aktorId)?.getOrNull()

        kontorsperreEnhet?.let {
            if (!authService.harTilgangTilEnhet(it)) {
                throw ResponseStatusException(HttpStatus.FORBIDDEN, "Veileder har ikke tilgang til bruker med KVP")
            }
        }
    }

    fun sanitiserInput(aktivitet: AktivitetDTO): AktivitetDTO {
        val sanitisertAktivitet = AktivitetDTO.builder()
            .id(aktivitet.id)
            .funksjonellId(aktivitet.funksjonellId)
            .versjon(aktivitet.versjon)

            .tittel(InputSanitizer.sanitize(aktivitet.tittel))
            .beskrivelse(InputSanitizer.sanitize(aktivitet.beskrivelse))
            .lenke(aktivitet.lenke)
            .type(aktivitet.type)
            .status(aktivitet.status)
            .fraDato(aktivitet.fraDato)
            .tilDato(aktivitet.tilDato)
            .opprettetDato(aktivitet.opprettetDato)
            .endretDato(aktivitet.endretDato)
            .endretAv(aktivitet.endretAv)
            .historisk(aktivitet.isHistorisk)
            .avsluttetKommentar(aktivitet.avsluttetKommentar)
            .avtalt(aktivitet.isAvtalt)
            .forhaandsorientering(aktivitet.forhaandsorientering)
            .endretAvType(aktivitet.endretAvType)
            .transaksjonsType(aktivitet.transaksjonsType)
            .malid(aktivitet.malid)
            .oppfolgingsperiodeId(aktivitet.oppfolgingsperiodeId)
            .portefoljeKafkaOffsetAiven(aktivitet.portefoljeKafkaOffsetAiven)

            .etikett(aktivitet.etikett)
            .kontaktperson(InputSanitizer.sanitize(aktivitet.kontaktperson))
            .arbeidsgiver(InputSanitizer.sanitize(aktivitet.arbeidsgiver))
            .arbeidssted(InputSanitizer.sanitize(aktivitet.arbeidssted))
            .stillingsTittel(InputSanitizer.sanitize(aktivitet.stillingsTittel))

            .hensikt(InputSanitizer.sanitize(aktivitet.hensikt))
            .oppfolging(InputSanitizer.sanitize(aktivitet.oppfolging))

            .antallStillingerSokes(aktivitet.antallStillingerSokes)
            .antallStillingerIUken(aktivitet.antallStillingerIUken)
            .avtaleOppfolging(InputSanitizer.sanitize(aktivitet.avtaleOppfolging))

            .jobbStatus(aktivitet.jobbStatus)
            .ansettelsesforhold(InputSanitizer.sanitize(aktivitet.ansettelsesforhold))
            .arbeidstid(InputSanitizer.sanitize(aktivitet.arbeidstid))

            .behandlingType(aktivitet.behandlingType)
            .behandlingSted(InputSanitizer.sanitize(aktivitet.behandlingSted))
            .effekt(InputSanitizer.sanitize(aktivitet.effekt))
            .behandlingOppfolging(InputSanitizer.sanitize(aktivitet.behandlingOppfolging))

            .adresse(InputSanitizer.sanitize(aktivitet.adresse))
            .forberedelser(InputSanitizer.sanitize(aktivitet.forberedelser))
            .kanal(aktivitet.kanal)
            .referat(InputSanitizer.sanitize(aktivitet.referat))
            .erReferatPublisert(aktivitet.isErReferatPublisert)
            .motedeltakere(aktivitet.motedeltakere)

            .stillingFraNavData(aktivitet.stillingFraNavData)
            .eksternAktivitet(aktivitet.eksternAktivitet)
            .build()
        return sanitisertAktivitet
    }
}
