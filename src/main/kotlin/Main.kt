import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Palette: dark slate base, one accent, three status colors.
object C {
    val bg = Color(0xFF0F141B)
    val panel = Color(0xFF18202A)
    val panel2 = Color(0xFF212B37)
    val line = Color(0xFF2C3846)
    val text = Color(0xFFE8EDF3)
    val muted = Color(0xFF8C9AAB)
    val accent = Color(0xFF4F9DFF)
    val ok = Color(0xFF3DD68C)
    val warn = Color(0xFFF5B946)
    val bad = Color(0xFFFF5F5F)
}

fun Severity.color() = when (this) { Severity.OK -> C.ok; Severity.WARN -> C.warn; Severity.BAD -> C.bad; Severity.UNKNOWN -> C.muted }
fun levelColor(pct: Int) = when { pct >= 80 -> C.ok; pct >= 50 -> C.accent; pct >= 20 -> C.warn; else -> C.bad }
fun healthColor(pct: Int) = when { pct >= 80 -> C.ok; pct >= 70 -> C.warn; else -> C.bad }

fun main() = application {
    // Dock icon while running from Gradle; the packaged app uses packaging/icon.icns.
    LaunchedEffect(Unit) {
        runCatching {
            Thread.currentThread().contextClassLoader.getResource("icon.png")?.let { java.awt.Taskbar.getTaskbar().iconImage = javax.imageio.ImageIO.read(it) }
        }
    }
    Window(onCloseRequest = ::exitApplication, title = "Device Scanner", icon = LogoPainter, state = rememberWindowState(width = 1180.dp, height = 820.dp)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = C.accent, background = C.bg, surface = C.panel)) { App() }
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

    val scan: (String) -> Unit = { serial ->
        scanning = true
        scope.launch {
            Log.d("Mulai scan $serial")
            runCatching { withContext(Dispatchers.IO) { Adb.scan(serial) } }
                .onSuccess { result = it; Log.d("Scan selesai") }
                .onFailure { Log.d("Scan gagal: $it") }
            scanning = false
        }
    }

    Row(Modifier.fillMaxSize().background(C.bg)) {
        Sidebar(devices, adbError, scanning, logs, scan)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val r = result
            if (r == null) EmptyState(devices.any { it.ready }) else Report(r)
        }
    }
}

// ---------- Sidebar ----------

@Composable
fun Sidebar(devices: List<DeviceEntry>, adbError: String?, scanning: Boolean, logs: List<String>, onScan: (String) -> Unit) {
    Column(Modifier.width(300.dp).fillMaxHeight().background(C.panel).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(40.dp)) { drawLogo() }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Device Scanner", color = C.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Cek keaslian HP lewat USB", color = C.muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Label("PERANGKAT")
        adbError?.let { Text("adb error: $it", color = C.bad, fontSize = 12.sp) }
        if (devices.isEmpty() && adbError == null) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, C.line, RoundedCornerShape(12.dp)).padding(14.dp)) {
                Text("Belum ada HP.\nColok kabel, aktifkan USB debugging, lalu ketuk Izinkan di HP.", color = C.muted, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        devices.forEach { d ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.panel2).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(if (d.ready) C.ok else C.warn)
                    Spacer(Modifier.width(8.dp))
                    Text(d.serial, color = C.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
                Text(d.stateLabel, color = if (d.ready) C.ok else C.warn, fontSize = 12.sp)
                Button(
                    onClick = { onScan(d.serial) }, enabled = d.ready && !scanning,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                ) {
                    if (scanning) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = C.text)
                    else Text("Scan sekarang")
                }
            }
        }
        Spacer(Modifier.weight(1f))
        var showLog by remember { mutableStateOf(true) }
        Row(Modifier.clickable { showLog = !showLog }, verticalAlignment = Alignment.CenterVertically) {
            Label("LOG DEBUG")
            Spacer(Modifier.width(6.dp))
            Text(if (showLog) "sembunyikan" else "tampilkan", color = C.accent, fontSize = 11.sp)
        }
        if (showLog) {
            val listState = rememberLazyListState()
            LaunchedEffect(logs.size) { if (logs.isNotEmpty()) listState.scrollToItem(logs.lastIndex) }
            LazyColumn(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(10.dp)).background(C.bg).padding(8.dp), state = listState) {
                items(logs) { Text(it, color = C.muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 14.sp) }
            }
        }
    }
}

@Composable
fun EmptyState(ready: Boolean) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(110.dp)) { drawLogo() }
        Spacer(Modifier.height(20.dp))
        Text(if (ready) "HP siap dipindai" else "Menunggu HP tercolok", color = C.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(if (ready) "Klik Scan sekarang di panel kiri." else "Aktifkan USB debugging di HP. Panduan ada di README.", color = C.muted)
    }
}

