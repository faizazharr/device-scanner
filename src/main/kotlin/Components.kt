import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Declared order = how bad; UNKNOWN sits between OK and WARN so "not checked" never hides a real problem. */
enum class Severity { OK, UNKNOWN, WARN, BAD }

/** How sure the reading is: a hard fuse/flag, a strong hint, or a self-reported value that is easy to fake. */
enum class Confidence(val label: String) { PASTI("Pasti"), KUAT("Indikasi kuat"), LEMAH("Indikasi lemah") }

/** One part of the phone, explained for a non-technical user, with technical details behind it. */
data class Component(
    val name: String,
    val glyph: String,
    val severity: Severity,
    val summary: String,
    val confidence: Confidence,
    val details: Map<String, String>,
    /** Sub-checks shown as a checklist (used by the lock/finance card). */
    val checks: List<Check> = emptyList(),
)

data class Check(val name: String, val severity: Severity, val text: String, val confidence: Confidence, val action: String = "")

// android.os.BatteryManager constants, as printed by dumpsys battery.
val statusLabel = mapOf("1" to "Tidak diketahui", "2" to "Mengisi daya", "3" to "Tidak mengisi", "4" to "Tidak mengisi", "5" to "Penuh")
val healthLabel = mapOf("1" to "Tidak diketahui", "2" to "Baik", "3" to "Terlalu panas", "4" to "Mati", "5" to "Tegangan berlebih", "6" to "Gagal", "7" to "Terlalu dingin")

private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.forLanguageTag("id"))

object Components {
    fun from(r: ScanResult, today: LocalDate = LocalDate.now()) = listOf(
        locks(r), Security.component(r), battery(r), screen(r), fingerprint(r), camera(r), features(r), sensors(r), storage(r), network(r), wireless(r), security(r, today),
    )

    /** Mainboard factory date: Samsung writes the RF calibration date at the factory. */
    fun boardDate(props: Map<String, String>) = parseDate(props["ril.rfcal_date"])

    fun parseDate(s: String?): LocalDate? {
        val digits = s?.filter { it.isDigit() } ?: return null
        if (digits.length != 8) return null
        return runCatching { LocalDate.of(digits.take(4).toInt(), digits.substring(4, 6).toInt(), digits.takeLast(2).toInt()) }.getOrNull()
    }

    fun age(from: LocalDate, today: LocalDate): String {
        val p = Period.between(from, today)
        return if (p.years > 0) "${p.years} tahun ${p.months} bulan" else "${p.months} bulan"
    }

    // ---------- Locks & finance ----------

    /** Apps used by lenders/companies to lock phones remotely. Presence alone is a hint, not proof. */
    private val lockApps = mapOf(
        "com.google.android.devicelockcontroller" to "Device Lock (kunci kredit Google)",
        "com.google.android.apps.work.clouddpc" to "Android Device Policy (MDM)",
    )

    /** Find My Device (Google), Find My Mobile and the Knox Guard client (Samsung) are normal device admins; KG state is checked separately. */
    private val benignAdmins = setOf("com.google.android.gms", "com.samsung.android.fmm", "com.samsung.android.kgclient")

