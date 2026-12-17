import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Device Scanner", state = rememberWindowState(width = 1000.dp, height = 720.dp)) {
        MaterialTheme { App() }
    }
}

@Composable
fun App() {
    var devices by remember { mutableStateOf(emptyList<DeviceEntry>()) }
    var adbError by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ScanResult?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val logs = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val l: (String) -> Unit = { scope.launch { logs.add(it) } }
        Log.listeners += l
        onDispose { Log.listeners -= l }
    }

    // Poll adb every 2s so plugging/authorizing the phone shows up on its own.
    LaunchedEffect(Unit) {
        var last: List<DeviceEntry>? = null
        while (true) {
            runCatching { withContext(Dispatchers.IO) { Adb.listDevices() } }
                .onSuccess { adbError = null; devices = it; if (it != last) Log.d("Perangkat: ${it.ifEmpty { "tidak ada" }}"); last = it }
                .onFailure { adbError = it.message ?: it.toString() }
            delay(2000)
        }
    }

    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.width(320.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Perangkat tercolok", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            adbError?.let { Text("adb error: $it", color = MaterialTheme.colorScheme.error) }
            if (devices.isEmpty() && adbError == null) {
                Text("Belum ada HP. Colok kabel USB, aktifkan USB debugging, lalu ketuk 'Izinkan' di HP. Lihat README.")
            }
            devices.forEach { d ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(d.serial, fontFamily = FontFamily.Monospace)
                        Text(d.stateLabel, color = if (d.ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        Button(enabled = d.ready && !scanning, onClick = {
                            scanning = true
                            scope.launch {
                                Log.d("Mulai scan ${d.serial}")
                                runCatching { withContext(Dispatchers.IO) { Adb.scan(d.serial) } }
                                    .onSuccess { result = it; Log.d("Scan selesai") }
                                    .onFailure { Log.d("Scan gagal: $it") }
                                scanning = false
                            }
                        }) { Text(if (scanning) "Memindai..." else "Scan identitas & baterai") }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text("Log debug", fontWeight = FontWeight.Bold)
            val listState = rememberLazyListState()
            LaunchedEffect(logs.size) { if (logs.isNotEmpty()) listState.scrollToItem(logs.lastIndex) }
            LazyColumn(Modifier.fillMaxWidth().height(240.dp), state = listState) {
                items(logs) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            }
        }

        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val r = result
            if (r == null) {
                Text("Hasil scan muncul di sini.", fontSize = 16.sp)
            } else {
                Section("Identitas", r.identity)
                val b = r.battery
                Section(
                    "Baterai",
                    linkedMapOf(
                        "Level" to (b["level"]?.let { "$it%" } ?: "-"),
                        "Status" to (b["status"]?.let { statusLabel[it] ?: it } ?: "-"),
                        "Health" to (b["health"]?.let { healthLabel[it] ?: it } ?: "-"),
                        "Suhu" to (b["temperature"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10.0) } ?: "-"),
                        "Tegangan" to (b["voltage"]?.let { "$it mV" } ?: "-"),
                        "Teknologi" to (b["technology"] ?: "-"),
                        "Charge counter" to (b["Charge counter"] ?: b["charge_counter (sysfs)"] ?: "-"),
                        "Estimasi kapasitas penuh" to (r.estimatedCapacityMah?.let { "± $it mAh" } ?: "-"),
                        // Samsung One UI exposes battery health (ASOC) here on newer builds.
                        "Samsung ASOC" to (b["mSavedBatteryAsoc"] ?: "-"),
                    ),
                )
                Section("dumpsys battery (mentah)", b)
            }
        }
    }
}

// android.os.BatteryManager constants, as printed by dumpsys battery.
val statusLabel = mapOf("1" to "Unknown", "2" to "Charging", "3" to "Discharging", "4" to "Not charging", "5" to "Full")
val healthLabel = mapOf("1" to "Unknown", "2" to "Good", "3" to "Overheat", "4" to "Dead", "5" to "Over voltage", "6" to "Failure", "7" to "Cold")

@Composable
fun Section(title: String, rows: Map<String, String>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            rows.forEach { (k, v) ->
                Row { Text(k, Modifier.width(220.dp)); Text(v, fontFamily = FontFamily.Monospace) }
            }
        }
    }
}