// ---------- Report ----------

@Composable
fun Report(r: ScanResult) {
    val b = r.battery
    val id = r.identity
    val components = remember(r) { Components.from(r) }
    val board = Components.boardDate(r.props)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        // Header: which phone, how old.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(id["Merek"].orEmpty().uppercase(), color = C.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text(id["Model"].orEmpty(), color = C.text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text(
                    listOfNotNull(
                        "Android ${id["Android"]}",
                        board?.let { "Dibuat ${it.monthValue}/${it.year} (umur ${Components.age(it, java.time.LocalDate.now())})" },
                        id["Kode produk"],
                    ).joinToString("  ·  "),
                    color = C.muted, fontSize = 13.sp,
                )
            }
        }

        var tab by remember { mutableStateOf(0) }
        Tabs(listOf("Ringkasan kondisi", "Detail perangkat"), tab) { tab = it }
        if (tab == 1) { DetailPage(r); return@Column }

        Verdict(components)
        // Lock/finance status matters most to buyers, so it sits right under the verdict.
        components.filter { it.checks.isNotEmpty() }.forEach { ComponentCard(it, Modifier.fillMaxWidth()) }

        // Battery hero: two gauges + stat tiles.
        Panel {
            SectionTitle("Baterai")
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                val level = b["level"]?.toIntOrNull()
                val asoc = b["mSavedBatteryAsoc"]?.toIntOrNull()
                Gauge(level, "Isi baterai", levelColor(level ?: 0), sub = b["status"]?.let { statusLabel[it] ?: it })
                Gauge(asoc, "Kesehatan", healthColor(asoc ?: 0), sub = if (asoc == null) "tidak tersedia" else "dari kapasitas asli")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val t = b["temperature"]?.toIntOrNull()
                        Stat("Suhu", t?.let { "%.1f".format(it / 10.0) } ?: "-", "°C", Modifier.weight(1f), if ((t ?: 0) >= 450) C.warn else C.text)
                        Stat("Tegangan", b["voltage"]?.toIntOrNull()?.let { "%.2f".format(it / 1000.0) } ?: "-", "V", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Stat("Estimasi kapasitas", r.estimatedCapacityMah?.toString() ?: "-", "mAh", Modifier.weight(1f))
                        val cal = Components.parseDate(b["LLB CAL"])
                        Stat("Baterai dibuat", cal?.let { "${it.monthValue}/${it.year}" } ?: "-", "", Modifier.weight(1f))
                    }
                }
            }
        }

        // Component grid, two per row; tap a card for technical details.
        Text("Status komponen", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        components.filter { it.checks.isEmpty() }.chunked(2).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { ComponentCard(it, Modifier.weight(1f).fillMaxHeight()) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Legend()
    }
}

@Composable
fun Tabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(C.panel).padding(4.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Text(
                l, color = if (on) C.bg else C.muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(if (on) C.accent else Color.Transparent)
                    .clickable { onSelect(i) }.padding(horizontal = 18.dp, vertical = 9.dp),
            )
        }
    }
}

// ---------- Detail page ----------