    fun locks(r: ScanResult): Component {
        val p = r.props
        val checks = mutableListOf<Check>()

        // Samsung Knox Guard: the remote-lock system Samsung Finance+ and leasing partners use.
        val kg = p["knox.kg.state"]
        checks += when (kg?.lowercase()) {
            "completed" -> Check("Knox Guard (kredit Samsung)", Severity.OK, "Tidak terikat cicilan Samsung, atau cicilannya sudah dilepas.", Confidence.KUAT)
            "prenormal" -> Check("Knox Guard (kredit Samsung)", Severity.OK, "Tidak terdaftar program kredit Samsung.", Confidence.LEMAH)
            "active" -> Check("Knox Guard (kredit Samsung)", Severity.BAD, "HP masih terdaftar cicilan aktif. Bisa dikunci jarak jauh oleh leasing jika cicilan macet.", Confidence.KUAT)
            "locked" -> Check("Knox Guard (kredit Samsung)", Severity.BAD, "HP sedang dikunci oleh leasing/pemberi kredit.", Confidence.PASTI)
            "checking" -> Check("Knox Guard (kredit Samsung)", Severity.WARN, "Status kredit belum terverifikasi. Sambungkan HP ke internet lalu scan ulang.", Confidence.LEMAH)
            null, "" -> Check("Knox Guard (kredit Samsung)", Severity.UNKNOWN, "Tidak tersedia di HP ini.", Confidence.LEMAH)
            else -> Check("Knox Guard (kredit Samsung)", Severity.WARN, "Status tidak biasa ($kg). Tanyakan riwayat kredit ke penjual.", Confidence.LEMAH)
        }

        // Device owner / admins: how MDM and lender apps take control of a phone.
        val dp = r.raw["device_policy"].orEmpty()
        val owner = Regex("Device Owner:\\s*\\n?\\s*admin=ComponentInfo\\{([^/}]+)").find(dp)?.groupValues?.get(1)
        // Admin entries look like "    com.pkg/.Receiver:"; the section ends at the next 2-space heading.
        val adminSection = dp.substringAfter("Enabled Device Admins", "").let { it.substring(0, Regex("\n  \\S").find(it)?.range?.first ?: it.length) }
        val admins = Regex("^\\s+([\\w.]+)/[\\w.$]+:\\s*$", RegexOption.MULTILINE).findAll(adminSection)
            .map { it.groupValues[1] }.filter { it !in benignAdmins }.toSet()
        checks += when {
            owner != null -> Check("Pengelola perangkat", Severity.BAD, "HP dikendalikan aplikasi $owner. Bisa dikunci atau dihapus jarak jauh.", Confidence.PASTI)
            admins.isNotEmpty() -> Check("Pengelola perangkat", Severity.WARN, "Ada aplikasi dengan izin admin: ${admins.joinToString()}. Pastikan bukan aplikasi kredit.", Confidence.KUAT)
            else -> Check("Pengelola perangkat", Severity.OK, "Tidak ada aplikasi perusahaan atau leasing yang mengendalikan HP.", Confidence.PASTI)
        }

        val pkgs = r.raw["packages"].orEmpty().lines().map { it.removePrefix("package:").trim() }.toSet()
        val found = lockApps.filterKeys { it in pkgs }.values
        if (found.isNotEmpty()) checks += Check("Aplikasi pengunci", Severity.WARN, "Terpasang: ${found.joinToString()}. Biasa dipakai untuk HP cicilan.", Confidence.LEMAH)

        // FRP / reactivation lock: phone stays tied to the owner's account after a factory reset.
        val types = Regex("type=([\\w.]+)").findAll(r.raw["accounts"].orEmpty()).map { it.groupValues[1] }.toList()
        val google = types.count { it == "com.google" }
        val samsung = types.count { it == "com.osp.app.signin" }
        checks += if (google + samsung > 0) Check(
            "Akun pemilik (FRP)", Severity.WARN,
            listOfNotNull("$google akun Google".takeIf { google > 0 }, "akun Samsung".takeIf { samsung > 0 }).joinToString(" dan ") +
                " masih login. Saat jual-beli, pemilik harus logout dulu, kalau tidak HP terkunci setelah direset.",
            Confidence.PASTI,
        ) else Check("Akun pemilik (FRP)", Severity.OK, "Tidak ada akun Google atau Samsung yang login. Aman untuk direset.", Confidence.PASTI)

        val sim = p["gsm.sim.state"].orEmpty()
        checks += when {
            sim.contains("NETWORK_LOCKED") || sim.contains("PERSO_LOCKED") -> Check("Kunci operator", Severity.BAD, "HP terkunci ke satu operator. SIM lain tidak bisa dipakai.", Confidence.PASTI)
            sim.contains("LOADED") || sim.contains("READY") -> Check("Kunci operator", Severity.OK, "SIM yang terpasang terbaca normal, HP tidak terkunci operator.", Confidence.KUAT)
            else -> Check("Kunci operator", Severity.UNKNOWN, "Pasang SIM untuk mengecek apakah HP terkunci operator.", Confidence.LEMAH)
        }

        TradeIn.parse(r.raw["tradein"].orEmpty())?.frpLocked?.let { frp ->
            checks += if (frp) Check("FRP (Trade-in Mode)", Severity.WARN, "Android melaporkan kunci akun (FRP) masih aktif. HP akan minta akun pemilik lama setelah reset.", Confidence.PASTI, "Minta pemilik lama logout dari akun Google dan Samsung.")
            else Check("FRP (Trade-in Mode)", Severity.OK, "Android melaporkan kunci akun (FRP) tidak aktif.", Confidence.PASTI)
        }
        checks += Check("Blokir IMEI (Kemenperin)", Severity.UNKNOWN, "Tidak bisa dicek lewat kabel. Tekan *#06# di HP, lalu cek IMEI di imei.kemenperin.go.id.", Confidence.LEMAH)

        val worst = checks.maxOf { it.severity }.takeIf { it != Severity.UNKNOWN } ?: Severity.OK
        val summary = when (worst) {
            Severity.BAD -> checks.first { it.severity == Severity.BAD }.text
            Severity.WARN -> "Tidak ada blokir aktif, tapi ada yang perlu diselesaikan sebelum jual-beli."
            else -> "Tidak ada tanda HP kredit, dikunci leasing, atau dikendalikan pihak lain."
        }
        val conf = checks.filter { it.severity == worst }.minOfOrNull { it.confidence.ordinal }?.let { Confidence.entries[it] } ?: Confidence.LEMAH
        return Component(
            "Kunci & finansial", "🔒", worst, summary, conf,
            linkedMapOf(
                "knox.kg.state" to (kg ?: "-"),
                "ro.boot.kg" to (p["ro.boot.kg"] ?: "-"),
                "Device owner" to (owner ?: "tidak ada"),
                "Device admin" to (admins.joinToString().ifBlank { "tidak ada" }),
                "Kunci layar" to if (p["sys.locksecured"] == "true") "Aktif" else "Tidak",
            ),
            checks,
        )
    }

