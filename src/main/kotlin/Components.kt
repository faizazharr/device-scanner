import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Declared order = how bad; UNKNOWN sits between OK and WARN so "not checked" never hides a real problem. */
enum class Severity { OK, UNKNOWN, WARN, BAD }

/** How sure the reading is: a hard fuse/flag, a strong hint, or a self-reported value that is easy to fake. */
enum class Confidence {
    PASTI, KUAT, LEMAH;

    val label: String get() = when (this) {
        PASTI -> t("Certain", "Pasti")
        KUAT -> t("Strong indication", "Indikasi kuat")
        LEMAH -> t("Weak indication", "Indikasi lemah")
    }
}

/** One part of the phone, explained for a non-technical user, with technical details behind it. */
data class Component(
    val name: String,
    val glyph: String,
    val severity: Severity,
    val summary: String,
    val confidence: Confidence,
    val details: Map<String, String>,
    /** Sub-checks shown as a checklist (used by the lock/finance and security cards). */
    val checks: List<Check> = emptyList(),
    /** Stable language-independent identifier. */
    val id: String = "",
)

data class Check(
    val name: String,
    val severity: Severity,
    val text: String,
    val confidence: Confidence,
    val action: String = "",
    val id: String = "",
)

// android.os.BatteryManager constants, as printed by dumpsys battery.
val statusLabel: Map<String, String> get() = mapOf(
    "1" to t("Unknown", "Tidak diketahui"),
    "2" to t("Charging", "Mengisi daya"),
    "3" to t("Not charging", "Tidak mengisi"),
    "4" to t("Not charging", "Tidak mengisi"),
    "5" to t("Full", "Penuh"),
)
val healthLabel: Map<String, String> get() = mapOf(
    "1" to t("Unknown", "Tidak diketahui"),
    "2" to t("Good", "Baik"),
    "3" to t("Overheat", "Terlalu panas"),
    "4" to t("Dead", "Mati"),
    "5" to t("Over voltage", "Tegangan berlebih"),
    "6" to t("Failed", "Gagal"),
    "7" to t("Cold", "Terlalu dingin"),
)

