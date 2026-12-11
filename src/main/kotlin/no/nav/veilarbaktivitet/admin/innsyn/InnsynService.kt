package no.nav.veilarbaktivitet.admin.innsyn

import java.time.LocalDate
import no.nav.common.types.identer.AktorId
import no.nav.common.types.identer.Fnr
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class InnsynService(
    private val innsynDAO: InnsynDAO,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun hentBrukerdata(
        fnr: Fnr,
        aktorId: AktorId,
        fraDato: LocalDate?,
        tilDato: LocalDate?,
    ): BrukerdataUttrekk {
        return BrukerdataUttrekk(
            ident = fnr.get(),
            tabeller = innsynDAO.hentTabeller(fnr.get(), aktorId.get(), fraDato, tilDato),
        )
    }
}
