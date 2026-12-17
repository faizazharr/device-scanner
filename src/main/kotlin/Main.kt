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
import androidx.compose.ui.text.style.TextAlign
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

sealed interface ScanState {
    data object Idle : ScanState
    data class Scanning(val serial: String, val step: Int, val label: String) : ScanState
    data class Failed(val serial: String, val title: String, val detail: String, val technical: String) : ScanState
    /** [history] = earlier scans of this phone and what changed; recorded once per scan, not per screen visit. */
    data class Done(val result: ScanResult, val history: Pair<List<PastScan>, List<String>>) : ScanState
}

@Composable
fun App() {
    var devices by remember { mutableStateOf(emptyList<DeviceEntry>()) }
    var adbError by remember { mutableStateOf<Throwable?>(null) }
    var state by remember { mutableStateOf<ScanState>(ScanState.Idle) }
    var refresh by remember { mutableStateOf(0) }
    val logs = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val l: (String) -> Unit = { scope.launch { logs.add(it) } }
        Log.listeners += l
        onDispose { Log.listeners -= l }
    }

    // Poll adb every 2s so plugging/authorizing the phone shows up on its own; "Coba lagi" restarts it at once.
    LaunchedEffect(refresh) {
        var last: List<DeviceEntry>? = null
        while (true) {
            runCatching { withContext(Dispatchers.IO) { Adb.listDevices() } }
                .onSuccess { adbError = null; devices = it; if (it != last) Log.d("Perangkat: ${it.ifEmpty { "tidak ada" }}"); last = it }
                .onFailure { if (adbError == null) Log.d("adb gagal: $it"); adbError = it }
            delay(2000)
        }
    }

    val scanning = state is ScanState.Scanning
    val scan: (String) -> Unit = { serial ->
        state = ScanState.Scanning(serial, 0, "Menghubungkan ke HP")
        scope.launch {
            Log.d("Mulai scan $serial")
            runCatching {
                withContext(Dispatchers.IO) { Adb.scan(serial) { step, label -> state = ScanState.Scanning(serial, step, label) } }
            }.onSuccess { r ->
                val history = withContext(Dispatchers.IO) { ScanHistory.recordScan(r) }
                state = ScanState.Done(r, history); Log.d("Scan selesai")
            }
                .onFailure { e ->
                    Log.d("Scan gagal: $e")
                    val (title, detail) = Adb.friendlyError(e)
                    state = ScanState.Failed(serial, title, detail, e.toString())
                }
        }
    }

    Row(Modifier.fillMaxSize().background(C.bg)) {
        Sidebar(devices, adbError != null, scanning, logs, scan)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (val st = state) {
                is ScanState.Done -> Report(st.result, st.history)
                is ScanState.Scanning -> ScanningState(st)
                is ScanState.Failed -> ErrorState(
                    st.title, st.detail, st.technical,
                    primary = "Coba lagi" to { scan(st.serial) },
                    secondary = "Kembali" to { state = ScanState.Idle },
                )
                ScanState.Idle -> when {
                    adbError != null -> ErrorState(
                        Adb.friendlyError(adbError!!).first, Adb.friendlyError(adbError!!).second, adbError.toString(),
                        primary = "Coba lagi" to { adbError = null; refresh++ },
                    )
                    devices.isEmpty() -> EmptyState()
                    devices.none { it.ready } -> AuthorizeState(devices.first())
                    else -> ReadyState(devices.filter { it.ready }) { scan(it) }
                }
            }
        }
    }
}

// ---------- Sidebar ----------

@Composable
fun Sidebar(devices: List<DeviceEntry>, adbFailed: Boolean, scanning: Boolean, logs: List<String>, onScan: (String) -> Unit) {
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
        when {
            adbFailed -> Text("Tidak bisa membaca daftar HP. Lihat penjelasan di kanan.", color = C.bad, fontSize = 12.sp)
            devices.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = C.muted)
                Spacer(Modifier.width(8.dp))
                Text("Mencari HP yang tercolok...", color = C.muted, fontSize = 12.sp)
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
                ) { Text(if (scanning) "Memindai..." else "Scan sekarang") }
            }
        }
        Spacer(Modifier.weight(1f))
        var showLog by remember { mutableStateOf(false) }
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

