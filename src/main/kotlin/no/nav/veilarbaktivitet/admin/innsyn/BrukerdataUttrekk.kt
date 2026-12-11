package no.nav.veilarbaktivitet.admin.innsyn

import tools.jackson.databind.node.ArrayNode

data class BrukerdataUttrekk(
    val ident: String,
    val tabeller: List<TabellUttrekk>,
)

data class TabellUttrekk(
    val navn: String,
    val kolonner: List<String>,
    val rader: List<ArrayNode>,
)
