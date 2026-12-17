import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

/** Technician-style originality status of one part. */
/** BERFUNGSI = works and is present, but originality itself cannot be proven over a cable. */
enum class PartStatus {
    ASLI, BERFUNGSI, DIGANTI, CURIGA, BELUM;

    val label: String get() = when (this) {
        ASLI -> t("Original", "Asli")
        BERFUNGSI -> t("Working", "Berfungsi")
        DIGANTI -> t("Replaced", "Diganti")
        CURIGA -> t("Suspicious", "Mencurigakan")
        BELUM -> t("Not checked", "Belum bisa dicek")
    }
}

data class Part(val name: String, val glyph: String, val status: PartStatus, val reason: String, val confidence: Confidence)

/** A usage/age figure; value null means the phone does not expose it, and [reason] says why / how to check by hand. */
data class Usage(val label: String, val value: String?, val reason: String)

data class Screening(
    val model: String,
    val serial: String,
    val scannedAt: LocalDateTime,
    val verdict: String,
    val verdictDetail: String,
    val verdictSeverity: Severity,
    val parts: List<Part>,
    val usage: List<Usage>,
    val battery: Component,
    val lock: Component,
    val security: Component,
    val recommendations: List<String>,
    val manualChecks: List<String>,
) {
    /** Parts the scan could actually judge, so the verdict is honest about what it did not cover. */
    val checkedParts get() = parts.count { it.status != PartStatus.BELUM }
    val coveragePercent get() = if (parts.isEmpty()) 0 else checkedParts * 100 / parts.size
}

private fun dateFmt() = DateTimeFormatter.ofPattern("d MMMM yyyy", I18n.locale)

