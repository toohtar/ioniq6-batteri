package no.ioniq6.obd

/**
 * Appen skal bare LESE fra bilen. Alle kommandoer som sendes til donglen må gjennom
 * denne sjekken. Bare oppsett av selve donglen (AT-kommandoer) og UDS-tjeneste 0x22
 * (ReadDataByIdentifier) er lov. Skriving, koding, nullstilling og testmodus avvises.
 */
object SafeCommands {

    private val ALLOWED_AT = setOf(
        "ATZ", "ATWS", "ATE0", "ATL0", "ATS0", "ATS1", "ATH0", "ATH1", "ATSP6", "ATAT0", "ATAT1", "ATAT2",
        "ATCAF1", "ATRV", "ATI", "AT@1", "ATDP", "ATDPN", "ATST64", "ATSTFF", "ATCFC1",
    )
    private val AT_HEADER = Regex("^AT(SH|CRA)[0-9A-F]{3}$")
    private val READ_DID = Regex("^22[0-9A-F]{4}$")

    fun isAllowed(command: String): Boolean {
        val c = command.uppercase().replace(" ", "")
        return c in ALLOWED_AT || AT_HEADER.matches(c) || READ_DID.matches(c)
    }

    fun require(command: String) {
        if (!isAllowed(command)) throw IllegalArgumentException("Blokkert kommando (appen leser bare): $command")
    }
}
