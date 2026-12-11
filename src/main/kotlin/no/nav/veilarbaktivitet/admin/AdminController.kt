package no.nav.veilarbaktivitet.admin

import no.nav.common.client.aktoroppslag.AktorOppslagClient
import no.nav.common.types.identer.Fnr
import no.nav.poao.dab.spring_auth.IAuthService
import no.nav.poao.dab.spring_auth.TilgangsType
import no.nav.veilarbaktivitet.admin.innsyn.BrukerdataUttrekk
import no.nav.veilarbaktivitet.admin.innsyn.InnsynRequest
import no.nav.veilarbaktivitet.admin.innsyn.InnsynService
import no.nav.veilarbaktivitet.aktivitet.AktivitetDAO
import no.nav.veilarbaktivitet.aktivitet.AktivitetService
import no.nav.veilarbaktivitet.aktivitet.domain.AktivitetStatus
import no.nav.veilarbaktivitet.oppfolging.periode.OppfolgingsperiodeService
import no.nav.veilarbaktivitet.person.Person
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/admin")
class AdminController(
    val aktivitetService: AktivitetService,
    val periodeService: OppfolgingsperiodeService,
    val aktivitetDAO: AktivitetDAO,
    val authService: IAuthService,
    @Value("\${app.env.kassering.godkjenteIdenter}")
    private val godkjenteIdenter: String,
    private val aktorOppslagClient: AktorOppslagClient,
    private val innsynService: InnsynService,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    companion object {
        const val POAO_ADMIN = "poao:poao-admin"
    }

    @PostMapping("/flytt-aktiviteter-til-siste-periode")
    fun flyttAktiviteter(@RequestBody personDto: PersonDto): Map<String, Int> {
        return kjorHvisTilgang {
            personDto.aktorIds.associateWith {
                flyttAktiviteter(it)
            }
        }
    }

    @PostMapping("/innsyn")
    fun hentInnsynsdata(@RequestBody innsynRequest: InnsynRequest): BrukerdataUttrekk {
        logger.info("Henter innsynsdata")
        sjekkTilgangTilAdmin()
        val fnr = Fnr.ofValidFnr(innsynRequest.fnr)
        try {
            authService.sjekkTilgangTilPersonKjerneregler(fnr, TilgangsType.LESE)
        } catch (e: Exception) {
            logger.warn("Veileder har ikke tilgang til bruker", e)
            authService.auditlog(false, authService.getLoggedInnUser(), fnr, "innsyn")
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Veileder har ikke tilgang til bruker")
        }
        authService.auditlog(true, authService.getLoggedInnUser(), fnr, "innsyn")

        val aktorId = aktorOppslagClient.hentAktorId(fnr) ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Fant ikke aktørId for innsendt fnr")
        return innsynService.hentBrukerdata(
            fnr = fnr,
            aktorId = aktorId,
            fraDato = innsynRequest.fraDato,
            tilDato = innsynRequest.tilDato,
        )
    }

    private fun flyttAktiviteter(aktorIdString: String): Int {
        val aktorId = Person.AktorId(aktorIdString)
        val sortertePerioder = periodeService.hentOppfolgingsPerioder(aktorId)
            .sortedBy { it.startTid }

        val sisteÅpenPeriodeIndex = sortertePerioder.indexOfLast { it.sluttTid == null }
        val sisteÅpenPeriode = sortertePerioder.getOrNull(sisteÅpenPeriodeIndex)
            ?: throw RuntimeException("Fant ikke noe åpen periode på person, kan ikke flytte aktiviteter.")
        val nestSistePeriode = sortertePerioder.getOrNull(sisteÅpenPeriodeIndex - 1)
            ?: throw RuntimeException("Fant ikke noe nest siste periode på person, kan ikke flytte aktiviteter.")
        val aktiviteterINestSistePeriode = aktivitetService.hentAktiviteterForAktorId(aktorId)
            .filter { it.oppfolgingsperiodeId == nestSistePeriode.oppfolgingsperiodeId }
            .filter { it.status != AktivitetStatus.AVBRUTT && it.status != AktivitetStatus.FULLFORT }
            .map {
                try {
                    aktivitetDAO.skiftPeriodePåAktivitet(it.id, sisteÅpenPeriode.oppfolgingsperiodeId)
                } catch (e: Exception) {
                    logger.error(
                        "Feilet ved flytting av aktivitet ${it.id} fra periode ${nestSistePeriode.oppfolgingsperiodeId} til periode ${sisteÅpenPeriode.oppfolgingsperiodeId}",
                        e
                    )
                }
            }
        logger.info("Flyttet ${aktiviteterINestSistePeriode.size} aktiviteter fra periode ${nestSistePeriode.oppfolgingsperiodeId} til periode ${sisteÅpenPeriode.oppfolgingsperiodeId}")
        return aktiviteterINestSistePeriode.size
    }

    private fun sjekkTilgangTilAdmin() {
        logger.info("Innlogget bruker er intern: ${authService.erInternBruker()}, ident ${authService.getInnloggetVeilederIdent().get()}")
        if (!authService.erInternBruker()) throw ResponseStatusException(HttpStatus.FORBIDDEN, "Må være internbruker")
        logger.info("Sjekker at applikasjon er i allowlist for admin-tilgang")
        authService.sjekkAtApplikasjonErIAllowList(listOf(POAO_ADMIN))
        logger.info("Sjekk at applikasjon er i allowlist for admin-tilgang: OK")
    }

    private fun kjorHvisTilgang(callback: () -> Map<String, Int>): Map<String, Int> {
        val veilederIdent = authService.getInnloggetVeilederIdent()
        val godkjente = godkjenteIdenter.split(",".toRegex()).dropLastWhile { it.isEmpty() }
            .toTypedArray()
        if (!godkjente.contains(veilederIdent.get())) {
            throw ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "$veilederIdent har ikke tilgang til flytte aktiviteter"
            )
        }

        return callback()
    }

}

data class PersonDto(
    val aktorIds: List<String>,
)

