package no.ioniq6.obd

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lager ELM327-utdata (ATH1) for en nyttelast, slik bilen ville sendt den. */
fun elmFrames(rx: String, payload: ByteArray, spaces: Boolean = false): String {
    fun hex(b: List<Byte>) = b.joinToString(if (spaces) " " else "") { "%02X".format(it.toInt() and 0xFF) }
    val sep = if (spaces) " " else ""
    if (payload.size <= 7) {
        val f = listOf(payload.size.toByte()) + payload.toList() + List(7 - payload.size) { 0xAA.toByte() }
        return "$rx$sep${hex(f)}\r\r>"
    }
    val lines = mutableListOf<String>()
    val first = listOf((0x10 or (payload.size shr 8)).toByte(), (payload.size and 0xFF).toByte()) + payload.take(6)
    lines += "$rx$sep${hex(first)}"
    var rest = payload.drop(6)
    var seq = 1
    while (rest.isNotEmpty()) {
        val chunk = rest.take(7)
        val f = listOf((0x20 or seq).toByte()) + chunk + List(7 - chunk.size) { 0xAA.toByte() }
        lines += "$rx$sep${hex(f)}"
        rest = rest.drop(7)
        seq = (seq + 1) and 0x0F
    }
    return lines.joinToString("\r") + "\r\r>"
}

fun main0101(): ByteArray {
    val d = ByteArray(56)
    d[4] = 160.toByte()                        // SoC BMS 80 %
    d[9] = 0x01                                // relé på
    val current = (-1250).toShort()            // -125.0 A (lading)
    d[10] = (current.toInt() shr 8).toByte(); d[11] = current.toByte()
    d[12] = (7000 shr 8).toByte(); d[13] = (7000 and 0xFF).toByte()  // 700.0 V
    d[14] = 25; d[15] = (-3).toByte()          // maks 25 °C, min -3 °C
    for (i in 16..20) d[i] = 10
    d[22] = 12
    d[23] = 205.toByte(); d[24] = 17           // 4.10 V celle 17
    d[25] = 203.toByte(); d[26] = 100          // 4.06 V celle 100
    fun put32(i: Int, v: Long) { for (k in 0..3) d[i + k] = (v shr (24 - 8 * k)).toByte() }
    put32(38, 123456)                          // 12345.6 kWh ladet totalt
    put32(42, 110000)
    d[50] = 0x04                               // tenning på
    return byteArrayOf(0x62, 0x01, 0x01) + d
}

class DecoderTest {

    @Test
    fun `setter sammen flerrammesvar uten mellomrom`() {
        val p = main0101()
        val raw = elmFrames("7EC", p)
        val out = IsoTp.assemble(raw, "7EC")
        assertNotNull(out)
        assertTrue(out.contentEquals(p))
    }

    @Test
    fun `setter sammen flerrammesvar med mellomrom`() {
        val p = main0101()
        val out = IsoTp.assemble(elmFrames("7EC", p, spaces = true), "7EC")
        assertNotNull(out)
        assertTrue(out.contentEquals(p))
    }

    @Test
    fun `ignorerer andre styreenheter og gir null ved NO DATA`() {
        assertNull(IsoTp.assemble("NO DATA\r\r>", "7EC"))
        val mixed = "7EA 03 7F 22 31\r" + elmFrames("7EC", byteArrayOf(0x62, 0x01, 0x01, 0x10), spaces = true)
        val out = IsoTp.assemble(mixed, "7EC")
        assertNotNull(out)
        assertEquals(4, out.size)
    }

    @Test
    fun `tapt ramme gir null`() {
        val lines = elmFrames("7EC", main0101()).split("\r").toMutableList()
        lines.removeAt(2)
        assertNull(IsoTp.assemble(lines.joinToString("\r"), "7EC"))
    }

    @Test
    fun `dekoder hovedsiden 0101`() {
        val b = EgmpDecoder.decodeMain(main0101())
        assertNotNull(b)
        assertEquals(80.0, b.socBms)
        assertEquals(-125.0, b.currentA)
        assertEquals(700.0, b.voltageV)
        assertEquals(-87.5, b.powerKw, 0.001)
        assertTrue(b.isCharging)
        assertEquals(25, b.maxTempC)
        assertEquals(-3, b.minTempC)
        assertEquals(4.10, b.cellVoltMax, 0.001)
        assertEquals(4.06, b.cellVoltMin, 0.001)
        assertEquals(40, b.cellDeltaMv)
        assertEquals(17, b.cellVoltMaxNo)
        assertEquals(12345.6, b.cumChargeKwh, 0.001)
        assertTrue(b.relayOn)
        assertTrue(b.ignitionOn)
    }

