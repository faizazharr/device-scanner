import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

/** Technician-style originality status of one part. */
/** BERFUNGSI = works and is present, but originality itself cannot be proven over a cable. */
enum class PartStatus(val label: String) { ASLI("Asli"), BERFUNGSI("Berfungsi"), DIGANTI("Diganti"), CURIGA("Mencurigakan"), BELUM("Belum bisa dicek") }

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

private val idDate = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("id"))

object ScreeningReport {
    fun build(r: ScanResult, now: LocalDateTime = LocalDateTime.now()): Screening {
        val today = now.toLocalDate()
        val comps = Components.from(r, today).associateBy { it.name }
        val board = Components.boardDate(r.props)
        val battDate = Components.batteryDate(r)
        val off = BatteryProps.from(r)
        val tradeIn = TradeIn.parse(r.raw["tradein"].orEmpty())
        val knox = r.props["ro.boot.warranty_bit"]

        fun fromComponent(name: String, glyph: String, c: Component?, ok: PartStatus = PartStatus.BERFUNGSI) = when (c?.severity) {
            Severity.OK -> Part(name, glyph, ok, c.summary, c.confidence)
            Severity.WARN, Severity.BAD -> Part(name, glyph, PartStatus.CURIGA, c.summary, c.confidence)
            else -> Part(name, glyph, PartStatus.BELUM, c?.summary ?: "Data tidak tersedia di HP ini.", Confidence.LEMAH)
        }

        val parts = listOf(
            // The board carries its own factory date, so a swapped board looks "intact" too: only a weak hint.
            if (board != null) Part("Mesin & papan utama", "🧩", PartStatus.BERFUNGSI, "Data pabrik terbaca utuh (dirakit ${board.format(idDate)}). Penggantian mesin tidak bisa dipastikan lewat kabel.", Confidence.LEMAH)
            else Part("Mesin & papan utama", "🧩", PartStatus.BELUM, "Tanggal pabrik tidak tersedia di HP ini.", Confidence.LEMAH),
            Components.batteryReplaced(r).let { (rep, why) ->
                when (rep) {
                    true -> Part("Baterai", "🔋", PartStatus.DIGANTI, "$why Berarti sudah pernah diganti.", Confidence.KUAT)
                    false -> Part("Baterai", "🔋", PartStatus.ASLI, "$why Masih bawaan pabrik.", Confidence.KUAT)
                    null -> Part("Baterai", "🔋", PartStatus.BELUM, "$why Cek di Settings > Battery > Battery information.", Confidence.LEMAH)
                }
            },
            fromComponent("Layar", "📱", comps["Layar"], ok = if (Components.parseFingerprint(r.raw["fingerprint"].orEmpty()).underDisplay) PartStatus.ASLI else PartStatus.BERFUNGSI),
            fromComponent("Sensor sidik jari", "👆", comps["Sidik jari"]),
            comps["Kamera"].let { c ->
                if (c?.severity == Severity.BAD) Part("Kamera", "📷", PartStatus.CURIGA, c.summary, c.confidence)
                else Part("Kamera", "📷", PartStatus.BELUM, "${c?.details?.get("Jumlah kamera terdeteksi") ?: "-"} kamera berfungsi. Keaslian lensa tidak bisa dicek lewat kabel, coba foto langsung.", Confidence.LEMAH)
            },
            fromComponent("Sensor (gerak, kompas, cahaya, jarak)", "🧭", comps["Sensor"]),
            fromComponent("Kelengkapan fitur", "✨", comps["Kelengkapan fitur"]),
            when (knox) {
                "0" -> Part("Software / sistem", "⚙️", PartStatus.ASLI, "Software resmi Samsung, belum pernah di-root atau dimodifikasi.", Confidence.PASTI)
                "1" -> Part("Software / sistem", "⚙️", PartStatus.DIGANTI, "Software pernah dimodifikasi (root atau firmware tidak resmi).", Confidence.PASTI)
                else -> Part("Software / sistem", "⚙️", PartStatus.BELUM, "Status software tidak terbaca di HP ini.", Confidence.LEMAH)
            },
        )

        val lock = comps.getValue("Kunci & finansial")
        val security = comps.getValue("Keamanan & pembajakan")
        val replaced = parts.filter { it.status == PartStatus.DIGANTI }
        val suspicious = parts.filter { it.status == PartStatus.CURIGA }
        val (verdict, detail, sev) = when {
            security.severity == Severity.BAD -> Triple("Ditemukan risiko keamanan serius", security.summary, Severity.BAD)
            lock.severity == Severity.BAD -> Triple("HP terkunci / bermasalah finansial", lock.summary, Severity.BAD)
            lock.severity == Severity.WARN && FinancialLock.hasFinancialRisk(lock) ->
                Triple("Status finansial belum sepenuhnya aman", lock.summary, Severity.WARN)
            replaced.isNotEmpty() -> Triple("Ada komponen yang diganti", "Diganti: ${replaced.joinToString { it.name.lowercase() }}.", Severity.WARN)
            suspicious.isNotEmpty() -> Triple("Ada yang mencurigakan", "Perlu dicek teknisi: ${suspicious.joinToString { it.name.lowercase() }}.", Severity.WARN)
            lock.severity == Severity.WARN ->
                Triple("Ada akun/kunci yang perlu dilepas", lock.summary, Severity.WARN)
            // Too little data (e.g. non-Samsung phones) must not read as a clean bill of health.
            parts.count { it.status != PartStatus.BELUM } * 2 < parts.size ->
                Triple("Belum cukup data untuk menilai keaslian", "Sebagian besar bagian tidak bisa dibaca di HP ini. Andalkan cek manual teknisi.", Severity.UNKNOWN)
            lock.severity == Severity.UNKNOWN ->
                Triple("Status finansial belum bisa diverifikasi", lock.summary, Severity.UNKNOWN)
            else -> Triple("Tidak ditemukan komponen yang diganti", "${parts.count { it.status == PartStatus.ASLI }} bagian terindikasi asli dan ${parts.count { it.status == PartStatus.BERFUNGSI }} berfungsi normal. Tidak ada tanda kunci finansial lokal; sisanya perlu dicek manual.", Severity.OK)
        }

        val uptime = r.raw["uptime"]?.trim()?.split(" ")?.firstOrNull()?.toDoubleOrNull()?.toLong()
        val usage = listOf(
            Usage("Umur HP sejak dibuat", board?.let { Components.age(it, today) }, "Tanggal pabrik tidak tersedia. Cek tanggal di dus atau nota pembelian."),
            Usage("Umur baterai", battDate?.let { Components.age(it, today) }, "Tanggal baterai tidak tersedia di HP ini."),
            Usage("Pemakaian pertama baterai", off.firstUsed?.format(idDate), "HP ini tidak menyimpan tanggal pemakaian pertama (fitur Android 14+, tergantung model)."),
            Usage("Siklus pengisian", off.cycleCount?.let { "$it kali" }, "HP ini tidak melaporkan jumlah siklus lewat kabel. Cek di Settings > Battery > Battery information (One UI 7)."),
            Usage("Sisa umur penyimpanan", tradeIn?.storageLifeRemaining?.let { "$it%" }, "Butuh Trade-in Mode Android 16. HP ini belum mendukung."),
            Usage("Kesehatan baterai", (r.battery["mSavedBatteryAsoc"] ?: off.stateOfHealth?.toString())?.let { "$it% dari kapasitas asli" }, "HP ini tidak melaporkan kesehatan baterai. Cek lewat aplikasi Samsung Members > Diagnostik."),
            Usage("Suhu baterai tertinggi", r.battery["mSavedBatteryMaxTemp"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10.0) }, "Riwayat suhu tidak tersedia."),
            Usage("Menyala sejak restart terakhir", uptime?.let { DeviceInfo.uptime(it) }, "Tidak terbaca."),
            Usage("Total lama layar menyala", null, "Android tidak menyimpan total pemakaian sejak HP baru. Perkiraan terbaik adalah umur HP dan umur baterai di atas."),
        )