object ScreeningReport {
    fun build(r: ScanResult, now: LocalDateTime = LocalDateTime.now()): Screening {
        val today = now.toLocalDate()
        val compList = Components.from(r, today)
        val comps = compList.associateBy { it.id }
        val board = Components.boardDate(r.props)
        val battDate = Components.batteryDate(r)
        val off = BatteryProps.from(r)
        val tradeIn = TradeIn.parse(r.raw["tradein"].orEmpty())
        val knox = r.props["ro.boot.warranty_bit"]
        val fmt = dateFmt()

        fun fromComponent(name: String, glyph: String, c: Component?, ok: PartStatus = PartStatus.BERFUNGSI) = when (c?.severity) {
            Severity.OK -> Part(name, glyph, ok, c.summary, c.confidence)
            Severity.WARN, Severity.BAD -> Part(name, glyph, PartStatus.CURIGA, c.summary, c.confidence)
            else -> Part(name, glyph, PartStatus.BELUM, c?.summary ?: t("Data unavailable on this phone.", "Data tidak tersedia di HP ini."), Confidence.LEMAH)
        }

        val parts = listOf(
            // The board carries its own factory date, so a swapped board looks "intact" too: only a weak hint.
            if (board != null) Part(t("Mainboard & logic board", "Mesin & papan utama"), "🧩", PartStatus.BERFUNGSI, t("Factory data intact (assembled ${board.format(fmt)}). Board swaps cannot be confirmed over USB.", "Data pabrik terbaca utuh (dirakit ${board.format(fmt)}). Penggantian mesin tidak bisa dipastikan lewat kabel."), Confidence.LEMAH)
            else Part(t("Mainboard & logic board", "Mesin & papan utama"), "🧩", PartStatus.BELUM, t("Factory date is unavailable on this phone.", "Tanggal pabrik tidak tersedia di HP ini."), Confidence.LEMAH),
            Components.batteryReplaced(r).let { (rep, why) ->
                val label = t("Battery", "Baterai")
                when (rep) {
                    true -> Part(label, "🔋", PartStatus.DIGANTI, t("$why Likely replaced.", "$why Berarti sudah pernah diganti."), Confidence.KUAT)
                    false -> Part(label, "🔋", PartStatus.ASLI, t("$why Still factory original.", "$why Masih bawaan pabrik."), Confidence.KUAT)
                    null -> Part(label, "🔋", PartStatus.BELUM, t("$why Check Settings > Battery > Battery information.", "$why Cek di Settings > Battery > Battery information."), Confidence.LEMAH)
                }
            },
            fromComponent(t("Display", "Layar"), "📱", comps["screen"], ok = if (Components.parseFingerprint(r.raw["fingerprint"].orEmpty()).underDisplay) PartStatus.ASLI else PartStatus.BERFUNGSI),
            fromComponent(t("Fingerprint sensor", "Sensor sidik jari"), "👆", comps["fingerprint"]),
            comps["camera"].let { c ->
                val label = t("Camera", "Kamera")
                val camCount = c?.details?.get(t("Cameras detected", "Jumlah kamera terdeteksi")) ?: "-"
                if (c?.severity == Severity.BAD) Part(label, "📷", PartStatus.CURIGA, c.summary, c.confidence)
                else Part(label, "📷", PartStatus.BELUM, t("$camCount cameras working. Lens originality cannot be verified over USB; test photos directly.", "$camCount kamera berfungsi. Keaslian lensa tidak bisa dicek lewat kabel, coba foto langsung."), Confidence.LEMAH)
            },
            fromComponent(t("Sensors (accel, compass, light, proximity)", "Sensor (gerak, kompas, cahaya, jarak)"), "🧭", comps["sensors"]),
            fromComponent(t("Feature completeness", "Kelengkapan fitur"), "✨", comps["features"]),
            when (knox) {
                "0" -> Part(t("Software / system", "Software / sistem"), "⚙️", PartStatus.ASLI, t("Official Samsung software, never rooted or modified.", "Software resmi Samsung, belum pernah di-root atau dimodifikasi."), Confidence.PASTI)
                "1" -> Part(t("Software / system", "Software / sistem"), "⚙️", PartStatus.DIGANTI, t("Software was modified (root or unofficial firmware).", "Software pernah dimodifikasi (root atau firmware tidak resmi)."), Confidence.PASTI)
                else -> Part(t("Software / system", "Software / sistem"), "⚙️", PartStatus.BELUM, t("Software status could not be read on this phone.", "Status software tidak terbaca di HP ini."), Confidence.LEMAH)
            },
        )

        val lock = comps.getValue("locks")
        val security = comps.getValue("security")
        val replaced = parts.filter { it.status == PartStatus.DIGANTI }
        val suspicious = parts.filter { it.status == PartStatus.CURIGA }
        val (verdict, detail, sev) = when {
            security.severity == Severity.BAD -> Triple(t("Serious security risk found", "Ditemukan risiko keamanan serius"), security.summary, Severity.BAD)
            lock.severity == Severity.BAD -> Triple(t("Phone locked / financial issue", "HP terkunci / bermasalah finansial"), lock.summary, Severity.BAD)
            lock.severity == Severity.WARN && FinancialLock.hasFinancialRisk(lock) ->
                Triple(t("Financial status is not fully clear", "Status finansial belum sepenuhnya aman"), lock.summary, Severity.WARN)
            replaced.isNotEmpty() -> Triple(t("Replaced component(s) detected", "Ada komponen yang diganti"), "${t("Replaced", "Diganti")}: ${replaced.joinToString { it.name.lowercase() }}.", Severity.WARN)
            suspicious.isNotEmpty() -> Triple(t("Suspicious item(s) found", "Ada yang mencurigakan"), "${t("Needs technician check", "Perlu dicek teknisi")}: ${suspicious.joinToString { it.name.lowercase() }}.", Severity.WARN)
            lock.severity == Severity.WARN ->
                Triple(t("Account/lock needs to be removed", "Ada akun/kunci yang perlu dilepas"), lock.summary, Severity.WARN)
            // Too little data (e.g. non-Samsung phones) must not read as a clean bill of health.
            parts.count { it.status != PartStatus.BELUM } * 2 < parts.size ->
                Triple(t("Not enough data to judge originality", "Belum cukup data untuk menilai keaslian"), t("Most sections could not be read on this phone. Rely on manual inspection.", "Sebagian besar bagian tidak bisa dibaca di HP ini. Andalkan cek manual teknisi."), Severity.UNKNOWN)
            lock.severity == Severity.UNKNOWN ->
                Triple(t("Financial status could not be verified", "Status finansial belum bisa diverifikasi"), lock.summary, Severity.UNKNOWN)
            else -> Triple(
                t("No replaced components detected", "Tidak ditemukan komponen yang diganti"),
                t(
                    "${parts.count { it.status == PartStatus.ASLI }} parts indicated original and ${parts.count { it.status == PartStatus.BERFUNGSI }} working normally. No signs of local financial lock; verify the rest manually.",
                    "${parts.count { it.status == PartStatus.ASLI }} bagian terindikasi asli dan ${parts.count { it.status == PartStatus.BERFUNGSI }} berfungsi normal. Tidak ada tanda kunci finansial lokal; sisanya perlu dicek manual.",
                ),
                Severity.OK,
            )
        }

        val uptime = r.raw["uptime"]?.trim()?.split(" ")?.firstOrNull()?.toDoubleOrNull()?.toLong()
        val usage = listOf(
            Usage(t("Phone age since manufacture", "Umur HP sejak dibuat"), board?.let { Components.age(it, today) }, t("Factory date unavailable. Check the box or receipt.", "Tanggal pabrik tidak tersedia. Cek tanggal di dus atau nota pembelian.")),
            Usage(t("Battery age", "Umur baterai"), battDate?.let { Components.age(it, today) }, t("Battery date is unavailable on this phone.", "Tanggal baterai tidak tersedia di HP ini.")),
            Usage(t("Battery first use", "Pemakaian pertama baterai"), off.firstUsed?.format(fmt), t("This phone does not store a first-use date (Android 14+, model-dependent).", "HP ini tidak menyimpan tanggal pemakaian pertama (fitur Android 14+, tergantung model).")),
            Usage(t("Charge cycles", "Siklus pengisian"), off.cycleCount?.let { "$it ${t("cycles", "kali")}" }, t("This phone does not report cycle count over USB. Check Settings > Battery > Battery information (One UI 7).", "HP ini tidak melaporkan jumlah siklus lewat kabel. Cek di Settings > Battery > Battery information (One UI 7).")),
            Usage(t("Remaining storage life", "Sisa umur penyimpanan"), tradeIn?.storageLifeRemaining?.let { "$it%" }, t("Requires Android 16 Trade-in Mode. Not supported on this phone.", "Butuh Trade-in Mode Android 16. HP ini belum mendukung.")),
            Usage(t("Battery health", "Kesehatan baterai"), (r.battery["mSavedBatteryAsoc"] ?: off.stateOfHealth?.toString())?.let { "$it% ${t("of original capacity", "dari kapasitas asli")}" }, t("This phone does not report battery health. Check via Samsung Members > Diagnostics.", "HP ini tidak melaporkan kesehatan baterai. Cek lewat aplikasi Samsung Members > Diagnostik.")),
            Usage(t("Peak battery temperature", "Suhu baterai tertinggi"), r.battery["mSavedBatteryMaxTemp"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10.0) }, t("Temperature history unavailable.", "Riwayat suhu tidak tersedia.")),
            Usage(t("Uptime since last restart", "Menyala sejak restart terakhir"), uptime?.let { DeviceInfo.uptime(it) }, t("Unreadable.", "Tidak terbaca.")),
            Usage(t("Total screen-on time", "Total lama layar menyala"), null, t("Android does not record lifetime screen-on time. Best estimate is phone age and battery age above.", "Android tidak menyimpan total pemakaian sejak HP baru. Perkiraan terbaik adalah umur HP dan umur baterai di atas.")),
        )

