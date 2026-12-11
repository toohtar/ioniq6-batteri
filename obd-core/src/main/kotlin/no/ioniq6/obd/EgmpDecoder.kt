package no.ioniq6.obd

/**
 * Dekoding av batteridata for Hyundai/Kia E-GMP (Ioniq 5, Ioniq 6, EV6).
 *
 * Byteposisjonene er hentet fra OVMS sin åpne Ioniq 5-modul
 * (vehicle_hyundai_ioniq5/src/hif_can_poll.cpp). Ioniq 6 bruker samme BMS,
 * men verdiene må kontrolleres mot Car Scanner i din egen bil.
 *
 * Alle indekser er relative til dataene ETTER svarhodet "62 xx xx".
 */

data class BmsMain(
    val socBms: Double,            // % (BMS-intern, ikke det som vises i bilen)
    val currentA: Double,          // A, negativ = lading
    val voltageV: Double,          // V
    val maxTempC: Int,
    val minTempC: Int,
    val moduleTempsC: List<Int>,
    val inletTempC: Int,
    val cellVoltMax: Double,       // V
    val cellVoltMaxNo: Int,
    val cellVoltMin: Double,       // V
    val cellVoltMinNo: Int,
    val cumChargeAh: Double,
    val cumDischargeAh: Double,
    val cumChargeKwh: Double,
    val cumDischargeKwh: Double,
    val operatingTimeS: Long,
    val relayOn: Boolean,
    val ignitionOn: Boolean,
) {
    /** Effekt i kW. Positiv = forbruk, negativ = lading. */
    val powerKw: Double get() = currentA * voltageV / 1000.0
    val isCharging: Boolean get() = currentA < 0
    val cellDeltaMv: Int get() = Math.round((cellVoltMax - cellVoltMin) * 1000).toInt()
}

data class BmsHealth(
    val sohPercent: Double,
    val socDisplay: Double,        // % som vises i bilen
    val heaterTempC: Int,
)

data class CellPage(val firstCell: Int, val voltages: Map<Int, Double>)

object EgmpDecoder {

    const val BMS_TX = "7E4"
    const val BMS_RX = "7EC"
    const val CLUSTER_TX = "7C6"
    const val CLUSTER_RX = "7CE"

    /** PID-er for cellespenninger og første celle-nummer på hver side. */
    val CELL_PAGES = linkedMapOf(
        0x0102 to 0, 0x0103 to 32, 0x0104 to 64,
        0x010A to 96, 0x010B to 128, 0x010C to 160,
    )

    /** Fjerner "62 hi lo" og sjekker at svaret gjelder riktig PID. */
    fun body(payload: ByteArray?, pid: Int): ByteArray? {
        if (payload == null || payload.size < 3) return null
        if (payload.u8(0) != 0x62) return null
        if (payload.u8(1) != (pid shr 8) || payload.u8(2) != (pid and 0xFF)) return null
        return payload.copyOfRange(3, payload.size)
    }

    fun decodeMain(payload: ByteArray?): BmsMain? {
        val d = body(payload, 0x0101) ?: return null
        if (d.size < 51) return null
        return BmsMain(
            socBms = d.u8(4) / 2.0,
            currentA = d.s16(10) / 10.0,
            voltageV = d.u16(12) / 10.0,
            maxTempC = d.s8(14),
            minTempC = d.s8(15),
            moduleTempsC = (16..20).map { d.s8(it) },
            inletTempC = d.s8(22),
            cellVoltMax = d.u8(23) / 50.0,
            cellVoltMaxNo = d.u8(24),
            cellVoltMin = d.u8(25) / 50.0,
            cellVoltMinNo = d.u8(26),
            cumChargeAh = d.u32(30) / 10.0,
            cumDischargeAh = d.u32(34) / 10.0,
            cumChargeKwh = d.u32(38) / 10.0,
            cumDischargeKwh = d.u32(42) / 10.0,
            operatingTimeS = d.u32(46),
            relayOn = (d.u8(9) and 0x01) != 0,
            ignitionOn = (d.u8(50) and 0x04) != 0,
        )
    }

    fun decodeHealth(payload: ByteArray?): BmsHealth? {
        val d = body(payload, 0x0105) ?: return null
        if (d.size < 32) return null
        return BmsHealth(
            sohPercent = d.u16(25) / 10.0,
            socDisplay = d.u8(31) / 2.0,
            heaterTempC = d.s8(23),
        )
    }

    fun decodeCells(payload: ByteArray?, pid: Int): CellPage? {
        val base = CELL_PAGES[pid] ?: return null
        val d = body(payload, pid) ?: return null
        if (d.size < 4) return null
        val present = d.u32(0)
        val cells = LinkedHashMap<Int, Double>()
        for (idx in 0 until 32) {
            val isPresent = (present and (0x80000000L ushr idx)) != 0L
            if (isPresent && 4 + idx < d.size) {
                cells[base + idx + 1] = d.u8(4 + idx) * 0.02 // celle-nummer fra 1
            }
        }
        return CellPage(base + 1, cells)
    }

    /** Kilometerstand fra instrumentpanelet (7C6, PID B002). */
    fun decodeOdometerKm(payload: ByteArray?): Int? {
        val d = body(payload, 0xB002) ?: return null
        if (d.size < 9) return null
        val km = d.u24(6)
        return if (km > 0) km.toInt() else null
    }

    /** Svar på ATRV, f.eks. "12.4V". */
    fun decodeVoltage(raw: String): Double? =
        Regex("""(\d{1,2}\.\d)\s*V""").find(raw.uppercase())?.groupValues?.get(1)?.toDoubleOrNull()
}

internal fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
internal fun ByteArray.s8(i: Int): Int = this[i].toInt()
internal fun ByteArray.u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
internal fun ByteArray.s16(i: Int): Int = u16(i).toShort().toInt()
internal fun ByteArray.u24(i: Int): Long = (u8(i).toLong() shl 16) or (u8(i + 1).toLong() shl 8) or u8(i + 2).toLong()
internal fun ByteArray.u32(i: Int): Long =
    (u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong()
