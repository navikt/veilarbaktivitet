package no.nav.veilarbaktivitet.aktivitet

import no.nav.poao.dab.spring_auth.IAuthService
import no.nav.poao.dab.spring_auth.TilgangsType
import no.nav.veilarbaktivitet.config.ownerProviders.OwnerProviderDAO
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException

@Service
class AktivitetTilgangService(
    private val authService: IAuthService,
    private val ownerProviderDAO: OwnerProviderDAO
) {
    fun sjekkTilgangTilAktivitet(aktivitetId: Long, tilgangsType: TilgangsType) {
        val eier = ownerProviderDAO.getAktivitetOwner(aktivitetId)
            ?.takeIf { it.get() != null }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)

        authService.sjekkTilgangTilPerson(eier.eksternBrukerId(), tilgangsType)
    }
}