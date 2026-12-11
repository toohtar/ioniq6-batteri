package no.ioniq6.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import no.ioniq6.app.CarViewModel
import no.ioniq6.app.Conn
import no.ioniq6.app.UiState
import no.ioniq6.obd.ChargeSession
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppScreen(vm: CarViewModel, onScan: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Oversikt", "Celler", "Ladelogg")

    Scaffold { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            ConnectionBar(state, onScan = onScan, onDisconnect = vm::disconnect)
            if (state.conn is Conn.Scanning || (state.conn !is Conn.Connected && state.devices.isNotEmpty())) {
                DeviceList(state) { vm.connect(it) }
            }
            TabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
            }
            when (tab) {
                0 -> Overview(state)
                1 -> Cells(state)
                else -> ChargeLog(state.sessions)
            }
        }
    }
}

@Composable
private fun ConnectionBar(state: UiState, onScan: () -> Unit, onDisconnect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val text = when (val c = state.conn) {
            Conn.Idle -> "Ikke tilkoblet"
            Conn.Scanning -> "Søker etter dongle …"
            is Conn.Connecting -> "Kobler til ${c.name} …"
            is Conn.Connected -> "Tilkoblet ${c.name}"
            is Conn.Failed -> c.message
        }
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        when (state.conn) {
            is Conn.Connected -> OutlinedButton(onClick = onDisconnect) { Text("Koble fra") }
            Conn.Scanning, is Conn.Connecting -> CircularProgressIndicator(Modifier.size(24.dp))
            else -> Button(onClick = onScan) { Text("Finn dongle") }
        }
    }
}

@Composable
private fun DeviceList(state: UiState, onPick: (no.ioniq6.app.FoundDevice) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth().height(180.dp).padding(horizontal = 12.dp)) {
        items(state.devices, key = { it.device.address }) { d ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(d) }.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(d.name, fontWeight = if (d.likelyObd) FontWeight.Bold else FontWeight.Normal)
                Text("${d.rssi} dBm", color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

private fun f1(x: Double?) = x?.let { "%.1f".format(Locale("nb"), it) } ?: "–"

@Composable
private fun Overview(state: UiState) {
    val m = state.snapshot.main
    val h = state.snapshot.health
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Ladenivå", style = MaterialTheme.typography.labelLarge)
                    Text(
                        (h?.socDisplay ?: m?.socBms)?.let { "${f1(it)} %" } ?: "–",
                        fontSize = 56.sp, fontWeight = FontWeight.Bold,
                    )
                    Text("BMS: ${f1(m?.socBms)} %", color = MaterialTheme.colorScheme.outline)
                    if (state.chargingNow) Text("Lader nå", color = Color(0xFF2E7D32), fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            ValueGrid(
                listOf(
                    "Effekt" to (m?.let { if (it.isCharging) "${f1(-it.powerKw)} kW inn" else "${f1(it.powerKw)} kW" } ?: "–"),
                    "Batterihelse (SOH)" to (h?.let { "${f1(it.sohPercent)} %" } ?: "–"),
                    "Spenning" to (m?.let { "${f1(it.voltageV)} V" } ?: "–"),
                    "Strøm" to (m?.let { "${f1(it.currentA)} A" } ?: "–"),
                    "Batteritemp. min/maks" to (m?.let { "${it.minTempC} / ${it.maxTempC} °C" } ?: "–"),
                    "Innløpstemp." to (m?.let { "${it.inletTempC} °C" } ?: "–"),
                    "Celle min/maks" to (m?.let { "%.2f / %.2f V".format(it.cellVoltMin, it.cellVoltMax) } ?: "–"),
                    "Celleavvik" to (m?.let { "${it.cellDeltaMv} mV" } ?: "–"),
                    "12V-batteri" to (state.snapshot.auxVoltage?.let { "${f1(it)} V" } ?: "–"),
                    "Kilometerstand" to (state.snapshot.odometerKm?.let { "$it km" } ?: "–"),
                    "Totalt ladet" to (m?.let { "${"%.0f".format(it.cumChargeKwh)} kWh" } ?: "–"),
                    "Totalt brukt" to (m?.let { "${"%.0f".format(it.cumDischargeKwh)} kWh" } ?: "–"),
                )
            )
        }
        item {
            Text(
                "Appen leser bare data og sender aldri kommandoer som endrer noe i bilen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun ValueGrid(rows: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (label, value) ->
                    Card(Modifier.weight(1f)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Cells(state: UiState) {
    val cells = state.snapshot.cells
    if (cells.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp)) {
            Text("Cellespenninger leses hvert minutt etter tilkobling.")
        }
        return
    }
    val min = cells.values.min()
    val max = cells.values.max()
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text(
            "${cells.size} celler · min %.2f V · maks %.2f V · avvik %d mV".format(min, max, Math.round((max - min) * 1000)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(8.dp))
        LazyVerticalGrid(columns = GridCells.Fixed(6), verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(cells.entries.toList(), key = { it.key }) { (no, v) ->
                val bg = when (v) {
                    min -> Color(0xFFFFCDD2)
                    max -> Color(0xFFC8E6C9)
                    else -> MaterialTheme.colorScheme.surfaceVariant
                }
                Column(
                    Modifier.background(bg, RoundedCornerShape(6.dp)).padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("$no", fontSize = 10.sp, color = Color.Gray)
                    Text("%.2f".format(v), fontSize = 13.sp, color = Color.Black)
                }
            }
        }
    }
}

@Composable
private fun ChargeLog(sessions: List<ChargeSession>) {
    if (sessions.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp)) {
            Text("Ingen ladeøkter ennå. Ha appen tilkoblet mens bilen lader, så lagres økten her.")
        }
        return
    }
    val fmt = SimpleDateFormat("d. MMM HH:mm", Locale("nb"))
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Totalt ${"%.1f".format(sessions.sumOf { it.kwhAdded })} kWh i ${sessions.size} økter",
                style = MaterialTheme.typography.titleSmall,
            )
        }
        items(sessions, key = { it.startMillis }) { s ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(fmt.format(Date(s.startMillis)), fontWeight = FontWeight.SemiBold)
                    Text("${"%.0f".format(s.socStart)} % → ${"%.0f".format(s.socEnd)} %  ·  ${"%.1f".format(s.kwhAdded)} kWh  ·  ${s.minutes} min")
                    Text(
                        "Maks ${"%.0f".format(s.maxPowerKw)} kW · laveste batteritemp. ${s.minBatteryTempC} °C",
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}