        val recs = buildList {
            parts.filter { it.status == PartStatus.DIGANTI }.forEach { add("${it.name}: sudah diganti. Tanyakan ke penjual kapan dan di mana diganti, dan pastikan pakai sparepart asli.") }
            parts.filter { it.status == PartStatus.CURIGA }.forEach { add("${it.name}: bawa ke service center resmi untuk dicek.") }
            Components.from(r, today).filter { it.checks.isEmpty() && (it.severity == Severity.WARN || it.severity == Severity.BAD) }
                .forEach { add("${it.name}: ${it.summary}") }
            (lock.checks + security.checks).filter { it.severity == Severity.WARN || it.severity == Severity.BAD }
                .forEach { add("${it.name}: ${it.action.ifEmpty { it.text }}") }
        }.distinct()

        val manual = buildList {
            if (FinancialLock.isSamsung(r)) {
                add("Samsung Download Mode: matikan HP, tahan Vol+ & Vol− lalu colok kabel USB, dan pastikan KG STATUS bertuliskan COMPLETED (bukan Active, Locked, Prenormal, atau Checking).")
            }
            add("Verifikasi bebas blokir server: sambungkan HP ke Wi-Fi tanpa VPN/Private DNS minimal 5 menit, lalu lakukan factory reset dengan Wi-Fi aktif untuk memastikan tidak muncul kunci KME, Zero-Touch, atau leasing.")
            add("Pastikan menu Reset pabrik dan Software update bisa dibuka (tidak dikunci/abu-abu), serta tidak ada aplikasi asing di Settings > Security > Device admin apps & Work profile.")
            add("Tekan *#06# dan cocokkan IMEI dengan dus, lalu cek di imei.kemenperin.go.id.")
            add("Jika memungkinkan, uji dengan kartu SIM dari operator berbeda untuk memastikan bebas kunci operator.")
            add("Periksa bodi: baut, celah layar, dan tutup belakang terangkat (tanda baterai menggembung).")
            add("Coba speaker, mikrofon (rekam suara), dan getar.")
            add("Coba semua kamera, termasuk zoom dan flash.")
            add("Tekan semua tombol dan colok charger untuk cek port.")
            add("Coba layar sentuh di seluruh area dan cek ada bercak atau garis.")
        }

