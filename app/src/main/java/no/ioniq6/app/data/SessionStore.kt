package no.ioniq6.app.data

import android.content.Context
import no.ioniq6.obd.ChargeSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Lagrer ladeøkter som JSON i appens egen mappe på telefonen. Ingenting sendes ut. */
class SessionStore(context: Context) {
    private val file = File(context.filesDir, "ladeokter.json")

    @Synchronized
    fun load(): List<ChargeSession> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ChargeSession(
                    startMillis = o.getLong("start"),
                    endMillis = o.getLong("end"),
                    socStart = o.getDouble("socStart"),
                    socEnd = o.getDouble("socEnd"),
                    kwhAdded = o.getDouble("kwh"),
                    maxPowerKw = o.getDouble("maxKw"),
                    minBatteryTempC = o.getInt("minTemp"),
                )
            }.sortedByDescending { it.startMillis }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun add(s: ChargeSession) {
        val all = load() + s
        val arr = JSONArray()
        all.sortedBy { it.startMillis }.forEach {
            arr.put(
                JSONObject()
                    .put("start", it.startMillis)
                    .put("end", it.endMillis)
                    .put("socStart", it.socStart)
                    .put("socEnd", it.socEnd)
                    .put("kwh", it.kwhAdded)
                    .put("maxKw", it.maxPowerKw)
                    .put("minTemp", it.minBatteryTempC)
            )
        }
        file.writeText(arr.toString())
    }
}