    // ---------- Battery ----------

    /** Battery manufacture date: Android 14 official API first, Samsung's LLB CAL as fallback. */
    fun batteryDate(r: ScanResult): LocalDate? = BatteryProps.from(r).manufactured ?: parseDate(r.battery["LLB CAL"])

    /**
     * Was the battery replaced? true/false/null (unknown) plus the evidence.
     * Order of trust: official part status, then battery date vs mainboard date, then first-use date.
     */
    fun batteryReplaced(r: ScanResult): Pair<Boolean?, String> {
        val off = BatteryProps.from(r)
        val board = boardDate(r.props) ?: return (if (off.partStatus == 2) true else if (off.partStatus == 1) false else null) to "Tanggal pabrik HP tidak tersedia."
        if (off.partStatus == 2) return true to "Sistem Android menandai baterai sebagai pengganti."
        val battDate = batteryDate(r)
        if (battDate != null && kotlin.math.abs(battDate.toEpochDay() - board.toEpochDay()) > 120)
            return true to "Baterai dibuat ${battDate.format(monthYear)}, jauh dari tanggal mesin (${board.format(monthYear)})."
        // A first-use date long after the phone was made is another sign (a new battery is "first used" when fitted).
        if (off.firstUsed != null && off.firstUsed.toEpochDay() - board.toEpochDay() > 365)
            return true to "Baterai baru mulai dipakai ${off.firstUsed.format(monthYear)}, lebih dari setahun setelah HP dibuat."
        if (off.partStatus == 1 || battDate != null) return false to "Tanggal baterai cocok dengan tanggal mesin (${(battDate ?: board).format(monthYear)})."
        return null to "Tanggal baterai tidak tersedia di HP ini."
    }