        val model = listOfNotNull(r.props["ro.product.manufacturer"]?.replaceFirstChar { it.uppercase() }, r.props["ro.product.model"]).joinToString(" ").ifBlank { "HP tidak dikenal" }
        return Screening(model, r.props["ro.serialno"] ?: "-", now, verdict, detail, sev, parts, usage, comps.getValue("Baterai"), lock, security, recs, manual)
    }

    // ---------- HTML export ----------

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun html(s: Screening): String {
        val logo = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")?.use { "data:image/png;base64," + Base64.getEncoder().encodeToString(it.readBytes()) }
        fun statusClass(p: PartStatus) = when (p) { PartStatus.ASLI, PartStatus.BERFUNGSI -> "ok"; PartStatus.DIGANTI -> "warn"; PartStatus.CURIGA -> "bad"; PartStatus.BELUM -> "muted" }
        fun sevClass(v: Severity) = when (v) { Severity.OK -> "ok"; Severity.WARN -> "warn"; Severity.BAD -> "bad"; Severity.UNKNOWN -> "muted" }
        return buildString {
            append("""<!DOCTYPE html><html lang="id"><head><meta charset="utf-8"><title>Laporan Screening ${esc(s.model)}</title><style>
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
            append("<div><h1>Laporan Screening HP</h1><div class=\"sub\">${esc(s.model)} · No. seri ${esc(s.serial)} · Dipindai ${s.scannedAt.format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.forLanguageTag("id")))}</div></div></header>")
            append("<p class=\"noprint sub\">Untuk menyimpan sebagai PDF: tekan Cmd+P lalu pilih Simpan sebagai PDF.</p>")
            append("<div class=\"verdict ${sevClass(s.verdictSeverity)}\"><h2 class=\"${sevClass(s.verdictSeverity)}\">${esc(s.verdict)}</h2>${esc(s.verdictDetail)}<div class=\"sub\">Cakupan pemeriksaan: ${s.checkedParts} dari ${s.parts.size} bagian (${s.coveragePercent}%)</div></div>")
            append("<h3>Status keaslian komponen</h3><table><tr><th>Komponen</th><th>Status</th><th>Keterangan</th></tr>")
            s.parts.forEach { p ->
                append("<tr><td>${p.glyph} ${esc(p.name)}</td><td><span class=\"pill ${statusClass(p.status)}\">${p.status.label}</span><div class=\"conf\">${p.confidence.label}</div></td><td>${esc(p.reason)}</td></tr>")
            }
            append("</table><h3>Riwayat pemakaian</h3><table>")
            s.usage.forEach { u -> append("<tr><td>${esc(u.label)}</td><td>${u.value?.let(::esc) ?: "<span class=\"na\">Tidak tersedia: ${esc(u.reason)}</span>"}</td></tr>") }
            append("</table><h3>Keamanan &amp; pembajakan</h3><p class=\"sub\">${esc(s.security.summary)} Bukan antivirus penuh: tanpa root isi file aplikasi tidak bisa dipindai.</p><table>")
            s.security.checks.forEach { c -> append("<tr><td>${esc(c.name)}</td><td><span class=\"pill ${sevClass(c.severity)}\">${c.severity.label()}</span></td><td>${esc(c.text)}${if (c.action.isNotEmpty() && c.severity != Severity.OK) "<br><b>Tindakan:</b> ${esc(c.action)}" else ""}</td></tr>") }
            append("</table><h3>Kunci &amp; finansial</h3><p class=\"sub\">${esc(s.lock.summary)}</p><table>")
            s.lock.checks.forEach { c -> append("<tr><td>${esc(c.name)}</td><td><span class=\"pill ${sevClass(c.severity)}\">${c.severity.label()}</span><div class=\"conf\">${c.confidence.label}</div></td><td>${esc(c.text)}${if (c.action.isNotEmpty() && c.severity != Severity.OK) "<br><b>Tindakan:</b> ${esc(c.action)}" else ""}</td></tr>") }
            append("</table>")
            if (s.recommendations.isNotEmpty()) { append("<h3>Rekomendasi</h3><ul>"); s.recommendations.forEach { append("<li>${esc(it)}</li>") }; append("</ul>") }
            append("<h3>Cek manual oleh teknisi</h3><ul style=\"list-style:none;padding-left:4px\">"); s.manualChecks.forEach { append("<li>☐ ${esc(it)}</li>") }; append("</ul>")
            append("<footer>Dibuat oleh Device Scanner lewat koneksi USB (ADB), tanpa root. Pasti = dari tanda permanen di mesin HP; Indikasi kuat = data sensor/chip/layanan sistem; Indikasi lemah = laporan sistem, sebaiknya dicek langsung. Pendaftaran server jarak jauh (KME, Zero-Touch, database leasing), baterai menggembung, kondisi fisik, dan blokir IMEI tidak bisa dipastikan hanya lewat kabel. Daftar aplikasi penyadap: AssoEchap stalkerware-indicators (CC-BY 4.0).</footer>")
            append("</body></html>")
        }
    }

    /** Writes the report to ~/Documents/Device Scanner and returns the file. */
    fun export(s: Screening, dir: File = File(System.getProperty("user.home"), "Documents/Device Scanner")): File {
        dir.mkdirs()
        val name = "Laporan-${s.model.replace(Regex("[^A-Za-z0-9-]+"), "-")}-${s.scannedAt.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))}.html"
        return File(dir, name).apply { writeText(html(s)) }
    }
}

fun Severity.label() = when (this) { Severity.OK -> "Normal"; Severity.WARN -> "Perhatian"; Severity.BAD -> "Bermasalah"; Severity.UNKNOWN -> "Belum dicek" }
