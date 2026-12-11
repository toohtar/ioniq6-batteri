package no.ioniq6.obd

data class ChargeSession(
    val startMillis: Long,
    val endMillis: Long,
    val socStart: Double,
    val socEnd: Double,
    val kwhAdded: Double,
    val maxPowerKw: Double,
    val minBatteryTempC: Int,
) {
    val minutes: Long get() = (endMillis - startMillis) / 60_000
}

/**
 * Finner ladeøkter ut fra BMS-data. En økt starter når batteriet tar imot mer enn
 * [startKw] og slutter når det ikke har ladet på [endAfterMillis] millisekunder.
 * Energi beregnes fra BMS sin akkumulerte ladeteller, ikke fra summering av effekt.
 */
class ChargeSessionTracker(
    private val startKw: Double = 0.5,
    private val endAfterMillis: Long = 60_000,
    private val onFinished: (ChargeSession) -> Unit,
) {
    private var start: Long = 0
    private var socStart = 0.0
    private var kwhCounterStart = 0.0
    private var maxKw = 0.0
    private var minTemp = Int.MAX_VALUE
    private var lastChargingAt: Long = 0
    private var last: BmsMain? = null
    private var lastSoc = 0.0
    var active: Boolean = false
        private set

    fun update(now: Long, bms: BmsMain, displaySoc: Double?) {
        val soc = displaySoc ?: bms.socBms
        val chargingKw = -bms.powerKw
        if (chargingKw > startKw) {
            if (!active) {
                active = true
                start = now
                socStart = soc
                kwhCounterStart = bms.cumChargeKwh
                maxKw = 0.0
                minTemp = Int.MAX_VALUE
            }
            lastChargingAt = now
            maxKw = maxOf(maxKw, chargingKw)
            minTemp = minOf(minTemp, bms.minTempC)
        }
        last = bms
        lastSoc = soc
        if (active && now - lastChargingAt > endAfterMillis) finish(lastChargingAt)
    }

    /** Kalles når forbindelsen brytes, så en pågående økt blir lagret. */
    fun flush() {
        if (active) finish(lastChargingAt)
    }

    private fun finish(end: Long) {
        val b = last ?: return
        active = false
        onFinished(
            ChargeSession(
                startMillis = start,
                endMillis = end,
                socStart = socStart,
                socEnd = lastSoc,
                kwhAdded = (b.cumChargeKwh - kwhCounterStart).coerceAtLeast(0.0),
                maxPowerKw = maxKw,
                minBatteryTempC = if (minTemp == Int.MAX_VALUE) b.minTempC else minTemp,
            )
        )
    }
}
