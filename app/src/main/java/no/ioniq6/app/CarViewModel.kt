package no.ioniq6.app

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import no.ioniq6.app.ble.BleElmTransport
import no.ioniq6.app.data.SessionStore
import no.ioniq6.obd.ChargeSession
import no.ioniq6.obd.ChargeSessionTracker
import no.ioniq6.obd.EgmpPoller
import no.ioniq6.obd.Snapshot

data class FoundDevice(val device: BluetoothDevice, val name: String, val rssi: Int, val likelyObd: Boolean)

sealed interface Conn {
    data object Idle : Conn
    data object Scanning : Conn
    data class Connecting(val name: String) : Conn
    data class Connected(val name: String, val elmId: String) : Conn
    data class Failed(val message: String) : Conn
}

data class UiState(
    val conn: Conn = Conn.Idle,
    val devices: List<FoundDevice> = emptyList(),
    val snapshot: Snapshot = Snapshot(),
    val sessions: List<ChargeSession> = emptyList(),
    val chargingNow: Boolean = false,
)

@SuppressLint("MissingPermission")
class CarViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private val store = SessionStore(app)
    private val btManager = app.getSystemService(BluetoothManager::class.java)
    private var transport: BleElmTransport? = null
    private var pollJob: Job? = null

    private val tracker = ChargeSessionTracker(onFinished = { s ->
        store.add(s)
        _state.update { it.copy(sessions = store.load()) }
    })

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val sessions = store.load()
            _state.update { it.copy(sessions = sessions) }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: return
            val likely = OBD_NAMES.any { name.contains(it, ignoreCase = true) }
            _state.update { st ->
                val others = st.devices.filter { it.device.address != result.device.address }
                val list = (others + FoundDevice(result.device, name, result.rssi, likely))
                    .sortedWith(compareByDescending<FoundDevice> { it.likelyObd }.thenByDescending { it.rssi })
                st.copy(devices = list)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _state.update { it.copy(conn = Conn.Failed("Bluetooth-søk feilet (kode $errorCode)")) }
        }
    }

    fun startScan() {
        val scanner = btManager?.adapter?.bluetoothLeScanner
        if (scanner == null || btManager.adapter?.isEnabled != true) {
            _state.update { it.copy(conn = Conn.Failed("Slå på Bluetooth og prøv igjen")) }
            return
        }
        _state.update { it.copy(conn = Conn.Scanning, devices = emptyList()) }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, scanCallback)
        viewModelScope.launch {
            delay(12_000)
            stopScan()
        }
    }

    fun stopScan() {
        try {
            btManager?.adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
        _state.update { if (it.conn == Conn.Scanning) it.copy(conn = Conn.Idle) else it }
    }

    fun connect(d: FoundDevice) {
        stopScan()
        _state.update { it.copy(conn = Conn.Connecting(d.name)) }
        pollJob?.cancel()
        pollJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val t = BleElmTransport(getApplication(), d.device, onDisconnected = { onLost() })
                t.connect()
                transport = t
                val poller = EgmpPoller(t)
                val id = poller.init()
                _state.update { it.copy(conn = Conn.Connected(d.name, id.ifBlank { "ELM327" })) }
                var cycle = 0
                while (isActive) {
                    val now = System.currentTimeMillis()
                    val snap = poller.poll(cycle, now)
                    snap.main?.let { tracker.update(now, it, snap.health?.socDisplay) }
                    _state.update { it.copy(snapshot = snap, chargingNow = tracker.active) }
                    cycle++
                    delay(2_000)
                }
            } catch (e: Exception) {
                _state.update { it.copy(conn = Conn.Failed(e.message ?: "Ukjent feil")) }
                transport?.close()
                transport = null
            }
        }
    }

    private fun onLost() {
        tracker.flush()
        pollJob?.cancel()
        _state.update {
            if (it.conn is Conn.Connected) it.copy(conn = Conn.Failed("Mistet forbindelsen med donglen")) else it
        }
    }

    fun disconnect() {
        pollJob?.cancel()
        tracker.flush()
        transport?.close()
        transport = null
        _state.update { it.copy(conn = Conn.Idle, chargingNow = false) }
    }

    override fun onCleared() {
        disconnect()
        super.onCleared()
    }

    companion object {
        val OBD_NAMES = listOf("obd", "vlink", "v-link", "elm", "obdlink", "icar", "vgate", "kiwi", "veepeak")
    }
}
