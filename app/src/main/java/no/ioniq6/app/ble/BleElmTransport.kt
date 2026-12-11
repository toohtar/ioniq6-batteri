package no.ioniq6.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import no.ioniq6.obd.ElmTransport
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ELM327 over Bluetooth LE. Finner selv riktig tjeneste: først kjente UUID-er
 * (vLinker, OBDLink CX, Vgate), ellers første ukjente tjeneste med både
 * skrive- og varsel-karakteristikk.
 *
 * [send] blokkerer til donglen svarer med ">" og skal kalles fra en bakgrunnstråd.
 */
@SuppressLint("MissingPermission")
class BleElmTransport(
    private val context: Context,
    private val device: BluetoothDevice,
    private val onDisconnected: () -> Unit,
) : ElmTransport {

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null

    private val response = StringBuilder()
    private val lock = Object()
    @Volatile private var responseLatch: CountDownLatch? = null
    @Volatile private var writeLatch: CountDownLatch? = null
    private val readyLatch = CountDownLatch(1)
    @Volatile private var readyError: String? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.requestMtu(185)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                readyError = readyError ?: "Frakoblet (status $status)"
                readyLatch.countDown()
                responseLatch?.countDown()
                onDisconnected()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (!pickCharacteristics(g)) {
                readyError = "Fant ingen ELM327-tjeneste på donglen"
                readyLatch.countDown()
                return
            }
            val n = notifyChar!!
            g.setCharacteristicNotification(n, true)
            val cccd = n.getDescriptor(CCCD)
            if (cccd == null) {
                readyLatch.countDown()
                return
            }
            val value = if (n.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, value)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            readyLatch.countDown()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeLatch?.countDown()
        }

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onData(value)
        }

        // Android 12 og eldre
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                onData(c.value ?: return)
            }
        }
    }

    private fun onData(bytes: ByteArray) {
        synchronized(lock) {
            response.append(String(bytes, Charsets.US_ASCII))
            if (response.contains('>')) responseLatch?.countDown()
        }
    }

    private fun pickCharacteristics(g: BluetoothGatt): Boolean {
        val services = g.services.filter { it.uuid !in STANDARD_SERVICES }
        val ordered = services.sortedBy { s ->
            val i = KNOWN_SERVICES.indexOf(s.uuid)
            if (i == -1) Int.MAX_VALUE else i
        }
        for (s in ordered) {
            val w = s.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            }
            val n = s.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                    BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            }
            if (w != null && n != null) {
                writeChar = w
                notifyChar = n
                return true
            }
        }
        return false
    }

    /** Kobler til og venter til donglen er klar. Kaster feil med norsk melding. */
    fun connect(timeoutSeconds: Long = 15) {
        gatt = if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
        if (!readyLatch.await(timeoutSeconds, TimeUnit.SECONDS)) {
            close()
            throw IllegalStateException("Donglen svarte ikke. Er bilen på og donglen i OBD-porten?")
        }
        readyError?.let { close(); throw IllegalStateException(it) }
    }

    override fun send(command: String): String {
        val g = gatt ?: throw IllegalStateException("Ikke tilkoblet")
        val w = writeChar ?: throw IllegalStateException("Ikke tilkoblet")
        val latch = CountDownLatch(1)
        synchronized(lock) {
            response.setLength(0)
            responseLatch = latch
        }
        val data = (command + "\r").toByteArray(Charsets.US_ASCII)
        val noResponse = w.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        // Del opp i biter på 20 byte for dongler som ikke støtter større MTU.
        data.toList().chunked(20).forEach { chunk ->
            val bytes = chunk.toByteArray()
            val wl = CountDownLatch(1)
            writeLatch = wl
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(w, bytes, type)
            } else {
                @Suppress("DEPRECATION")
                w.writeType = type
                @Suppress("DEPRECATION")
                w.value = bytes
                @Suppress("DEPRECATION")
                g.writeCharacteristic(w)
            }
            wl.await(1, TimeUnit.SECONDS)
        }
        val timeout = if (command.equals("ATZ", ignoreCase = true)) 5L else 3L
        latch.await(timeout, TimeUnit.SECONDS)
        synchronized(lock) {
            responseLatch = null
            return response.toString()
        }
    }

    fun close() {
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
    }

    companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private fun short(x: String) = UUID.fromString("0000$x-0000-1000-8000-00805f9b34fb")
        val KNOWN_SERVICES = listOf(
            UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2"), // vLinker / Vgate
            short("fff0"), // OBDLink CX og mange kloner
            short("ffe0"),
            short("18f0"),
        )
        val STANDARD_SERVICES = setOf(short("1800"), short("1801"), short("180a"), short("180f"))
    }
}