        val recs = buildList {
            parts.filter { it.status == PartStatus.DIGANTI }.forEach { add(t("${it.name}: replaced. Ask the seller when and where it was replaced, and verify genuine parts were used.", "${it.name}: sudah diganti. Tanyakan ke penjual kapan dan di mana diganti, dan pastikan pakai sparepart asli.")) }
            parts.filter { it.status == PartStatus.CURIGA }.forEach { add(t("${it.name}: have it inspected at an authorized service center.", "${it.name}: bawa ke service center resmi untuk dicek.")) }
            compList.filter { it.checks.isEmpty() && (it.severity == Severity.WARN || it.severity == Severity.BAD) }
                .forEach { add("${it.name}: ${it.summary}") }
            (lock.checks + security.checks).filter { it.severity == Severity.WARN || it.severity == Severity.BAD }
                .forEach { add("${it.name}: ${it.action.ifEmpty { it.text }}") }
        }.distinct()

        val manual = buildList {
            if (FinancialLock.isSamsung(r)) {
                add(t("Samsung Download Mode: power off, hold Vol+ & Vol− while plugging in USB, and confirm KG STATUS reads COMPLETED (not Active, Locked, Prenormal, or Checking).", "Samsung Download Mode: matikan HP, tahan Vol+ & Vol− lalu colok kabel USB, dan pastikan KG STATUS bertuliskan COMPLETED (bukan Active, Locked, Prenormal, atau Checking)."))
            }
            add(t("Server-side lock check: connect to Wi-Fi without VPN/Private DNS for at least 5 minutes, then run a factory reset with Wi-Fi enabled to ensure no KME, Zero-Touch, or lender lock appears.", "Verifikasi bebas blokir server: sambungkan HP ke Wi-Fi tanpa VPN/Private DNS minimal 5 menit, lalu lakukan factory reset dengan Wi-Fi aktif untuk memastikan tidak muncul kunci KME, Zero-Touch, atau leasing."))
            add(t("Confirm Factory reset and Software update menus can be opened (not greyed out/blocked), and no unfamiliar apps appear in Settings > Security > Device admin apps & Work profile.", "Pastikan menu Reset pabrik dan Software update bisa dibuka (tidak dikunci/abu-abu), serta tidak ada aplikasi asing di Settings > Security > Device admin apps & Work profile."))
            add(t("Dial *#06# and match the IMEI with the box; verify against your country's blocklist (Indonesia: imei.kemenperin.go.id).", "Tekan *#06# dan cocokkan IMEI dengan dus, lalu cek di imei.kemenperin.go.id."))
            add(t("If possible, test with a SIM card from a different carrier to confirm no carrier lock.", "Jika memungkinkan, uji dengan kartu SIM dari operator berbeda untuk memastikan bebas kunci operator."))
            add(t("Inspect body: screws, screen gaps, and lifted back cover (sign of a swollen battery).", "Periksa bodi: baut, celah layar, dan tutup belakang terangkat (tanda baterai menggembung)."))
            add(t("Test speakers, microphone (voice recording), and vibration.", "Coba speaker, mikrofon (rekam suara), dan getar."))
            add(t("Test every camera, including zoom and flash.", "Coba semua kamera, termasuk zoom dan flash."))
            add(t("Press all physical buttons and plug in a charger to verify the port.", "Tekan semua tombol dan colok charger untuk cek port."))
            add(t("Test touch across the entire screen and inspect for spots, burn-in, or lines.", "Coba layar sentuh di seluruh area dan cek ada bercak atau garis."))
        }