@Composable
fun DetailPage(r: ScanResult) {
    val sections = remember(r) { DeviceInfo.sections(r) }
    val cameras = remember(r) { DeviceInfo.cameras(r.raw["camera"].orEmpty()) }
    val features = remember(r) { DeviceInfo.features(r.raw["features"].orEmpty()) }
    val sensors = remember(r) { Components.parseSensors(r.raw["sensors"].orEmpty()) }

    val specs = remember(r) { DeviceInfo.quickSpecs(r) }
    var technical by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Spesifikasi singkat", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        specs.chunked(4).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { SpecTile(it, Modifier.weight(1f).fillMaxHeight()) } }
        }

        val owned = features.filter { it.present }
        if (owned.isNotEmpty()) Panel {
            SectionTitle("Fitur yang dimiliki HP ini")
            owned.chunked(5).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { f ->
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(C.ok.copy(alpha = 0.12f)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("✓", color = C.ok, fontWeight = FontWeight.Bold); Spacer(Modifier.width(8.dp))
                            Text(f.label, color = C.text, fontSize = 13.sp)
                        }
                    }
                    repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, C.line, RoundedCornerShape(12.dp)).clickable { technical = !technical }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Data teknis lengkap", color = C.text, fontWeight = FontWeight.SemiBold)
                Text("Untuk teknisi: nomor seri, firmware, keamanan, detail kamera, dan semua sensor.", color = C.muted, fontSize = 12.sp)
            }
            Text(if (technical) "Sembunyikan ▲" else "Lihat ▼", color = C.accent, fontWeight = FontWeight.Medium)
        }
        if (!technical) return@Column

        sections.chunked(2).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { InfoCard(it, Modifier.weight(1f).fillMaxHeight()) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (cameras.isNotEmpty()) Panel {
            SectionTitle("📷  Kamera (${cameras.size})")
            Text("Megapiksel di bawah adalah resolusi foto standar. Angka di iklan bisa lebih besar karena kamera menggabungkan beberapa piksel jadi satu. Sebagian kamera di daftar bisa berupa mode khusus dari lensa yang sama, sesuai laporan sistem.", color = C.muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                cameras.forEach { cam ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(C.panel2).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(listOf("Kamera ${cam.facing.lowercase()}", cam.role).filter { it.isNotEmpty() }.joinToString(" · "), color = C.muted, fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(cam.megapixels?.let { "%.0f".format(it) } ?: "-", color = C.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Text(" MP", color = C.muted, modifier = Modifier.padding(bottom = 5.dp))
                        }
                        cam.maxMegapixels?.let { Text("Sensor penuh %.0f MP".format(it), color = C.accent, fontSize = 12.sp) }
                        Text(listOfNotNull(cam.aperture, cam.focalMm).joinToString(" · "), color = C.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (cam.flash) Tag("Flash", C.warn)
                            if (cam.ois) Tag("OIS", C.ok)
                        }
                    }
                }
            }
            Text("f/ = bukaan lensa, makin kecil angkanya makin terang di tempat gelap. OIS = penahan getar agar foto tidak blur.", color = C.muted, fontSize = 11.sp)
        }

        if (features.isNotEmpty()) Panel {
            SectionTitle("✅  Fitur hardware")
            Text("Fitur yang dimiliki HP ini menurut sistem. Abu-abu berarti tidak ada di model ini.", color = C.muted, fontSize = 12.sp)
            features.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { f ->
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (f.present) C.ok.copy(alpha = 0.12f) else C.panel2).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (f.present) "✓" else "–", color = if (f.present) C.ok else C.muted, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text(f.label, color = if (f.present) C.text else C.muted, fontSize = 13.sp)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        if (sensors.isNotEmpty()) {
            var all by remember { mutableStateOf(false) }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("🧭  Daftar sensor (${sensors.size})", Modifier.weight(1f))
                    Text(if (all) "ringkas" else "tampilkan semua", color = C.accent, fontSize = 12.sp, modifier = Modifier.clickable { all = !all })
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    Text("Fungsi", color = C.muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    Text("Nama chip", color = C.muted, fontSize = 11.sp, modifier = Modifier.weight(2f))
                    Text("Pembuat", color = C.muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                }
                (if (all) sensors else sensors.distinctBy { it.type }.take(10)).forEachIndexed { i, sn ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (i % 2 == 0) C.panel2 else Color.Transparent).padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(DeviceInfo.sensorLabel(sn.type), color = C.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(sn.name, color = C.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(2f))
                        Text(sn.vendor, color = C.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
fun SpecTile(s: Spec, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(C.panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(C.accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) { Text(s.glyph, fontSize = 16.sp) }
            Spacer(Modifier.width(8.dp))
            Text(s.label, color = C.muted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(s.value, color = C.text, fontSize = if (s.value.length > 11) 18.sp else 22.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp)
        Text(s.sub.ifEmpty { " " }, color = C.muted, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

@Composable
fun InfoCard(s: InfoSection, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(C.panel).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(C.accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) { Text(s.glyph, fontSize = 17.sp) }
            Spacer(Modifier.width(10.dp))
            Text(s.title, color = C.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        s.rows.forEach { row ->
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.label, color = C.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(row.value, color = C.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
                }
                if (row.hint.isNotEmpty()) Text(row.hint, color = C.muted.copy(alpha = 0.75f), fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
    }
}

@Composable
fun Tag(t: String, color: Color) = Text(t, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 2.dp))

@Composable
fun Verdict(components: List<Component>) {
    val ok = components.count { it.severity == Severity.OK }
    val warn = components.count { it.severity == Severity.WARN }
    val bad = components.count { it.severity == Severity.BAD }
    val unknown = components.count { it.severity == Severity.UNKNOWN }
    val (headline, color) = when {
        bad > 0 -> "Ada $bad komponen bermasalah" to C.bad
        warn > 0 -> "HP normal, $warn hal perlu diperhatikan" to C.warn
        else -> "HP dalam kondisi baik" to C.ok
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.12f)).border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(16.dp)).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Text(if (bad > 0) "✕" else if (warn > 0) "!" else "✓", color = C.bg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(headline, color = C.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Hasil pemeriksaan ${components.size} komponen. Ketuk kartu untuk melihat detail.", color = C.muted, fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CountPill(ok, "Normal", C.ok)
            CountPill(warn, "Perhatian", C.warn)
            CountPill(bad, "Masalah", C.bad)
            CountPill(unknown, "Belum dicek", C.muted)
        }
    }
}

@Composable
fun CountPill(n: Int, label: String, color: Color) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(C.panel).padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(n.toString(), color = if (n > 0) color else C.muted, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(label, color = C.muted, fontSize = 11.sp)
    }
}

fun Severity.label() = when (this) { Severity.OK -> "Normal"; Severity.WARN -> "Perhatian"; Severity.BAD -> "Bermasalah"; Severity.UNKNOWN -> "Belum dicek" }

@Composable
fun ComponentCard(c: Component, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    val color = c.severity.color()
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(C.panel).clickable { open = !open }) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(color))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                    Text(c.glyph, fontSize = 20.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, color = C.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(color); Spacer(Modifier.width(6.dp))
                        Text(c.severity.label(), color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
                ConfidenceChip(c.confidence)
            }
            Text(c.summary, color = C.text, fontSize = 14.sp, lineHeight = 20.sp)
            c.checks.forEach { ch ->
                val col = ch.severity.color()
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.panel2).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).clip(CircleShape).background(col.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        Text(when (ch.severity) { Severity.OK -> "✓"; Severity.WARN -> "!"; Severity.BAD -> "✕"; Severity.UNKNOWN -> "?" }, color = col, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ch.name, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(ch.text, color = C.muted, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    ConfidenceChip(ch.confidence)
                }
            }
            Text(if (open) "Sembunyikan detail ▲" else "Lihat detail teknis ▼", color = C.accent, fontSize = 12.sp)
            if (open) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.bg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                c.details.forEach { (k, v) ->
                    Row {
                        Text(k, color = C.muted, fontSize = 12.sp, modifier = Modifier.width(180.dp))
                        Text(v, color = C.text, fontSize = 12.sp, fontFamily = if (k == "Catatan") FontFamily.Default else FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
fun Legend() {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, C.line, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Seberapa yakin hasilnya?", color = C.text, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) { ConfidenceChip(Confidence.PASTI); Spacer(Modifier.width(10.dp)); Text("Dibaca dari tanda permanen di mesin HP. Tidak bisa dipalsukan.", color = C.muted, fontSize = 12.sp) }
        Row(verticalAlignment = Alignment.CenterVertically) { ConfidenceChip(Confidence.KUAT); Spacer(Modifier.width(10.dp)); Text("Dari data sensor atau chip komponen. Sangat bisa dipercaya.", color = C.muted, fontSize = 12.sp) }
        Row(verticalAlignment = Alignment.CenterVertically) { ConfidenceChip(Confidence.LEMAH); Spacer(Modifier.width(10.dp)); Text("Hanya laporan sistem. Sebaiknya dicek langsung juga.", color = C.muted, fontSize = 12.sp) }
    }
}

@Composable
fun ConfidenceChip(c: Confidence) {
    val color = when (c) { Confidence.PASTI -> C.accent; Confidence.KUAT -> C.text; Confidence.LEMAH -> C.muted }
    Text(
        c.label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** Circular 270° gauge; value null draws an empty track. */
@Composable
fun Gauge(value: Int?, label: String, color: Color, sub: String?) {
    val sweep by animateFloatAsState((value ?: 0).coerceIn(0, 100) / 100f * 270f, tween(700))
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                val stroke = Stroke(14.dp.toPx(), cap = StrokeCap.Round)
                drawArc(C.line, 135f, 270f, false, style = stroke)
                if (value != null) drawArc(color, 135f, sweep, false, style = stroke)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value?.let { "$it%" } ?: "–", color = C.text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text(label, color = C.muted, fontSize = 12.sp)
            }
        }
        sub?.let { Text(it, color = if (value == null) C.muted else color, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
    }
}

@Composable
fun Stat(label: String, value: String, unit: String, modifier: Modifier = Modifier, valueColor: Color = C.text) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(C.panel2).padding(14.dp)) {
        Text(label, color = C.muted, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = valueColor, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (unit.isNotEmpty()) { Spacer(Modifier.width(4.dp)); Text(unit, color = C.muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 3.dp)) }
        }
    }
}

@Composable
fun KeyValue(k: String, v: String, modifier: Modifier) {
    Column(modifier.padding(vertical = 6.dp)) {
        Text(k, color = C.muted, fontSize = 12.sp)
        Text(v, color = C.text, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.panel).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun SectionTitle(t: String, modifier: Modifier = Modifier) = Text(t, color = C.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = modifier)

@Composable
fun Label(t: String) = Text(t, color = C.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)

@Composable
fun Dot(color: Color, size: Dp = 8.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))