private fun monthYear() = DateTimeFormatter.ofPattern("MMMM yyyy", I18n.locale)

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
        return if (p.years > 0) t("${p.years} yr ${p.months} mo", "${p.years} tahun ${p.months} bulan")
        else t("${p.months} mo", "${p.months} bulan")
    }

    // ---------- Locks & finance ----------

    fun locks(r: ScanResult): Component = FinancialLock.component(r)

    // ---------- Battery ----------

    /** Battery manufacture date: Android 14 official API first, Samsung's LLB CAL as fallback. */
    fun batteryDate(r: ScanResult): LocalDate? = BatteryProps.from(r).manufactured ?: parseDate(r.battery["LLB CAL"])

    /**
     * Was the battery replaced? true/false/null (unknown) plus the evidence.
     * Order of trust: official part status, then battery date vs mainboard date, then first-use date.
     */
    fun batteryReplaced(r: ScanResult): Pair<Boolean?, String> {
        val off = BatteryProps.from(r)
        val board = boardDate(r.props) ?: return (if (off.partStatus == 2) true else if (off.partStatus == 1) false else null) to t("Factory date is unavailable.", "Tanggal pabrik HP tidak tersedia.")
        if (off.partStatus == 2) return true to t("Android marks this battery as a replacement.", "Sistem Android menandai baterai sebagai pengganti.")
        val battDate = batteryDate(r)
        val fmt = monthYear()
        if (battDate != null && kotlin.math.abs(battDate.toEpochDay() - board.toEpochDay()) > 120)
            return true to t("Battery manufactured ${battDate.format(fmt)}, far from mainboard date (${board.format(fmt)}).", "Baterai dibuat ${battDate.format(fmt)}, jauh dari tanggal mesin (${board.format(fmt)}).")
        // A first-use date long after the phone was made is another sign (a new battery is "first used" when fitted).
        if (off.firstUsed != null && off.firstUsed.toEpochDay() - board.toEpochDay() > 365)
            return true to t("Battery first used ${off.firstUsed.format(fmt)}, over a year after the phone was manufactured.", "Baterai baru mulai dipakai ${off.firstUsed.format(fmt)}, lebih dari setahun setelah HP dibuat.")
        if (off.partStatus == 1 || battDate != null) return false to t("Battery date matches mainboard date (${(battDate ?: board).format(fmt)}).", "Tanggal baterai cocok dengan tanggal mesin (${(battDate ?: board).format(fmt)}).")
        return null to t("Battery date is unavailable on this phone.", "Tanggal baterai tidak tersedia di HP ini.")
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
        val fmt = monthYear()

        val problems = buildList {
            if (health != null && health != "2") add(Severity.BAD to t("System reports a battery problem (${healthLabel[health] ?: health}). Consider replacing it.", "Sistem melaporkan baterai bermasalah (${healthLabel[health] ?: health}). Sebaiknya ganti baterai."))
            if (asoc != null && asoc < 70) add(Severity.BAD to t("Battery is heavily worn, $asoc% of original capacity remaining. Consider replacing it.", "Baterai sudah aus berat, tersisa $asoc% dari kapasitas aslinya. Cepat habis, sebaiknya diganti."))
            else if (asoc != null && asoc < 80) add(Severity.WARN to t("Battery is starting to wear, $asoc% of original capacity remaining. Still usable, drains faster.", "Baterai mulai aus, tersisa $asoc% dari kapasitas aslinya. Masih bisa dipakai, tapi lebih cepat habis."))
            if (replaced == true) add(Severity.WARN to t("Battery has been replaced (not factory original). Make sure the replacement is genuine.", "Baterai sudah pernah diganti (bukan bawaan pabrik). Pastikan penggantinya baterai asli Samsung."))
            if (maxTemp != null && maxTemp >= 600) add(Severity.WARN to t("Battery reached very high temperature (${maxTemp / 10} °C). Excessive heat accelerates wear.", "Baterai pernah sangat panas (${maxTemp / 10} °C). Panas berlebih mempercepat kerusakan."))
        }
        val worst = problems.maxByOrNull { it.first.ordinal }
        val summary = worst?.second ?: buildString {
            append(if (replaced == false) t("Battery is still factory original", "Baterai masih bawaan pabrik") else t("Battery", "Baterai"))
            append(if (asoc != null) t(" and healthy, $asoc% of original capacity remaining.", " dan sehat, tersisa $asoc% dari kapasitas aslinya.") else t(" is in good condition.", " dalam kondisi baik."))
        }
        val confidence = when {
            worst != null && worst.first == Severity.BAD -> Confidence.KUAT
            replaced != null || asoc != null -> Confidence.KUAT
            else -> Confidence.LEMAH
        }
        return Component(
            t("Battery", "Baterai"), "🔋", worst?.first ?: Severity.OK, summary, confidence,
            linkedMapOf(
                t("Current level", "Level sekarang") to (b["level"]?.let { "$it%" } ?: "-"),
                t("Status", "Status") to (b["status"]?.let { statusLabel[it] ?: it } ?: "-"),
                t("Condition (system)", "Kondisi (sistem)") to (health?.let { healthLabel[it] ?: it } ?: "-"),
                t("Remaining capacity (ASOC)", "Kapasitas tersisa (ASOC)") to (asoc?.let { "$it%" } ?: t("unavailable", "tidak tersedia")),
                t("BSOH health", "Kesehatan BSOH") to (b["mSavedBatteryBsoh"]?.let { "$it%" } ?: "-"),
                t("Estimated full capacity", "Estimasi kapasitas penuh") to (r.estimatedCapacityMah?.let { "± $it mAh" } ?: "-"),
                t("Current temperature", "Suhu sekarang") to (b["temperature"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10.0) } ?: "-"),
                t("Peak recorded temperature", "Suhu tertinggi tercatat") to (maxTemp?.let { "%.1f °C".format(it / 10.0) } ?: "-"),
                t("Voltage", "Tegangan") to (b["voltage"]?.let { "$it mV" } ?: "-"),
                t("Battery manufacture date", "Tanggal produksi baterai") to (battDate?.format(fmt) ?: "-"),
                t("Mainboard manufacture date", "Tanggal produksi mesin HP") to (board?.format(fmt) ?: "-"),
                t("Battery first use", "Pemakaian pertama baterai") to (off.firstUsed?.format(fmt) ?: t("unavailable", "tidak tersedia")),
                t("Charge cycles", "Siklus pengisian") to (off.cycleCount?.toString() ?: t("unavailable", "tidak tersedia")),
                t("Official Android battery data", "Data baterai resmi Android") to if (off.anyAvailable) t("available", "tersedia") else t("not provided by this phone", "tidak disediakan HP ini"),
                t("Note", "Catatan") to t("Swollen or leaking batteries cannot be detected over USB. Inspect physically for lifted back glass, pushed screen, or chemical odor.", "Baterai menggembung atau bocor cairan tidak bisa dideteksi lewat kabel. Cek fisik: bodi belakang terangkat, layar terdorong, atau bau kimia."),
            ),
            id = "battery",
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
            t("Resolution", "Resolusi") to (size ?: "-"),
            t("Max refresh rate", "Refresh rate maksimal") to (hz?.let { "$it Hz" } ?: "-"),
            t("Max brightness (HDR)", "Kecerahan maksimal (HDR)") to (nits?.let { "$it nits" } ?: "-"),
            t("Under-display fingerprint", "Sidik jari di dalam layar") to if (fp.underDisplay) t("Yes", "Ya") else t("No", "Tidak"),
        )
        val spec = ModelSpecs.find(r.props["ro.product.model"])
        details[t("Official refresh rate", "Refresh rate resmi")] = spec?.let { "${it.refreshHz} Hz" } ?: t("not in database yet", "belum ada di basis data")
        // Cheap replacement panels often run at 60 Hz only.
        if (spec != null && hz != null && hz < spec.refreshHz - 5)
            return Component(t("Display", "Layar"), "📱", Severity.WARN, t("Display runs at $hz Hz only, whereas ${spec.name} supports ${spec.refreshHz} Hz natively. Cheap replacement panels often behave like this.", "Layar hanya $hz Hz, padahal ${spec.name} aslinya ${spec.refreshHz} Hz. Layar pengganti murah sering seperti ini."), Confidence.KUAT, details, id = "screen")
        // Samsung's under-display fingerprint only works through the original OLED panel; aftermarket screens break it.
        val (sev, conf, text) = when {
            fp.underDisplay && fp.enrolled > 0 && fp.halDeaths == 0 ->
                Triple(Severity.OK, Confidence.KUAT, t("Display is very likely original: under-display fingerprint works normally${hz?.let { " and supports $it Hz" } ?: ""}.", "Layar kemungkinan besar asli: sidik jari di dalam layar berfungsi normal${hz?.let { " dan mendukung $it Hz" } ?: ""}."))
            fp.underDisplay && fp.halDeaths > 0 ->
                Triple(Severity.WARN, Confidence.KUAT, t("Under-display fingerprint sensor reported errors. Could indicate a non-original replacement screen.", "Sensor sidik jari di layar sering error. Bisa tanda layar pernah diganti dengan yang tidak asli."))
            fp.underDisplay ->
                Triple(Severity.UNKNOWN, Confidence.LEMAH, t("Cannot be confirmed yet. Enroll one fingerprint on the phone, then scan again to verify the display.", "Belum bisa dipastikan. Daftarkan satu sidik jari di HP, lalu scan ulang untuk memastikan layar asli."))
            else ->
                Triple(Severity.UNKNOWN, Confidence.LEMAH, t("Display is active and recognized${hz?.let { " ($it Hz)" } ?: ""}. Originality cannot be verified automatically for this model.", "Layar menyala dan terbaca sistem${hz?.let { " ($it Hz)" } ?: ""}. Keaslian belum bisa dipastikan otomatis untuk model ini."))
        }
        return Component(t("Display", "Layar"), "📱", sev, text, conf, details, id = "screen")
    }

    fun fingerprint(r: ScanResult): Component {
        val fp = parseFingerprint(r.raw["fingerprint"].orEmpty())
        val details = linkedMapOf(
            t("Type", "Jenis") to when { fp.underDisplay -> t("Under-display", "Di dalam layar"); fp.present -> t("Button/side", "Tombol/samping"); else -> "-" },
            t("Enrolled fingerprints", "Sidik jari terdaftar") to fp.enrolled.toString(),
            t("Sensor errors since boot", "Error sensor sejak nyala") to fp.halDeaths.toString(),
            t("Sensor ID", "ID sensor") to (fp.sensorId ?: "-"),
        )
        val name = t("Fingerprint", "Sidik jari")
        return when {
            !fp.present -> Component(name, "👆", Severity.UNKNOWN, t("Fingerprint sensor not detected. If this model should have one, it may be damaged.", "Sensor sidik jari tidak terdeteksi. Jika model ini seharusnya punya, sensor mungkin rusak."), Confidence.LEMAH, details, id = "fingerprint")
            fp.halDeaths > 0 -> Component(name, "👆", Severity.WARN, t("Fingerprint sensor detected but has reported errors. Try unlocking several times.", "Sensor sidik jari terdeteksi tapi pernah error. Coba buka kunci beberapa kali."), Confidence.KUAT, details, id = "fingerprint")
            fp.enrolled > 0 -> Component(name, "👆", Severity.OK, t("Fingerprint sensor is working and has been used to unlock.", "Sensor sidik jari berfungsi dan sudah dipakai untuk membuka kunci."), Confidence.KUAT, details, id = "fingerprint")
            else -> Component(name, "👆", Severity.UNKNOWN, t("Sensor detected, but no fingerprint is enrolled to test.", "Sensor terdeteksi, tapi belum ada sidik jari terdaftar untuk menguji."), Confidence.LEMAH, details, id = "fingerprint")
        }
    }

    // ---------- Camera ----------

    fun camera(r: ScanResult): Component {
        val out = r.raw["camera"].orEmpty()
        val n = Regex("Number of camera devices: (\\d+)").find(out)?.groupValues?.get(1)?.toInt()
        val details = linkedMapOf(
            t("Cameras detected", "Jumlah kamera terdeteksi") to (n?.toString() ?: "-"),
            t("Note", "Catatan") to t("Photo quality, focus, and lens dust still need hands-on testing.", "Kualitas foto, fokus, dan debu di lensa tetap perlu dicoba langsung."),
        )
        val name = t("Camera", "Kamera")
        return when {
            n == null -> Component(name, "📷", Severity.UNKNOWN, t("Camera data could not be read.", "Data kamera tidak bisa dibaca."), Confidence.LEMAH, details, id = "camera")
            n == 0 -> Component(name, "📷", Severity.BAD, t("No camera detected. The module may be damaged or disconnected.", "Tidak ada kamera yang terdeteksi. Kamera kemungkinan rusak atau kabelnya lepas."), Confidence.KUAT, details, id = "camera")
            else -> Component(name, "📷", Severity.OK, t("$n cameras detected and recognized by the system.", "$n kamera terdeteksi dan dikenali sistem."), Confidence.LEMAH, details, id = "camera")
        }
    }

    // ---------- Features vs official spec ----------

    fun features(r: ScanResult): Component {
        val spec = ModelSpecs.find(r.props["ro.product.model"])
        val checks = ModelSpecs.checks(r)
        val details = checks.associate { it.label to it.state.label } + (t("Official model", "Model resmi") to (spec?.name ?: t("not in database yet", "belum ada di basis data")))
        val missing = checks.filter { it.state == FeatureState.HILANG }
        val name = t("Feature completeness", "Kelengkapan fitur")
        return when {
            missing.isNotEmpty() -> Component(name, "✨", Severity.WARN, t("Expected but not detected: ${missing.joinToString { it.label }}. May be damaged or replaced.", "Seharusnya ada tapi tidak terdeteksi: ${missing.joinToString { it.label }}. Bisa rusak atau komponennya diganti."), Confidence.KUAT, details, id = "features")
            spec == null -> Component(name, "✨", Severity.UNKNOWN, t("Official specs for this model are not in the database yet, so missing features cannot be judged.", "Spesifikasi resmi model ini belum ada di basis data, jadi fitur yang tidak terdeteksi belum bisa dinilai."), Confidence.LEMAH, details, id = "features")
            else -> {
                val notProvided = checks.filter { it.state == FeatureState.TIDAK_DISEDIAKAN }
                Component(name, "✨", Severity.OK,
                    t("All standard ${spec.name} features are present.", "Semua fitur bawaan ${spec.name} lengkap.") +
                        if (notProvided.isNotEmpty()) t(" ${notProvided.joinToString { it.label }} not included on this model.", " ${notProvided.joinToString { it.label }} memang tidak disediakan di model ini.") else "",
                    Confidence.KUAT, details, id = "features")
            }
        }
    }

    // ---------- Sensors ----------

    data class Sensor(val name: String, val vendor: String, val type: String)

    fun parseSensors(out: String) = Regex("""^0x[0-9a-f]+\) (.+?)\s*\| (.+?)\s*\| ver: .*?type: ([\w.]+)\(""", RegexOption.MULTILINE)
        .findAll(out).map { Sensor(it.groupValues[1].trim(), it.groupValues[2].trim(), it.groupValues[3]) }.toList()

    private val requiredSensors: Map<String, String> get() = linkedMapOf(
        "android.sensor.accelerometer" to t("Accelerometer (auto-rotate)", "Sensor gerak (putar layar)"),
        "android.sensor.gyroscope" to t("Gyroscope", "Giroskop"),
        "android.sensor.magnetic_field" to t("Compass", "Kompas"),
        "android.sensor.light" to t("Light sensor (auto-brightness)", "Sensor cahaya (kecerahan otomatis)"),
        "android.sensor.proximity" to t("Proximity sensor (screen off on calls)", "Sensor jarak (layar mati saat telepon)"),
    )

    fun sensors(r: ScanResult): Component {
        val list = parseSensors(r.raw["sensors"].orEmpty())
        val name = t("Sensors", "Sensor")
        if (list.isEmpty()) return Component(name, "🧭", Severity.UNKNOWN, t("Sensor data could not be read.", "Data sensor tidak bisa dibaca."), Confidence.LEMAH, emptyMap(), id = "sensors")
        val details = requiredSensors.entries.associate { (type, label) ->
            label to (list.firstOrNull { it.type == type }?.let { "${t("Present", "Ada")} · ${it.vendor}" } ?: t("MISSING", "TIDAK ADA"))
        } + (t("Total sensors", "Total sensor") to list.size.toString())
        val missing = requiredSensors.filterKeys { tpe -> list.none { it.type == tpe } }.values
        return if (missing.isEmpty()) Component(name, "🧭", Severity.OK, t("All essential sensors detected (${list.size} sensors).", "Semua sensor penting terdeteksi (${list.size} sensor)."), Confidence.KUAT, details, id = "sensors")
        else Component(name, "🧭", Severity.BAD, t("Not detected: ${missing.joinToString()}. Likely damaged or replaced.", "Tidak terdeteksi: ${missing.joinToString()}. Kemungkinan rusak atau komponen diganti."), Confidence.KUAT, details, id = "sensors")
    }

    // ---------- Storage ----------

    fun storage(r: ScanResult): Component {
        val m = Regex("Data-Free: (\\d+)K / (\\d+)K total").find(r.raw["diskstats"].orEmpty())
        val ramKb = Regex("MemTotal:\\s+(\\d+) kB").find(r.raw["meminfo"].orEmpty())?.groupValues?.get(1)?.toLong()
        // MemTotal excludes kernel-reserved memory, so round up to the advertised size.
        val ramGb = ramKb?.let { Math.ceil(it / 1024.0 / 1024.0).toInt() }
        val speed = Regex("Recent Disk Write Speed \\(kB/s\\) = (\\d+)").find(r.raw["diskstats"].orEmpty())?.groupValues?.get(1)
        val name = t("Storage", "Penyimpanan")
        if (m == null) return Component(name, "💾", Severity.UNKNOWN, t("Storage data could not be read.", "Data penyimpanan tidak bisa dibaca."), Confidence.LEMAH, mapOf("RAM" to (ramGb?.let { "$it GB" } ?: "-")), id = "storage")
        val free = m.groupValues[1].toLong() / 1024 / 1024
        val total = m.groupValues[2].toLong() / 1024 / 1024
        val used = if (total > 0) (100 - free * 100 / total).toInt() else 0
        val details = linkedMapOf(
            "Total" to "$total GB",
            t("Free", "Sisa") to "$free GB",
            t("Used", "Terpakai") to "$used%",
            "RAM" to (ramGb?.let { "$it GB" } ?: "-"),
            t("Recent write speed", "Kecepatan tulis terakhir") to (speed?.let { "${it.toLong() / 1024} MB/s" } ?: "-"),
        )
        val sev = when { used >= 95 -> Severity.BAD; used >= 90 -> Severity.WARN; else -> Severity.OK }
        val text = when (sev) {
            Severity.BAD -> t("Storage is almost full ($used%). Phone may lag and fail updates.", "Memori hampir penuh ($used%). HP bisa lambat dan gagal update.")
            Severity.WARN -> t("Storage is $used% used, $free GB free. Consider freeing up space.", "Memori terpakai $used%, sisa $free GB. Sebaiknya kosongkan sedikit.")
            else -> t("Storage is $used% used of $total GB, $free GB free${ramGb?.let { ". RAM $it GB" } ?: ""}.", "Memori terpakai $used% dari $total GB, sisa $free GB${ramGb?.let { ". RAM $it GB" } ?: ""}.")
        }
        return Component(name, "💾", sev, text, Confidence.PASTI, details, id = "storage")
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
            t("SIM slots", "Slot SIM") to (sims.joinToString().ifBlank { "-" }),
            t("Carrier", "Operator") to (operators.joinToString().ifBlank { "-" }),
            t("Signal strength (0-4)", "Kekuatan sinyal (0-4)") to (levels.joinToString().ifBlank { "-" }),
            t("Connected to network", "Terhubung jaringan") to t("$inService of $loaded SIM", "$inService dari $loaded SIM"),
        )
        val name = t("Cellular network", "Jaringan seluler")
        return when {
            loaded == 0 -> Component(name, "📶", Severity.UNKNOWN, t("No SIM detected. Insert a SIM card to test signal.", "Tidak ada SIM terbaca. Masukkan SIM untuk mengecek sinyal."), Confidence.LEMAH, details, id = "network")
            inService == 0 -> Component(name, "📶", Severity.WARN, t("SIM detected but no signal. Could be an antenna issue or no-coverage area.", "SIM terbaca tapi tidak dapat sinyal. Bisa masalah antena atau area tanpa sinyal."), Confidence.LEMAH, details, id = "network")
            else -> Component(name, "📶", Severity.OK, t("$loaded SIM detected with signal (${operators.joinToString()}).", "$loaded SIM terbaca dan dapat sinyal (${operators.joinToString()})."), Confidence.KUAT, details, id = "network")
        }
    }

    fun wireless(r: ScanResult): Component {
        val wifi = r.raw["wifi"].orEmpty().contains("Wi-Fi is enabled")
        val bt = r.raw["bluetooth"].orEmpty().trim() == "1"
        val details = linkedMapOf("Wi-Fi" to if (wifi) t("On", "Menyala") else t("Off", "Mati"), "Bluetooth" to if (bt) t("On", "Menyala") else t("Off", "Mati"))
        return when {
            wifi && bt -> Component("Wi-Fi & Bluetooth", "🛜", Severity.OK, t("Wi-Fi and Bluetooth are on and normal.", "Wi-Fi dan Bluetooth menyala normal."), Confidence.LEMAH, details, id = "wireless")
            else -> Component("Wi-Fi & Bluetooth", "🛜", Severity.UNKNOWN, t("${listOfNotNull("Wi-Fi".takeIf { !wifi }, "Bluetooth".takeIf { !bt }).joinToString(" and ")} is off. Turn on and scan again to check.", "${listOfNotNull("Wi-Fi".takeIf { !wifi }, "Bluetooth".takeIf { !bt }).joinToString(" dan ")} mati. Nyalakan lalu scan ulang untuk mengecek."), Confidence.LEMAH, details, id = "wireless")
        }
    }

    // ---------- Security ----------

    fun security(r: ScanResult, today: LocalDate): Component {
        val knox = r.props["ro.boot.warranty_bit"]
        val patch = runCatching { LocalDate.parse(r.props["ro.build.version.security_patch"]) }.getOrNull()
        val oldPatch = patch != null && patch.plusYears(1).isBefore(today)
        val details = linkedMapOf(
            "Knox warranty bit" to (knox ?: "-"),
            t("Security patch", "Patch keamanan") to (patch?.toString() ?: "-"),
            "Bootloader" to (r.props["ro.boot.bootloader"] ?: "-"),
            "Region (CSC)" to (r.props["ro.csc.sales_code"] ?: "-"),
        )
        val name = t("System & security", "Sistem & keamanan")
        return when {
            knox == "1" -> Component(name, "🛡", Severity.BAD, t("System was modified (root/unofficial flash). Samsung warranty is void and banking apps may refuse to run.", "HP pernah dibongkar sistemnya (root/flash tidak resmi). Garansi Samsung hangus dan aplikasi bank bisa menolak."), Confidence.PASTI, details, id = "system_security")
            oldPatch -> Component(name, "🛡", Severity.WARN, t("Official system, but the security patch is over 1 year old.", "Sistem asli, tapi update keamanan sudah lebih dari 1 tahun."), Confidence.PASTI, details, id = "system_security")
            knox == "0" -> Component(name, "🛡", Severity.OK, t("Official Samsung system, never rooted or tampered with.", "Sistem asli Samsung, tidak pernah di-root atau diutak-atik."), Confidence.PASTI, details, id = "system_security")
            else -> Component(name, "🛡", Severity.UNKNOWN, t("Security status could not be read for this model.", "Status keamanan tidak bisa dibaca untuk model ini."), Confidence.LEMAH, details, id = "system_security")
        }
    }
}