    fun battery(r: ScanResult): Component {
        val b = r.battery
        val off = BatteryProps.from(r)
        val asoc = b["mSavedBatteryAsoc"]?.toIntOrNull() ?: off.stateOfHealth
        val health = b["health"]
        val maxTemp = b["mSavedBatteryMaxTemp"]?.toIntOrNull()
        val battDate = batteryDate(r)
        val board = boardDate(r.props)
        val replaced = batteryReplaced(r).first

        val problems = buildList {
            if (health != null && health != "2") add(Severity.BAD to "Sistem melaporkan baterai bermasalah (${healthLabel[health] ?: health}). Sebaiknya ganti baterai.")
            if (asoc != null && asoc < 70) add(Severity.BAD to "Baterai sudah aus berat, tersisa $asoc% dari kapasitas aslinya. Cepat habis, sebaiknya diganti.")
            else if (asoc != null && asoc < 80) add(Severity.WARN to "Baterai mulai aus, tersisa $asoc% dari kapasitas aslinya. Masih bisa dipakai, tapi lebih cepat habis.")
            if (replaced == true) add(Severity.WARN to "Baterai sudah pernah diganti (bukan bawaan pabrik). Pastikan penggantinya baterai asli Samsung.")
            if (maxTemp != null && maxTemp >= 600) add(Severity.WARN to "Baterai pernah sangat panas (${maxTemp / 10} °C). Panas berlebih mempercepat kerusakan.")
        }
        val worst = problems.maxByOrNull { it.first.ordinal }
        val summary = worst?.second ?: buildString {
            append(if (replaced == false) "Baterai masih bawaan pabrik" else "Baterai")
            append(if (asoc != null) " dan sehat, tersisa $asoc% dari kapasitas aslinya." else " dalam kondisi baik.")
        }
        val confidence = when {
            worst != null && worst.first == Severity.BAD -> Confidence.KUAT
            replaced != null || asoc != null -> Confidence.KUAT
            else -> Confidence.LEMAH
        }
        return Component(
            "Baterai", "🔋", worst?.first ?: Severity.OK, summary, confidence,
            linkedMapOf(
                "Level sekarang" to (b["level"]?.let { "$it%" } ?: "-"),
                "Status" to (b["status"]?.let { statusLabel[it] ?: it } ?: "-"),
                "Kondisi (sistem)" to (health?.let { healthLabel[it] ?: it } ?: "-"),
                "Kapasitas tersisa (ASOC)" to (asoc?.let { "$it%" } ?: "tidak tersedia"),
                "Kesehatan BSOH" to (b["mSavedBatteryBsoh"]?.let { "$it%" } ?: "-"),
                "Estimasi kapasitas penuh" to (r.estimatedCapacityMah?.let { "± $it mAh" } ?: "-"),
                "Suhu sekarang" to (b["temperature"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10.0) } ?: "-"),
                "Suhu tertinggi tercatat" to (maxTemp?.let { "%.1f °C".format(it / 10.0) } ?: "-"),
                "Tegangan" to (b["voltage"]?.let { "$it mV" } ?: "-"),
                "Tanggal produksi baterai" to (battDate?.format(monthYear) ?: "-"),
                "Tanggal produksi mesin HP" to (board?.format(monthYear) ?: "-"),
                "Pemakaian pertama baterai" to (off.firstUsed?.format(monthYear) ?: "tidak tersedia"),
                "Siklus pengisian" to (off.cycleCount?.toString() ?: "tidak tersedia"),
                "Data baterai resmi Android" to if (off.anyAvailable) "tersedia" else "tidak disediakan HP ini",
                "Catatan" to "Baterai menggembung atau bocor cairan tidak bisa dideteksi lewat kabel. Cek fisik: bodi belakang terangkat, layar terdorong, atau bau kimia.",
            ),
        )
    }

    // ---------- Screen ----------

    data class Fingerprint(val present: Boolean, val underDisplay: Boolean, val enrolled: Int, val halDeaths: Int, val sensorId: String?)

    fun parseFingerprint(out: String) = Fingerprint(
        present = out.contains("sensorId") || out.contains("\"service\""),
        underDisplay = out.contains("\"isUdfps\":true"),
        enrolled = Regex("\"count\":(\\d+)").find(out)?.groupValues?.get(1)?.toInt() ?: 0,
        halDeaths = Regex("HAL deaths since last reboot: (\\d+)").find(out)?.groupValues?.get(1)?.toInt() ?: 0,
        sensorId = Regex("Product ID : (\\w+)").find(out)?.groupValues?.get(1),
    )

    fun maxRefreshRate(display: String) = Regex("fps=([\\d.]+)").findAll(display).mapNotNull { it.groupValues[1].toDoubleOrNull() }.maxOrNull()?.let { Math.round(it).toInt() }

    fun screen(r: ScanResult): Component {
        val fp = parseFingerprint(r.raw["fingerprint"].orEmpty())
        val display = r.raw["display"].orEmpty()
        val hz = maxRefreshRate(display)
        val size = Regex("Physical size: (\\S+)").find(r.raw["wmsize"].orEmpty())?.groupValues?.get(1)
        val nits = Regex("mMaxLuminance=([\\d.]+)").find(display)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt()
        val details = linkedMapOf(
            "Resolusi" to (size ?: "-"),
            "Refresh rate maksimal" to (hz?.let { "$it Hz" } ?: "-"),
            "Kecerahan maksimal (HDR)" to (nits?.let { "$it nits" } ?: "-"),
            "Sidik jari di dalam layar" to if (fp.underDisplay) "Ya" else "Tidak",
        )
        val spec = ModelSpecs.find(r.props["ro.product.model"])
        details["Refresh rate resmi"] = spec?.let { "${it.refreshHz} Hz" } ?: "belum ada di basis data"
        // Cheap replacement panels often run at 60 Hz only.
        if (spec != null && hz != null && hz < spec.refreshHz - 5)
            return Component("Layar", "📱", Severity.WARN, "Layar hanya $hz Hz, padahal ${spec.name} aslinya ${spec.refreshHz} Hz. Layar pengganti murah sering seperti ini.", Confidence.KUAT, details)
        // Samsung's under-display fingerprint only works through the original OLED panel; aftermarket screens break it.
        val (sev, conf, text) = when {
            fp.underDisplay && fp.enrolled > 0 && fp.halDeaths == 0 ->
                Triple(Severity.OK, Confidence.KUAT, "Layar kemungkinan besar asli: sidik jari di dalam layar berfungsi normal${hz?.let { " dan mendukung $it Hz" } ?: ""}.")
            fp.underDisplay && fp.halDeaths > 0 ->
                Triple(Severity.WARN, Confidence.KUAT, "Sensor sidik jari di layar sering error. Bisa tanda layar pernah diganti dengan yang tidak asli.")
            fp.underDisplay ->
                Triple(Severity.UNKNOWN, Confidence.LEMAH, "Belum bisa dipastikan. Daftarkan satu sidik jari di HP, lalu scan ulang untuk memastikan layar asli.")
            else ->
                Triple(Severity.UNKNOWN, Confidence.LEMAH, "Layar menyala dan terbaca sistem${hz?.let { " ($it Hz)" } ?: ""}. Keaslian belum bisa dipastikan otomatis untuk model ini.")
        }
        return Component("Layar", "📱", sev, text, conf, details)
    }

    fun fingerprint(r: ScanResult): Component {
        val fp = parseFingerprint(r.raw["fingerprint"].orEmpty())
        val details = linkedMapOf(
            "Jenis" to when { fp.underDisplay -> "Di dalam layar"; fp.present -> "Tombol/samping"; else -> "-" },
            "Sidik jari terdaftar" to fp.enrolled.toString(),
            "Error sensor sejak nyala" to fp.halDeaths.toString(),
            "ID sensor" to (fp.sensorId ?: "-"),
        )
        return when {
            !fp.present -> Component("Sidik jari", "👆", Severity.UNKNOWN, "Sensor sidik jari tidak terdeteksi. Jika model ini seharusnya punya, sensor mungkin rusak.", Confidence.LEMAH, details)
            fp.halDeaths > 0 -> Component("Sidik jari", "👆", Severity.WARN, "Sensor sidik jari terdeteksi tapi pernah error. Coba buka kunci beberapa kali.", Confidence.KUAT, details)
            fp.enrolled > 0 -> Component("Sidik jari", "👆", Severity.OK, "Sensor sidik jari berfungsi dan sudah dipakai untuk membuka kunci.", Confidence.KUAT, details)
            else -> Component("Sidik jari", "👆", Severity.UNKNOWN, "Sensor terdeteksi, tapi belum ada sidik jari terdaftar untuk menguji.", Confidence.LEMAH, details)
        }
    }

    // ---------- Camera ----------

    fun camera(r: ScanResult): Component {
        val out = r.raw["camera"].orEmpty()
        val n = Regex("Number of camera devices: (\\d+)").find(out)?.groupValues?.get(1)?.toInt()
        val details = linkedMapOf("Jumlah kamera terdeteksi" to (n?.toString() ?: "-"), "Catatan" to "Kualitas foto, fokus, dan debu di lensa tetap perlu dicoba langsung.")
        return when {
            n == null -> Component("Kamera", "📷", Severity.UNKNOWN, "Data kamera tidak bisa dibaca.", Confidence.LEMAH, details)
            n == 0 -> Component("Kamera", "📷", Severity.BAD, "Tidak ada kamera yang terdeteksi. Kamera kemungkinan rusak atau kabelnya lepas.", Confidence.KUAT, details)
            else -> Component("Kamera", "📷", Severity.OK, "$n kamera terdeteksi dan dikenali sistem.", Confidence.LEMAH, details)
        }
    }

    // ---------- Features vs official spec ----------

    fun features(r: ScanResult): Component {
        val spec = ModelSpecs.find(r.props["ro.product.model"])
        val checks = ModelSpecs.checks(r)
        val details = checks.associate { it.label to it.state.label } + ("Model resmi" to (spec?.name ?: "belum ada di basis data"))
        val missing = checks.filter { it.state == FeatureState.HILANG }
        return when {
            missing.isNotEmpty() -> Component("Kelengkapan fitur", "✨", Severity.WARN, "Seharusnya ada tapi tidak terdeteksi: ${missing.joinToString { it.label }}. Bisa rusak atau komponennya diganti.", Confidence.KUAT, details)
            spec == null -> Component("Kelengkapan fitur", "✨", Severity.UNKNOWN, "Spesifikasi resmi model ini belum ada di basis data, jadi fitur yang tidak terdeteksi belum bisa dinilai.", Confidence.LEMAH, details)
            else -> {
                val notProvided = checks.filter { it.state == FeatureState.TIDAK_DISEDIAKAN }
                Component("Kelengkapan fitur", "✨", Severity.OK,
                    "Semua fitur bawaan ${spec.name} lengkap." + if (notProvided.isNotEmpty()) " ${notProvided.joinToString { it.label }} memang tidak disediakan di model ini." else "",
                    Confidence.KUAT, details)
            }
        }
    }

    // ---------- Sensors ----------

    data class Sensor(val name: String, val vendor: String, val type: String)

    fun parseSensors(out: String) = Regex("""^0x[0-9a-f]+\) (.+?)\s*\| (.+?)\s*\| ver: .*?type: ([\w.]+)\(""", RegexOption.MULTILINE)
        .findAll(out).map { Sensor(it.groupValues[1].trim(), it.groupValues[2].trim(), it.groupValues[3]) }.toList()

    private val requiredSensors = linkedMapOf(
        "android.sensor.accelerometer" to "Sensor gerak (putar layar)",
        "android.sensor.gyroscope" to "Giroskop",
        "android.sensor.magnetic_field" to "Kompas",
        "android.sensor.light" to "Sensor cahaya (kecerahan otomatis)",
        "android.sensor.proximity" to "Sensor jarak (layar mati saat telepon)",
    )

    fun sensors(r: ScanResult): Component {
        val list = parseSensors(r.raw["sensors"].orEmpty())
        if (list.isEmpty()) return Component("Sensor", "🧭", Severity.UNKNOWN, "Data sensor tidak bisa dibaca.", Confidence.LEMAH, emptyMap())
        val details = requiredSensors.entries.associate { (type, label) ->
            label to (list.firstOrNull { it.type == type }?.let { "Ada · ${it.vendor}" } ?: "TIDAK ADA")
        } + ("Total sensor" to list.size.toString())
        val missing = requiredSensors.filterKeys { t -> list.none { it.type == t } }.values
        return if (missing.isEmpty()) Component("Sensor", "🧭", Severity.OK, "Semua sensor penting terdeteksi (${list.size} sensor).", Confidence.KUAT, details)
        else Component("Sensor", "🧭", Severity.BAD, "Tidak terdeteksi: ${missing.joinToString()}. Kemungkinan rusak atau komponen diganti.", Confidence.KUAT, details)
    }

    // ---------- Storage ----------

    fun storage(r: ScanResult): Component {
        val m = Regex("Data-Free: (\\d+)K / (\\d+)K total").find(r.raw["diskstats"].orEmpty())
        val ramKb = Regex("MemTotal:\\s+(\\d+) kB").find(r.raw["meminfo"].orEmpty())?.groupValues?.get(1)?.toLong()
        // MemTotal excludes kernel-reserved memory, so round up to the advertised size.
        val ramGb = ramKb?.let { Math.ceil(it / 1024.0 / 1024.0).toInt() }
        val speed = Regex("Recent Disk Write Speed \\(kB/s\\) = (\\d+)").find(r.raw["diskstats"].orEmpty())?.groupValues?.get(1)
        if (m == null) return Component("Penyimpanan", "💾", Severity.UNKNOWN, "Data penyimpanan tidak bisa dibaca.", Confidence.LEMAH, mapOf("RAM" to (ramGb?.let { "$it GB" } ?: "-")))
        val free = m.groupValues[1].toLong() / 1024 / 1024
        val total = m.groupValues[2].toLong() / 1024 / 1024
        val used = if (total > 0) (100 - free * 100 / total).toInt() else 0
        val details = linkedMapOf(
            "Total" to "$total GB", "Sisa" to "$free GB", "Terpakai" to "$used%",
            "RAM" to (ramGb?.let { "$it GB" } ?: "-"),
            "Kecepatan tulis terakhir" to (speed?.let { "${it.toLong() / 1024} MB/s" } ?: "-"),
        )
        val sev = when { used >= 95 -> Severity.BAD; used >= 90 -> Severity.WARN; else -> Severity.OK }
        val text = when (sev) {
            Severity.BAD -> "Memori hampir penuh ($used%). HP bisa lambat dan gagal update."
            Severity.WARN -> "Memori terpakai $used%, sisa $free GB. Sebaiknya kosongkan sedikit."
            else -> "Memori terpakai $used% dari $total GB, sisa $free GB${ramGb?.let { ". RAM $it GB" } ?: ""}."
        }
        return Component("Penyimpanan", "💾", sev, text, Confidence.PASTI, details)
    }

    // ---------- Network ----------

    fun network(r: ScanResult): Component {
        val sims = r.props["gsm.sim.state"].orEmpty().split(",").filter { it.isNotBlank() }
        val loaded = sims.count { it == "LOADED" || it == "READY" }
        val tel = r.raw["telephony"].orEmpty()
        // The dump also holds history; the first entry per SIM slot is the current state.
        val inService = Regex("mServiceState=\\{mVoiceRegState=(\\d)").findAll(tel).take(sims.size).count { it.groupValues[1] == "0" }
        val levels = Regex("mSignalStrength=.*?level=(\\d)").findAll(tel).take(sims.size).map { it.groupValues[1].toInt() }.toList()
        val operators = r.props["gsm.operator.alpha"].orEmpty().split(",").filter { it.isNotBlank() }
        val details = linkedMapOf(
            "Slot SIM" to (sims.joinToString().ifBlank { "-" }),
            "Operator" to (operators.joinToString().ifBlank { "-" }),
            "Kekuatan sinyal (0-4)" to (levels.joinToString().ifBlank { "-" }),
            "Terhubung jaringan" to "$inService dari $loaded SIM",
        )
        return when {
            loaded == 0 -> Component("Jaringan seluler", "📶", Severity.UNKNOWN, "Tidak ada SIM terbaca. Masukkan SIM untuk mengecek sinyal.", Confidence.LEMAH, details)
            inService == 0 -> Component("Jaringan seluler", "📶", Severity.WARN, "SIM terbaca tapi tidak dapat sinyal. Bisa masalah antena atau area tanpa sinyal.", Confidence.LEMAH, details)
            else -> Component("Jaringan seluler", "📶", Severity.OK, "$loaded SIM terbaca dan dapat sinyal (${operators.joinToString()}).", Confidence.KUAT, details)
        }
    }

    fun wireless(r: ScanResult): Component {
        val wifi = r.raw["wifi"].orEmpty().contains("Wi-Fi is enabled")
        val bt = r.raw["bluetooth"].orEmpty().trim() == "1"
        val details = linkedMapOf("Wi-Fi" to if (wifi) "Menyala" else "Mati", "Bluetooth" to if (bt) "Menyala" else "Mati")
        return when {
            wifi && bt -> Component("Wi-Fi & Bluetooth", "🛜", Severity.OK, "Wi-Fi dan Bluetooth menyala normal.", Confidence.LEMAH, details)
            else -> Component("Wi-Fi & Bluetooth", "🛜", Severity.UNKNOWN, "${listOfNotNull("Wi-Fi".takeIf { !wifi }, "Bluetooth".takeIf { !bt }).joinToString(" dan ")} mati. Nyalakan lalu scan ulang untuk mengecek.", Confidence.LEMAH, details)
        }
    }

    // ---------- Security ----------

    fun security(r: ScanResult, today: LocalDate): Component {
        val knox = r.props["ro.boot.warranty_bit"]
        val patch = runCatching { LocalDate.parse(r.props["ro.build.version.security_patch"]) }.getOrNull()
        val oldPatch = patch != null && patch.plusYears(1).isBefore(today)
        val details = linkedMapOf(
            "Knox warranty bit" to (knox ?: "-"),
            "Patch keamanan" to (patch?.toString() ?: "-"),
            "Bootloader" to (r.props["ro.boot.bootloader"] ?: "-"),
            "Region (CSC)" to (r.props["ro.csc.sales_code"] ?: "-"),
        )
        return when {
            knox == "1" -> Component("Sistem & keamanan", "🛡", Severity.BAD, "HP pernah dibongkar sistemnya (root/flash tidak resmi). Garansi Samsung hangus dan aplikasi bank bisa menolak.", Confidence.PASTI, details)
            oldPatch -> Component("Sistem & keamanan", "🛡", Severity.WARN, "Sistem asli, tapi update keamanan sudah lebih dari 1 tahun.", Confidence.PASTI, details)
            knox == "0" -> Component("Sistem & keamanan", "🛡", Severity.OK, "Sistem asli Samsung, tidak pernah di-root atau diutak-atik.", Confidence.PASTI, details)
            else -> Component("Sistem & keamanan", "🛡", Severity.UNKNOWN, "Status keamanan tidak bisa dibaca untuk model ini.", Confidence.LEMAH, details)
        }
    }
}