    @Test
    fun `dekoder SOH og vist SoC fra 0105`() {
        val d = ByteArray(45)
        d[23] = 15
        d[25] = (985 shr 8).toByte(); d[26] = (985 and 0xFF).toByte()
        d[31] = 157.toByte()
        val h = EgmpDecoder.decodeHealth(byteArrayOf(0x62, 0x01, 0x05) + d)
        assertNotNull(h)
        assertEquals(98.5, h.sohPercent, 0.001)
        assertEquals(78.5, h.socDisplay, 0.001)
        assertEquals(15, h.heaterTempC)
    }

    @Test
    fun `avviser svar for feil PID`() {
        assertNull(EgmpDecoder.decodeMain(byteArrayOf(0x62, 0x01, 0x05) + ByteArray(60)))
        assertNull(EgmpDecoder.decodeMain(byteArrayOf(0x7F, 0x22, 0x31)))
    }

    @Test
    fun `dekoder cellespenninger med maske`() {
        val d = ByteArray(36)
        d[0] = 0xFF.toByte(); d[1] = 0xFF.toByte(); d[2] = 0xF0.toByte(); d[3] = 0x00
        for (i in 0 until 32) d[4 + i] = 190.toByte() // 3.80 V
        val page = EgmpDecoder.decodeCells(byteArrayOf(0x62, 0x01, 0x0C) + d, 0x010C)
        assertNotNull(page)
        assertEquals(20, page.voltages.size)
        assertEquals(161, page.voltages.keys.first())
        assertEquals(180, page.voltages.keys.last())
        assertEquals(3.80, page.voltages.values.first(), 0.001)
    }

    @Test
    fun `dekoder kilometerstand og 12V`() {
        val d = ByteArray(12)
        d[6] = 0x00; d[7] = 0x5B; d[8] = 0xA0.toByte() // 23456 km
        assertEquals(23456, EgmpDecoder.decodeOdometerKm(byteArrayOf(0x62, 0xB0.toByte(), 0x02) + d))
        assertEquals(12.6, EgmpDecoder.decodeVoltage("12.6V\r\r>"))
    }

    @Test
    fun `bare lesekommandoer slipper gjennom`() {
        assertTrue(SafeCommands.isAllowed("220101"))
        assertTrue(SafeCommands.isAllowed("ATSH7E4"))
        assertTrue(SafeCommands.isAllowed("ATRV"))
        assertFalse(SafeCommands.isAllowed("2E0101FF"))   // WriteDataByIdentifier
        assertFalse(SafeCommands.isAllowed("1101"))       // ECU reset
        assertFalse(SafeCommands.isAllowed("3101FF00"))   // RoutineControl
        assertFalse(SafeCommands.isAllowed("2F010103"))   // IO-kontroll
        assertFalse(SafeCommands.isAllowed("ATMA"))       // lytte på hele bussen
        assertFailsWith<IllegalArgumentException> { SafeCommands.require("1003") }
    }
}

class PollerAndSessionTest {

    @Test
    fun `poller leser via falsk dongle`() {
        val sent = mutableListOf<String>()
        val poller = EgmpPoller { c ->
            sent += c
            when (c) {
                "ATZ" -> "ELM327 v2.2\r\r>"
                "220101" -> elmFrames("7EC", main0101())
                "ATRV" -> "12.5V\r\r>"
                else -> "OK\r\r>"
            }
        }
        assertEquals("ELM327 v2.2\r\r>".trim(), poller.init())
        val s = poller.poll(1, 1000)
        assertNotNull(s.main)
        assertEquals(80.0, s.main!!.socBms)
        assertTrue(sent.all { SafeCommands.isAllowed(it) })
        val s5 = poller.poll(5, 2000)
        assertEquals(12.5, s5.auxVoltage)
    }

    @Test
    fun `ladeokt registreres med energi fra BMS-teller`() {
        val sessions = mutableListOf<ChargeSession>()
        val t = ChargeSessionTracker(onFinished = { sessions += it })
        val base = EgmpDecoder.decodeMain(main0101())!!
        t.update(0, base.copy(cumChargeKwh = 1000.0), 20.0)
        t.update(30 * 60_000L, base.copy(cumChargeKwh = 1045.5), 80.0)
        assertTrue(t.active)
        val idle = base.copy(currentA = 0.0, cumChargeKwh = 1045.5)
        t.update(30 * 60_000L + 30_000, idle, 80.0)
        assertTrue(sessions.isEmpty())
        t.update(30 * 60_000L + 61_000, idle, 80.0)
        assertEquals(1, sessions.size)
        val s = sessions[0]
        assertEquals(45.5, s.kwhAdded, 0.001)
        assertEquals(20.0, s.socStart)
        assertEquals(80.0, s.socEnd)
        assertEquals(87.5, s.maxPowerKw, 0.001)
        assertEquals(30, s.minutes)
    }
}