        val model = listOfNotNull(r.props["ro.product.manufacturer"]?.replaceFirstChar { it.uppercase() }, r.props["ro.product.model"]).joinToString(" ").ifBlank { t("Unknown phone", "HP tidak dikenal") }
        return Screening(model, r.props["ro.serialno"] ?: "-", now, verdict, detail, sev, parts, usage, comps.getValue("battery"), lock, security, recs, manual)
    }

    // ---------- HTML export ----------

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun html(s: Screening): String {
        val logo = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")?.use { "data:image/png;base64," + Base64.getEncoder().encodeToString(it.readBytes()) }
        fun statusClass(p: PartStatus) = when (p) { PartStatus.ASLI, PartStatus.BERFUNGSI -> "ok"; PartStatus.DIGANTI -> "warn"; PartStatus.CURIGA -> "bad"; PartStatus.BELUM -> "muted" }
        fun sevClass(v: Severity) = when (v) { Severity.OK -> "ok"; Severity.WARN -> "warn"; Severity.BAD -> "bad"; Severity.UNKNOWN -> "muted" }
        val title = t("Screening Report", "Laporan Screening")
        val actionLabel = t("Action:", "Tindakan:")
        return buildString {
            append("""<!DOCTYPE html><html lang="${I18n.current.code}"><head><meta charset="utf-8"><title>${esc(title)} ${esc(s.model)}</title><style>
                body{font-family:-apple-system,"Segoe UI",Roboto,sans-serif;color:#1b2430;max-width:820px;margin:32px auto;padding:0 24px;line-height:1.45}
                header{display:flex;align-items:center;gap:14px;border-bottom:2px solid #e3e8ef;padding-bottom:14px}
                header img{width:52px;height:52px} h1{font-size:22px;margin:0} .sub{color:#6b7685;font-size:13px}
                .verdict{margin:22px 0;padding:18px 20px;border-radius:14px;border:1px solid}
                .verdict h2{margin:0 0 4px;font-size:21px} .ok{color:#127a4a} .warn{color:#a36500} .bad{color:#c0392b} .muted{color:#6b7685}
                .verdict.ok{background:#e9f8f0;border-color:#9fdcbc} .verdict.warn{background:#fff6e5;border-color:#f3cf86} .verdict.bad{background:#fdecea;border-color:#f1a59d} .verdict.muted{background:#f2f4f7;border-color:#d0d7de}
                h3{font-size:16px;margin:26px 0 10px} table{width:100%;border-collapse:collapse;font-size:14px}
                td,th{padding:9px 10px;border-bottom:1px solid #e3e8ef;text-align:left;vertical-align:top} th{color:#6b7685;font-weight:600;font-size:12px}
                .pill{display:inline-block;padding:2px 10px;border-radius:99px;font-size:12px;font-weight:600;border:1px solid currentColor;white-space:nowrap}
                .conf{color:#6b7685;font-size:11px} .na{color:#6b7685;font-style:italic}
                ul{padding-left:20px} li{margin:4px 0} footer{margin-top:30px;color:#6b7685;font-size:11px;border-top:1px solid #e3e8ef;padding-top:10px}
                @media print{body{margin:0}.noprint{display:none}}
                </style></head><body>""")
            append("<header>")
            logo?.let { append("<img src=\"$it\" alt=\"\">") }
            append("<div><h1>${esc(t("Phone Screening Report", "Laporan Screening HP"))}</h1><div class=\"sub\">${esc(s.model)} · ${esc(t("Serial no.", "No. seri"))} ${esc(s.serial)} · ${esc(t("Scanned", "Dipindai"))} ${s.scannedAt.format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", I18n.locale))}</div></div></header>")
            append("<p class=\"noprint sub\">${esc(t("To save as PDF: press Cmd+P and choose Save as PDF.", "Untuk menyimpan sebagai PDF: tekan Cmd+P lalu pilih Simpan sebagai PDF."))}</p>")
            append("<div class=\"verdict ${sevClass(s.verdictSeverity)}\"><h2 class=\"${sevClass(s.verdictSeverity)}\">${esc(s.verdict)}</h2>${esc(s.verdictDetail)}<div class=\"sub\">${esc(t("Inspection coverage: ${s.checkedParts} of ${s.parts.size} parts (${s.coveragePercent}%)", "Cakupan pemeriksaan: ${s.checkedParts} dari ${s.parts.size} bagian (${s.coveragePercent}%)"))}</div></div>")
            append("<h3>${esc(t("Component originality", "Status keaslian komponen"))}</h3><table><tr><th>${esc(t("Component", "Komponen"))}</th><th>Status</th><th>${esc(t("Details", "Keterangan"))}</th></tr>")
            s.parts.forEach { p ->
                append("<tr><td>${p.glyph} ${esc(p.name)}</td><td><span class=\"pill ${statusClass(p.status)}\">${p.status.label}</span><div class=\"conf\">${p.confidence.label}</div></td><td>${esc(p.reason)}</td></tr>")
            }
            append("</table><h3>${esc(t("Usage history", "Riwayat pemakaian"))}</h3><table>")
            s.usage.forEach { u -> append("<tr><td>${esc(u.label)}</td><td>${u.value?.let(::esc) ?: "<span class=\"na\">${esc(t("Unavailable", "Tidak tersedia"))}: ${esc(u.reason)}</span>"}</td></tr>") }
            append("</table><h3>${esc(t("Locks & finance", "Kunci & finansial"))}</h3><p class=\"sub\">${esc(s.lock.summary)}</p><table>")
            s.lock.checks.forEach { c -> append("<tr><td>${esc(c.name)}</td><td><span class=\"pill ${sevClass(c.severity)}\">${c.severity.label()}</span><div class=\"conf\">${c.confidence.label}</div></td><td>${esc(c.text)}${if (c.action.isNotEmpty() && c.severity != Severity.OK) "<br><b>$actionLabel</b> ${esc(c.action)}" else ""}</td></tr>") }
            append("</table><h3>${esc(t("Security & hijacking", "Keamanan & pembajakan"))}</h3><p class=\"sub\">${esc(s.security.summary)} ${esc(t("Not a full antivirus: without root, APK file contents cannot be scanned.", "Bukan antivirus penuh: tanpa root isi file aplikasi tidak bisa dipindai."))}</p><table>")
            s.security.checks.forEach { c -> append("<tr><td>${esc(c.name)}</td><td><span class=\"pill ${sevClass(c.severity)}\">${c.severity.label()}</span></td><td>${esc(c.text)}${if (c.action.isNotEmpty() && c.severity != Severity.OK) "<br><b>$actionLabel</b> ${esc(c.action)}" else ""}</td></tr>") }
            append("</table>")
            if (s.recommendations.isNotEmpty()) { append("<h3>${esc(t("Recommendations", "Rekomendasi"))}</h3><ul>"); s.recommendations.forEach { append("<li>${esc(it)}</li>") }; append("</ul>") }
            append("<h3>${esc(t("Manual technician checklist", "Cek manual oleh teknisi"))}</h3><ul style=\"list-style:none;padding-left:4px\">"); s.manualChecks.forEach { append("<li>☐ ${esc(it)}</li>") }; append("</ul>")
            append("<footer>${esc(t("Generated by Device Scanner over USB (ADB), without root. Certain = permanent device fuse/authoritative flag; Strong indication = sensor/chip/system-service data; Weak indication = system-reported value, verify manually. Remote server enrollment (KME, Zero-Touch, lender databases), swollen batteries, physical condition, and IMEI blocklists cannot be verified over USB alone. Stalkerware list: AssoEchap stalkerware-indicators (CC-BY 4.0).", "Dibuat oleh Device Scanner lewat koneksi USB (ADB), tanpa root. Pasti = dari tanda permanen di mesin HP; Indikasi kuat = data sensor/chip/layanan sistem; Indikasi lemah = laporan sistem, sebaiknya dicek langsung. Pendaftaran server jarak jauh (KME, Zero-Touch, database leasing), baterai menggembung, kondisi fisik, dan blokir IMEI tidak bisa dipastikan hanya lewat kabel. Daftar aplikasi penyadap: AssoEchap stalkerware-indicators (CC-BY 4.0)."))}</footer>")
            append("</body></html>")
        }
    }

    /** Writes the report to ~/Documents/Device Scanner and returns the file. */
    fun export(s: Screening, dir: File = File(System.getProperty("user.home"), "Documents/Device Scanner")): File {
        dir.mkdirs()
        val prefix = t("Report", "Laporan")
        val name = "$prefix-${s.model.replace(Regex("[^A-Za-z0-9-]+"), "-")}-${s.scannedAt.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))}.html"
        return File(dir, name).apply { writeText(html(s)) }
    }
}

fun Severity.label() = when (this) {
    Severity.OK -> t("Normal", "Normal")
    Severity.WARN -> t("Attention", "Perhatian")
    Severity.BAD -> t("Problem", "Bermasalah")
    Severity.UNKNOWN -> t("Not checked", "Belum dicek")
}