// ---------- Full-page states ----------

@Composable
fun StatePage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(40.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
fun Steps(steps: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.panel).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        steps.forEachIndexed { i, (title, body) ->
            Row {
                Box(Modifier.size(28.dp).clip(CircleShape).background(C.accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = C.accent, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(title, color = C.text, fontWeight = FontWeight.SemiBold)
                    Text(body, color = C.muted, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
        }
    }
}

@Composable
fun EmptyState() = StatePage {
    Canvas(Modifier.size(96.dp)) { drawLogo() }
    Text("Belum ada HP tercolok", color = C.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text("Ikuti langkah berikut. HP akan muncul otomatis begitu terhubung.", color = C.muted)
    Steps(listOf(
        "Aktifkan mode pengembang" to "Buka Settings > About phone > Software information, ketuk Build number 7 kali.",
        "Nyalakan USB debugging" to "Buka Settings > Developer options, aktifkan USB debugging.",
        "Colok kabel data" to "Pakai kabel USB yang bisa transfer data, bukan kabel charge saja.",
        "Izinkan di HP" to "Ketuk Allow pada pesan \"Allow USB debugging?\" dan centang Always allow.",
    ))
}

@Composable
fun AuthorizeState(d: DeviceEntry) = StatePage {
    Box(Modifier.size(72.dp).clip(CircleShape).background(C.warn.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { Text("🔐", fontSize = 32.sp) }
    Text(if (d.state == "unauthorized") "Izinkan komputer ini di HP" else "HP terhubung tapi belum siap", color = C.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text(d.stateLabel, color = C.warn)
    Steps(
        if (d.state == "unauthorized") listOf(
            "Buka kunci layar HP" to "Pesan izin hanya muncul saat layar tidak terkunci.",
            "Ketuk Allow" to "Pada pesan \"Allow USB debugging?\", centang Always allow lalu ketuk Allow.",
            "Pesan tidak muncul?" to "Cabut-colok kabel, atau di Developer options ketuk Revoke USB debugging authorizations lalu colok lagi.",
        ) else listOf(
            "Cabut lalu colok lagi kabel" to "Koneksi kadang macet saat HP baru dicolok.",
            "Ganti port atau kabel" to "Coba port USB lain di laptop atau kabel data lain.",
        )
    )
}

@Composable
fun ReadyState(ready: List<DeviceEntry>, onScan: (String) -> Unit) = StatePage {
    Canvas(Modifier.size(96.dp)) { drawLogo() }
    Text("HP siap dipindai", color = C.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text("Pemindaian butuh sekitar 10 detik. Jangan cabut kabel selama proses.", color = C.muted)
    ready.forEach { d ->
        Button(onClick = { onScan(d.serial) }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp)) {
            Text("Mulai scan ${d.serial}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun ScanningState(st: ScanState.Scanning) = StatePage {
    val progress by animateFloatAsState(st.step.toFloat() / Adb.totalSteps, tween(400))
    CircularProgressIndicator(Modifier.size(64.dp), strokeWidth = 5.dp, color = C.accent)
    Text("Memindai HP...", color = C.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text(st.label, color = C.accent, fontSize = 15.sp)
    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = C.accent, trackColor = C.panel2)
    Text("Langkah ${st.step} dari ${Adb.totalSteps} · Jangan cabut kabel", color = C.muted, fontSize = 12.sp)
}

@Composable
fun ErrorState(title: String, detail: String, technical: String, primary: Pair<String, () -> Unit>, secondary: Pair<String, () -> Unit>? = null) = StatePage {
    var showTech by remember { mutableStateOf(false) }
    Box(Modifier.size(72.dp).clip(CircleShape).background(C.bad.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Text("!", color = C.bad, fontSize = 34.sp, fontWeight = FontWeight.Bold)
    }
    Text(title, color = C.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text(detail, color = C.muted, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = primary.second, shape = RoundedCornerShape(12.dp)) { Text(primary.first) }
        secondary?.let { OutlinedButton(onClick = it.second, shape = RoundedCornerShape(12.dp)) { Text(it.first, color = C.text) } }
    }
    Text(if (showTech) "Sembunyikan detail teknis" else "Detail teknis untuk teknisi", color = C.accent, fontSize = 12.sp, modifier = Modifier.clickable { showTech = !showTech })
    if (showTech) Text(technical, color = C.muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
}

// ---------- Report ----------

@Composable
fun Report(r: ScanResult, history: Pair<List<PastScan>, List<String>>) {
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
        Tabs(listOf("Laporan screening", "Ringkasan kondisi", "Detail perangkat"), tab) { tab = it }
        if (tab == 0) { ScreeningPage(r, history); return@Column }
        if (tab == 2) { DetailPage(r); return@Column }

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

// ---------- Screening report ----------

fun PartStatus.color() = when (this) { PartStatus.ASLI -> C.ok; PartStatus.BERFUNGSI -> C.accent; PartStatus.DIGANTI -> C.warn; PartStatus.CURIGA -> C.bad; PartStatus.BELUM -> C.muted }

sealed interface ExportState {
    data object Idle : ExportState
    data object Saving : ExportState
    data class Saved(val file: java.io.File) : ExportState
    data class Failed(val reason: String) : ExportState
}

@Composable
fun ScreeningPage(r: ScanResult, history: Pair<List<PastScan>, List<String>>) {
    val s = remember(r) { ScreeningReport.build(r) }
    var export by remember(r) { mutableStateOf<ExportState>(ExportState.Idle) }
    val scope = rememberCoroutineScope()
    val vColor = s.verdictSeverity.color()

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // Verdict banner.
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(vColor.copy(alpha = 0.12f)).border(1.dp, vColor.copy(alpha = 0.45f), RoundedCornerShape(18.dp)).padding(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(vColor), contentAlignment = Alignment.Center) {
                Text(when (s.verdictSeverity) { Severity.OK -> "✓"; Severity.BAD -> "✕"; else -> "!" }, color = C.bg, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text("HASIL SCREENING", color = vColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text(s.verdict, color = C.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(s.verdictDetail, color = C.muted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { s.coveragePercent / 100f }, modifier = Modifier.width(140.dp).height(6.dp).clip(RoundedCornerShape(3.dp)), color = C.accent, trackColor = C.panel2)
                    Spacer(Modifier.width(8.dp))
                    Text("Cakupan pemeriksaan ${s.checkedParts}/${s.parts.size} bagian (${s.coveragePercent}%)", color = C.muted, fontSize = 12.sp)
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    export = ExportState.Saving
                    scope.launch {
                        export = runCatching { withContext(Dispatchers.IO) { ScreeningReport.export(s).also { f -> runCatching { java.awt.Desktop.getDesktop().browse(f.toURI()) } } } }
                            .fold({ ExportState.Saved(it) }, { ExportState.Failed(it.message ?: it.toString()) })
                    }
                }, enabled = export != ExportState.Saving, shape = RoundedCornerShape(10.dp)) {
                    Text(if (export == ExportState.Saving) "Menyimpan..." else "Simpan laporan")
                }
                Text("HTML, bisa dicetak jadi PDF", color = C.muted, fontSize = 11.sp)
            }
        }
        when (val e = export) {
            is ExportState.Saved -> Notice(C.ok, "Laporan tersimpan dan dibuka di browser. Tekan Cmd+P untuk cetak atau simpan PDF.", e.file.absolutePath)
            is ExportState.Failed -> Notice(C.bad, "Laporan gagal disimpan. Pastikan folder Documents bisa ditulis, lalu coba lagi.", e.reason)
            else -> {}
        }

        // Originality table.
        Panel {
            SectionTitle("Status keaslian komponen")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PartStatus.entries.forEach { st ->
                    val n = s.parts.count { it.status == st }
                    Row(Modifier.clip(RoundedCornerShape(50)).background(st.color().copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Dot(st.color()); Spacer(Modifier.width(6.dp))
                        Text("$n ${st.label}", color = if (n > 0) st.color() else C.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            s.parts.forEach { p ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.panel2).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.glyph, fontSize = 20.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = C.text, fontWeight = FontWeight.SemiBold)
                        Text(p.reason, color = C.muted, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(p.status.label, color = p.status.color(), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.border(1.5.dp, p.status.color(), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp))
                        Text(p.confidence.label, color = C.muted, fontSize = 10.sp)
                    }
                }
            }
        }

        FingerprintTest(r)

        // Earlier scans of the same phone on this Mac.
        Panel {
            SectionTitle("Riwayat scan HP ini")
            val (before, changes) = history
            when {
                before.isEmpty() -> Text("Ini scan pertama HP ini di komputer ini. Scan berikutnya akan dibandingkan dengan hasil hari ini.", color = C.muted, fontSize = 13.sp)
                changes.isEmpty() -> Text("Sudah ${before.size} kali discan sebelumnya (terakhir ${before.last().at.toLocalDate()}). Tidak ada perubahan penting.", color = C.ok, fontSize = 13.sp)
                else -> changes.forEach { Text("⚠ $it", color = C.warn, fontSize = 13.sp) }
            }
        }

        // Usage history.
        Panel {
            SectionTitle("Riwayat pemakaian")
            s.usage.chunked(3).forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { u ->
                        Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(C.panel2).padding(14.dp)) {
                            Text(u.label, color = C.muted, fontSize = 12.sp)
                            Spacer(Modifier.height(4.dp))
                            if (u.value != null) Text(u.value, color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            else {
                                Text("Tidak tersedia", color = C.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(u.reason, color = C.muted.copy(alpha = 0.8f), fontSize = 11.sp, lineHeight = 15.sp)
                            }
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        ComponentCard(s.lock, Modifier.fillMaxWidth())
        ComponentCard(s.security, Modifier.fillMaxWidth())

        if (s.recommendations.isNotEmpty()) Panel {
            SectionTitle("Rekomendasi")
            s.recommendations.forEach { Row { Text("→", color = C.accent); Spacer(Modifier.width(10.dp)); Text(it, color = C.text, fontSize = 14.sp, lineHeight = 20.sp) } }
        }

        Panel {
            SectionTitle("Cek manual oleh teknisi")
            Text("Bagian ini tidak bisa dibaca lewat kabel. Centang sambil mengecek langsung.", color = C.muted, fontSize = 12.sp)
            s.manualChecks.forEach { item ->
                var done by remember(r) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { done = !done }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(if (done) C.ok else C.panel2).border(1.dp, if (done) C.ok else C.line, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                        if (done) Text("✓", color = C.bg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(item, color = if (done) C.muted else C.text, fontSize = 14.sp)
                }
            }
        }
    }
}

sealed interface FpTest {
    data object Idle : FpTest
    data class Waiting(val secondsLeft: Int) : FpTest
    data object Passed : FpTest
    data object Rejected : FpTest
    data object NoTouch : FpTest
    data object Unsupported : FpTest
    data class Failed(val reason: String) : FpTest
}

/**
 * Guided under-display fingerprint test: the user unlocks the phone with a finger while we watch
 * the accept/reject counters in `dumpsys fingerprint`. Aftermarket panels usually block the sensor.
 */
@Composable
fun FingerprintTest(r: ScanResult) {
    val fp = remember(r) { Components.parseFingerprint(r.raw["fingerprint"].orEmpty()) }
    var st by remember(r) { mutableStateOf<FpTest>(FpTest.Idle) }
    val scope = rememberCoroutineScope()
    if (!fp.present) return
    Panel {
        SectionTitle("👆  Uji sidik jari${if (fp.underDisplay) " di layar" else ""}")
        Text(
            if (fp.underDisplay) "Sensor ada di bawah layar. Layar pengganti murah biasanya membuat sensor ini mati, jadi uji ini membantu memastikan layar asli."
            else "Memastikan sensor sidik jari masih berfungsi.",
            color = C.muted, fontSize = 12.sp,
        )
        val start: () -> Unit = {
            scope.launch {
                runCatching {
                    val base = withContext(Dispatchers.IO) { Adb.fingerprintCounts(r.serial) }
                    if (base == null || fp.enrolled == 0) { st = FpTest.Unsupported; return@launch }
                    for (left in 30 downTo 1) {
                        st = FpTest.Waiting(left)
                        delay(1000)
                        if (left % 2 == 0) {
                            val now = withContext(Dispatchers.IO) { Adb.fingerprintCounts(r.serial) } ?: continue
                            if (now.first > base.first) { st = FpTest.Passed; return@launch }
                            if (now.second > base.second) { st = FpTest.Rejected; return@launch }
                        }
                    }
                    st = FpTest.NoTouch
                }.onFailure { st = FpTest.Failed(Adb.friendlyError(it).second) }
            }
        }
        when (val t = st) {
            FpTest.Idle -> Button(onClick = start, shape = RoundedCornerShape(10.dp)) { Text("Mulai uji sidik jari") }
            is FpTest.Waiting -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = C.accent)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Kunci layar HP (tekan tombol power), lalu buka dengan sidik jari.", color = C.text, fontWeight = FontWeight.SemiBold)
                    Text("Menunggu sentuhan... ${t.secondsLeft} detik", color = C.muted, fontSize = 12.sp)
                }
            }
            FpTest.Passed -> Notice(C.ok, "Sidik jari terbaca dan cocok. Sensor berfungsi${if (fp.underDisplay) ": indikasi kuat layar masih asli" else ""}.", "Indikasi kuat")
            FpTest.Rejected -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Notice(C.warn, "Sensor membaca jari tapi tidak cocok. Sensor hidup; coba lagi dengan jari yang terdaftar.", "Sensor berfungsi, jari tidak dikenali")
                OutlinedButton(onClick = start) { Text("Coba lagi", color = C.text) }
            }
            FpTest.NoTouch -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Notice(C.warn, "Tidak ada sentuhan terbaca dalam 30 detik. Jika sudah mencoba, sensor kemungkinan mati${if (fp.underDisplay) " (sering terjadi pada layar KW)" else ""}.", "Indikasi lemah: bisa juga karena belum dicoba")
                OutlinedButton(onClick = start) { Text("Coba lagi", color = C.text) }
            }
            FpTest.Unsupported -> Notice(C.muted, if (fp.enrolled == 0) "Belum ada sidik jari terdaftar. Daftarkan satu jari di Settings > Security > Fingerprints, lalu scan ulang." else "HP ini tidak melaporkan data uji sidik jari.", "Tidak bisa dicek otomatis")
            is FpTest.Failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Notice(C.bad, "Uji gagal: ${t.reason}", "Koneksi ke HP")
                OutlinedButton(onClick = start) { Text("Coba lagi", color = C.text) }
            }
        }
    }
}

@Composable
fun Notice(color: Color, text: String, detail: String) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.12f)).padding(14.dp)) {
        Text(text, color = color, fontWeight = FontWeight.Medium)
        Text(detail, color = C.muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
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

        FeatureComparison(r)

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

fun FeatureState.color() = when (this) { FeatureState.ADA -> C.ok; FeatureState.HILANG -> C.warn; FeatureState.TIDAK_DISEDIAKAN, FeatureState.TIDAK_TERDETEKSI -> C.muted }

/** Features grouped as: present, not provided by this model (neutral), should exist but missing (amber). */
@Composable
fun FeatureComparison(r: ScanResult) {
    val spec = remember(r) { ModelSpecs.find(r.props["ro.product.model"]) }
    val checks = remember(r) { ModelSpecs.checks(r) }
    val owned = remember(r) { DeviceInfo.features(r.raw["features"].orEmpty()).filter { it.present }.map { it.label } }
    Panel {
        SectionTitle("Fitur HP ini")
        Text(
            spec?.let { "Dibandingkan dengan spesifikasi resmi ${it.name}." } ?: "Spesifikasi resmi model ini belum ada di basis data. Fitur yang tidak terdeteksi tidak dianggap hilang.",
            color = C.muted, fontSize = 12.sp,
        )
        val groups = listOf(
            FeatureState.HILANG to checks.filter { it.state == FeatureState.HILANG },
            FeatureState.ADA to (owned + checks.filter { it.state == FeatureState.ADA }.map { it.label }).distinct().map { FeatureCheck(it, FeatureState.ADA) },
            FeatureState.TIDAK_DISEDIAKAN to checks.filter { it.state == FeatureState.TIDAK_DISEDIAKAN },
            FeatureState.TIDAK_TERDETEKSI to checks.filter { it.state == FeatureState.TIDAK_TERDETEKSI },
        )
        groups.filter { it.second.isNotEmpty() }.forEach { (state, items) ->
            Text(
                when (state) { FeatureState.ADA -> "Ada"; FeatureState.HILANG -> "⚠ Seharusnya ada, tapi tidak terdeteksi"; FeatureState.TIDAK_DISEDIAKAN -> "Tidak tersedia di model ini (normal)"; FeatureState.TIDAK_TERDETEKSI -> "Tidak terdeteksi (belum bisa dinilai)" },
                color = if (state == FeatureState.HILANG) C.warn else C.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
            items.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { fc ->
                        val col = state.color()
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (state == FeatureState.ADA || state == FeatureState.HILANG) col.copy(alpha = 0.12f) else C.panel2).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(when (state) { FeatureState.ADA -> "✓"; FeatureState.HILANG -> "!"; else -> "–" }, color = col, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text(fc.label, color = if (state == FeatureState.ADA || state == FeatureState.HILANG) C.text else C.muted, fontSize = 13.sp)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            items.firstOrNull { it.note.isNotEmpty() }?.let { Text(it.note, color = C.muted, fontSize = 11.sp) }
        }
        spec?.let {
            Text("Spesifikasi resmi: baterai ${it.batteryMah} mAh · kamera utama ${it.mainCameraMp} MP · ${it.rearCameras} kamera belakang · layar ${it.refreshHz} Hz", color = C.muted, fontSize = 12.sp)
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
    val lock = components.firstOrNull { it.name == "Kunci & finansial" }
    val (headline, color) = when {
        lock?.severity == Severity.BAD -> "HP terkunci / bermasalah finansial" to C.bad
        bad > 0 -> "Ada $bad komponen bermasalah" to C.bad
        lock?.severity == Severity.WARN && FinancialLock.hasFinancialRisk(lock) -> "Status finansial perlu diperiksa" to C.warn
        warn > 0 -> "HP normal, $warn hal perlu diperhatikan" to C.warn
        lock?.severity == Severity.UNKNOWN -> "Status finansial belum bisa diverifikasi" to C.muted
        else -> "HP dalam kondisi baik" to C.ok
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.12f)).border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(16.dp)).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Text(if (bad > 0) "✕" else if (warn > 0) "!" else if (color == C.muted) "?" else "✓", color = C.bg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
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
                        if (ch.action.isNotEmpty() && ch.severity != Severity.OK) Text("Tindakan: ${ch.action}", color = C.accent, fontSize = 12.sp, lineHeight = 16.sp)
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
