package no.ioniq6.obd

/** Sender én kommando til donglen og returnerer råsvaret frem til ">". */
fun interface ElmTransport {
    fun send(command: String): String
}

data class Snapshot(
    val main: BmsMain? = null,
    val health: BmsHealth? = null,
    val cells: Map<Int, Double> = emptyMap(),
    val auxVoltage: Double? = null,
    val odometerKm: Int? = null,
    val timestampMillis: Long = 0,
)

/**
 * Leser E-GMP-batteriet i en fast rytme. Kall [init] én gang etter tilkobling, og
 * deretter [poll] med et økende syklustall. Hovedsiden leses hver syklus, resten sjeldnere.
 */
class EgmpPoller(private val transport: ElmTransport) {

    private var currentHeader: String? = null
    private var state = Snapshot()

    private fun cmd(c: String): String {
        SafeCommands.require(c)
        return transport.send(c)
    }

    fun init(): String {
        val id = cmd("ATZ")
        listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATSP6", "ATAT1").forEach { cmd(it) }
        currentHeader = null
        return id.trim()
    }

    private fun read(tx: String, rx: String, pid: Int): ByteArray? {
        if (currentHeader != tx) {
            cmd("ATSH$tx")
            cmd("ATCRA$rx")
            currentHeader = tx
        }
        val raw = cmd("22%04X".format(pid))
        return IsoTp.assemble(raw, rx)
    }

    fun poll(cycle: Int, now: Long): Snapshot {
        val main = EgmpDecoder.decodeMain(read(EgmpDecoder.BMS_TX, EgmpDecoder.BMS_RX, 0x0101))
        var s = state.copy(main = main ?: state.main, timestampMillis = now)

        if (cycle % 5 == 0) {
            EgmpDecoder.decodeHealth(read(EgmpDecoder.BMS_TX, EgmpDecoder.BMS_RX, 0x0105))
                ?.let { s = s.copy(health = it) }
            EgmpDecoder.decodeVoltage(cmd("ATRV"))?.let { s = s.copy(auxVoltage = it) }
        }
        if (cycle % 30 == 0) {
            val cells = LinkedHashMap<Int, Double>()
            for (pid in EgmpDecoder.CELL_PAGES.keys) {
                EgmpDecoder.decodeCells(read(EgmpDecoder.BMS_TX, EgmpDecoder.BMS_RX, pid), pid)
                    ?.let { cells.putAll(it.voltages) }
            }
            if (cells.isNotEmpty()) s = s.copy(cells = cells)
        }
        if (cycle % 60 == 0) {
            EgmpDecoder.decodeOdometerKm(read(EgmpDecoder.CLUSTER_TX, EgmpDecoder.CLUSTER_RX, 0xB002))
                ?.let { s = s.copy(odometerKm = it) }
        }
        state = s
        return s
    }
}
