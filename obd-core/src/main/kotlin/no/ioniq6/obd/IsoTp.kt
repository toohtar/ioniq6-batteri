package no.ioniq6.obd

/**
 * Setter sammen et ISO-TP-svar fra ELM327-utdata.
 *
 * Forventer at donglen er satt opp med ATH1 (CAN-header vises). Fungerer både med
 * mellomrom (ATS1) og uten (ATS0), f.eks.
 *
 *   7EC 10 3E 62 01 01 FF F7 E7
 *   7EC 21 FF 9A 00 00 00 00 00
 *
 * Returnerer hele nyttelasten (som starter med service-byten, f.eks. 0x62), eller null
 * hvis svaret mangler, er ufullstendig eller er en feilmelding fra donglen.
 */
object IsoTp {

    private val ELM_ERRORS = listOf(
        "NO DATA", "CAN ERROR", "STOPPED", "UNABLE TO CONNECT", "BUS INIT", "BUS ERROR",
        "?", "ERROR", "BUFFER FULL", "FB ERROR", "DATA ERROR"
    )

    fun assemble(raw: String, rxHeader: String): ByteArray? {
        val header = rxHeader.uppercase()
        val frames = raw.uppercase()
            .replace(">", "")
            .split('\r', '\n')
            .map { it.replace(" ", "").trim() }
            .filter { it.isNotEmpty() }
            .filter { line -> ELM_ERRORS.none { line == it.replace(" ", "") } }
            .filter { it.startsWith(header) }
            .mapNotNull { hexToBytes(it.substring(header.length)) }

        if (frames.isEmpty()) return null

        val first = frames[0]
        if (first.isEmpty()) return null
        return when ((first[0].toInt() and 0xF0) shr 4) {
            0x0 -> { // Single frame
                val len = first[0].toInt() and 0x0F
                if (first.size < 1 + len) null else first.copyOfRange(1, 1 + len)
            }
            0x1 -> { // First frame + consecutive frames
                if (first.size < 2) return null
                val len = ((first[0].toInt() and 0x0F) shl 8) or (first[1].toInt() and 0xFF)
                val out = ArrayList<Byte>(len)
                first.drop(2).forEach { out.add(it) }
                var expectedSeq = 1
                for (cf in frames.drop(1)) {
                    if (cf.isEmpty()) continue
                    val pci = cf[0].toInt() and 0xFF
                    if ((pci and 0xF0) != 0x20) continue
                    val seq = pci and 0x0F
                    if (seq != expectedSeq) return null // tapt ramme
                    expectedSeq = (expectedSeq + 1) and 0x0F
                    cf.drop(1).forEach { out.add(it) }
                    if (out.size >= len) break
                }
                if (out.size < len) null else out.subList(0, len).toByteArray()
            }
            else -> null
        }
    }

    internal fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        if (!hex.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
