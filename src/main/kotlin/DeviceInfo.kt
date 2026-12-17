/** One line of the inventory: technical value plus a one-sentence explanation for non-technical users. */
data class InfoRow(val label: String, val value: String, val hint: String = "")

data class InfoSection(val title: String, val glyph: String, val rows: List<InfoRow>)

data class Camera(
    val id: String, val facing: String, val megapixels: Double?, val aperture: String?, val focalMm: String?, val flash: Boolean, val ois: Boolean,
    /** Full sensor resolution for high-res sensors (e.g. 200 MP), which shoot binned photos by default. */
    val maxMegapixels: Double? = null,
    val role: String = "",
) {
    val isFront: Boolean get() = facing.equals("Front", true) || facing.equals("Depan", true)
}

data class Feature(val label: String, val present: Boolean)

/** A headline spec tile: big value, everyday label, short sub-line. */
data class Spec(val glyph: String, val label: String, val value: String, val sub: String)

object DeviceInfo {
    fun sections(r: ScanResult): List<InfoSection> {
        val p = r.props
        val raw = r.raw
        fun prop(k: String) = p[k].orEmpty().ifBlank { "-" }
        val board = Components.boardDate(p)

        val oneUi = p["ro.build.version.oneui"]?.toIntOrNull()?.let { "${it / 10000}.${it / 100 % 100}" }
        val identity = InfoSection(t("Identity", "Identitas"), "🪪", listOf(
            InfoRow("Model", "${prop("ro.product.manufacturer")} ${prop("ro.product.model")}", t("Official device model name.", "Nama resmi tipe HP.")),
            InfoRow(t("Product code", "Kode produk"), prop("ril.product_code"), t("Full code indicating model, color, and target region.", "Kode lengkap model, warna, dan negara tujuan penjualan.")),
            InfoRow(t("Serial number", "Nomor seri"), prop("ro.serialno"), t("Should match the box and Settings > About phone.", "Sama dengan yang tertera di dus dan Settings > About phone.")),
            InfoRow("Region (CSC)", prop("ro.csc.sales_code"), t("XID = official Indonesia. Other codes indicate imported units.", "XID = resmi Indonesia. Kode lain berarti HP dari luar negeri.")),
            InfoRow(t("Manufacture date", "Tanggal produksi"), board?.let { "${it.dayOfMonth}/${it.monthValue}/${it.year}" } ?: "-", t("Date the mainboard finished factory calibration.", "Tanggal mesin HP selesai dirakit di pabrik.")),
            InfoRow("IMEI", t("Cannot be read over USB", "Tidak bisa dibaca lewat kabel"), t("Dial *#06# on the phone and match it with the box.", "Cek dengan menekan *#06# di HP, cocokkan dengan dus.")),
        ))

        val patch = prop("ro.build.version.security_patch")
        val software = InfoSection(t("Operating system", "Sistem operasi"), "⚙️", listOf(
            InfoRow("Android", "${prop("ro.build.version.release")} (SDK ${prop("ro.build.version.sdk")})", t("Android OS version.", "Versi sistem Android.")),
            InfoRow("One UI", oneUi ?: "-", t("Samsung One UI version.", "Versi tampilan khusus Samsung.")),
            InfoRow("Firmware", prop("ro.build.PDA"), t("Official firmware build version.", "Versi software resmi dari Samsung.")),
            InfoRow(t("Security patch", "Patch keamanan"), patch, t("Newer patches offer better protection against exploits.", "Makin baru makin aman dari virus dan pembobolan.")),
            InfoRow(t("Initial Android", "Android awal"), "SDK ${prop("ro.product.first_api_level")}", t("Android version shipped when first released.", "Versi Android saat HP pertama dijual.")),
            InfoRow("Trade-in Mode", if (TradeIn.parse(raw["tradein"].orEmpty()) != null) t("Available", "Tersedia") else t("Unavailable", "Tidak tersedia"), t("Official Android 16 trade-in check providing battery, storage life, and FRP status.", "Mode cek HP bekas resmi Android 16. Memberi data baterai, umur penyimpanan, dan status FRP.")),
            InfoRow(t("Official battery data", "Data baterai resmi"), if (BatteryProps.from(r).anyAvailable) t("Available", "Tersedia") else t("Not provided", "Tidak disediakan"), t("Official Android 14+ battery health API. Depends on model support.", "Data kesehatan baterai resmi Android 14+. Tergantung dukungan model.")),
            InfoRow(t("Uptime", "Lama menyala"), raw["uptime"]?.trim()?.split(" ")?.firstOrNull()?.toDoubleOrNull()?.let { uptime(it.toLong()) } ?: "-", t("Time since the phone was last restarted.", "Waktu sejak HP terakhir dinyalakan ulang.")),
        ))

        val knox = p["ro.boot.warranty_bit"]
        val vb = p["ro.boot.verifiedbootstate"]
        val security = InfoSection(t("Security", "Keamanan"), "🛡", listOf(
            InfoRow("Knox", when (knox) { "0" -> t("Intact (0)", "Utuh (0)"); "1" -> t("Tripped (1)", "Rusak (1)"); else -> "-" }, t("Intact means the phone has never been rooted or flashed with unofficial software.", "Utuh berarti HP belum pernah di-root atau dipasang software tidak resmi.")),
            InfoRow("Verified boot", when (vb) { "green" -> t("Green (official)", "Hijau (asli)"); "orange" -> t("Orange (unlocked)", "Oranye (terbuka)"); "yellow" -> t("Yellow", "Kuning"); "red" -> t("Red", "Merah"); else -> "-" }, t("Green means the running system is signed and official.", "Hijau berarti sistem yang berjalan asli dari Samsung.")),
            InfoRow("Bootloader", if (p["ro.boot.flash.locked"] == "1" || p["ro.boot.vbmeta.device_state"] == "locked") t("Locked", "Terkunci") else t("Unlocked", "Terbuka"), t("Locked is normal and secure.", "Terkunci itu normal dan aman.")),
            InfoRow(t("Encryption", "Enkripsi"), if (p["ro.crypto.state"] == "encrypted") "${t("Active", "Aktif")} (${prop("ro.crypto.type")})" else t("Inactive", "Tidak aktif"), t("Scrambles data so others cannot read it if the phone is lost.", "Data di HP diacak sehingga tidak bisa dibaca orang lain jika HP hilang.")),
            InfoRow(t("Knox version", "Versi Knox"), prop("ro.config.knox"), t("Samsung Knox security platform version.", "Versi sistem keamanan Samsung.")),
        ))

        val cores = raw["cpus"]?.trim()?.substringAfter("-")?.toIntOrNull()?.plus(1)
        val maxGhz = raw["cpufreq"].orEmpty().lines().mapNotNull { it.trim().toLongOrNull()?.takeIf { f -> f > 0 } }.maxOrNull()?.let { "%.2f GHz".format(it / 1_000_000.0) }
        val gpu = raw["gpu"].orEmpty().substringAfter("GLES:", "").split(",").map { it.trim() }
        val mem = Regex("(\\w+):\\s+(\\d+) kB").findAll(raw["meminfo"].orEmpty()).associate { it.groupValues[1] to it.groupValues[2].toLong() }
        val ramTotal = mem["MemTotal"]?.let { Math.ceil(it / 1048576.0).toInt() }
        val ramFree = mem["MemAvailable"]?.let { "%.1f GB".format(it / 1048576.0) }
        val performance = InfoSection(t("Processor & memory", "Prosesor & memori"), "🧠", listOf(
            InfoRow("Chipset", "${prop("ro.soc.manufacturer")} ${prop("ro.soc.model")} (${prop("ro.board.platform")})", t("Main processor.", "Otak utama HP.")),
            InfoRow(t("CPU cores", "Inti prosesor"), cores?.let { "$it ${t("cores", "core")}" } ?: "-", t("More cores help handle multitasking smoothly.", "Makin banyak makin lancar menjalankan banyak aplikasi.")),
            InfoRow(t("Max clock", "Kecepatan maksimal"), maxGhz ?: "-", t("Peak processor speed.", "Kecepatan tertinggi prosesor.")),
            InfoRow("GPU", gpu.getOrNull(1) ?: "-", t("Graphics processor for games and video.", "Pengolah grafis untuk game dan video.")),
            InfoRow("RAM", ramTotal?.let { "$it GB (${t("available", "tersedia")} $ramFree)" } ?: "-", t("Working memory for running apps.", "Memori kerja. Menentukan berapa aplikasi bisa terbuka sekaligus.")),
            InfoRow(t("Architecture", "Arsitektur"), prop("ro.product.cpu.abi"), t("CPU instruction set architecture.", "Jenis instruksi prosesor, 64-bit.")),
        ))

        val display = raw["display"].orEmpty()
        val nits = Regex("mMaxLuminance=([\\d.]+)").find(display)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt()
        val screen = InfoSection(t("Display", "Layar"), "📱", listOf(
            InfoRow(t("Resolution", "Resolusi"), Regex("Physical size: (\\S+)").find(raw["wmsize"].orEmpty())?.groupValues?.get(1) ?: "-", t("Total pixel dimensions.", "Jumlah titik gambar. Makin besar makin tajam.")),
            InfoRow(t("Density", "Kerapatan"), Regex("Physical density: (\\d+)").find(raw["density"].orEmpty())?.groupValues?.get(1)?.let { "$it dpi" } ?: "-", t("Pixel density.", "Seberapa rapat titik gambar.")),
            InfoRow("Refresh rate", Components.maxRefreshRate(display)?.let { "${t("up to", "hingga")} $it Hz" } ?: "-", t("Higher rates feel smoother when scrolling.", "Makin tinggi makin halus saat scroll.")),
            InfoRow(t("HDR brightness", "Kecerahan HDR"), nits?.let { "$it nits" } ?: "-", t("Peak brightness for HDR video.", "Seberapa terang layar untuk video HDR.")),
        ))

        val b = r.battery
        val design = Regex("Estimated battery capacity: (\\d+)").find(raw["batterystats"].orEmpty())?.groupValues?.get(1)?.toInt()
        val battery = InfoSection(t("Battery", "Baterai"), "🔋", listOf(
            InfoRow(t("Design capacity", "Kapasitas desain"), design?.let { "$it mAh" } ?: "-", t("Factory rated battery capacity.", "Kapasitas baterai saat baru dari pabrik.")),
            InfoRow(t("Current estimate", "Estimasi sekarang"), r.estimatedCapacityMah?.let { "± $it mAh" } ?: "-", t("Rough full-charge estimate from charge counter.", "Perkiraan isi penuh saat ini, dihitung dari data pengisian.")),
            InfoRow(t("Health (ASOC)", "Kesehatan (ASOC)"), b["mSavedBatteryAsoc"]?.let { "$it%" } ?: "-", t("Remaining capacity vs. new. Below 80% drains noticeably faster.", "Sisa kemampuan baterai dibanding saat baru. Di bawah 80% mulai cepat habis.")),
            InfoRow(t("Peak temperature", "Suhu tertinggi tercatat"), b["mSavedBatteryMaxTemp"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10.0) } ?: "-", t("Above 60 °C can degrade the battery.", "Di atas 60 °C bisa merusak baterai.")),
            InfoRow(t("Battery date", "Tanggal produksi baterai"), Components.parseDate(b["LLB CAL"])?.let { "${it.dayOfMonth}/${it.monthValue}/${it.year}" } ?: "-", t("Should be close to the phone manufacture date if original.", "Harus dekat dengan tanggal produksi HP jika baterai belum pernah diganti.")),
            InfoRow(t("Power source", "Sumber daya"), when { b["AC powered"] == "true" -> "Charger"; b["USB powered"] == "true" -> "USB"; b["Wireless powered"] == "true" -> "Wireless"; else -> t("Battery", "Baterai") }, t("Current power input.", "Dari mana HP mendapat daya sekarang.")),
            InfoRow("Fast charging", if (b["Adaptive Fast Charging Settings"] == "true") t("Enabled", "Aktif") else t("Off", "Mati"), t("Fast charging setting.", "Pengisian cepat.")),
            InfoRow(t("Technology", "Teknologi"), b["technology"] ?: "-", t("Battery cell chemistry.", "Jenis sel baterai.")),
        ))

        val storageInfo = Regex("Data-Free: (\\d+)K / (\\d+)K total").find(raw["diskstats"].orEmpty())
        val sysFree = Regex("System-Free: (\\d+)K / (\\d+)K total").find(raw["diskstats"].orEmpty())
        val storage = InfoSection(t("Storage", "Penyimpanan"), "💾", listOf(
            InfoRow(t("User data", "Data pengguna"), storageInfo?.let { "${it.groupValues[1].toLong() / 1048576} GB ${t("free of", "bebas dari")} ${it.groupValues[2].toLong() / 1048576} GB" } ?: "-", t("Space for photos, videos, and apps.", "Tempat foto, video, dan aplikasi.")),
            InfoRow(t("System", "Sistem"), sysFree?.let { "${it.groupValues[2].toLong() / 1048576} GB" } ?: "-", t("Partition reserved for Android (read-only, always full). Normal.", "Ruang untuk Android, terkunci dan selalu penuh. Normal.")),
            InfoRow(t("Memory card", "Kartu memori"), if (p["ro.build.characteristics"]?.contains("nosdcard") == true) t("Not supported", "Tidak didukung") else t("Supported", "Didukung"), t("microSD slot.", "Slot microSD.")),
            InfoRow(t("Installed apps", "Aplikasi terpasang"), raw["apps_user"]?.trim()?.let { "$it ${t("user", "dari pengguna")}, ${raw["apps_all"]?.trim()} total" } ?: "-", t("System apps are included in total.", "Aplikasi bawaan ikut dihitung di total.")),
        ))

        val wifiOn = raw["wifi"].orEmpty().contains("Wi-Fi is enabled")
        val connectivity = InfoSection(t("Connectivity", "Konektivitas"), "📡", listOf(
            InfoRow("Wi-Fi", if (wifiOn) t("On", "Menyala") else t("Off", "Mati"), t("Wireless internet.", "Internet tanpa kabel.")),
            InfoRow("Bluetooth", if (raw["bluetooth"]?.trim() == "1") t("On", "Menyala") else t("Off", "Mati"), t("For earbuds, watches, and file sharing.", "Untuk earphone, jam pintar, dan berbagi file.")),
            InfoRow("NFC", raw["nfc"]?.substringAfter("State:")?.trim()?.let { if (it == "on") t("On", "Menyala") else t("Off", "Mati") } ?: "-", t("For tap-to-pay and transit cards.", "Untuk tap kartu e-money dan bayar.")),
            InfoRow(t("Location (GPS)", "Lokasi (GPS)"), when (raw["location"]?.trim()) { "0" -> t("Off", "Mati"); null, "" -> "-"; else -> t("On", "Menyala") }, t("For maps and navigation.", "Untuk peta dan ojek online.")),
            InfoRow(t("USB mode", "Mode USB"), raw["usb"]?.substringAfter("=")?.trim()?.ifBlank { null } ?: "-", t("Current USB function. MTP = file transfer.", "Fungsi kabel USB saat ini. MTP = transfer file.")),
        ))

        return listOf(identity, software, security, performance, screen, battery, storage, connectivity)
    }

    /** Marketing names for common Samsung chipsets; unknown codes fall back to the raw model. */
    private val chipNames = mapOf(
        "SM7325" to "Snapdragon 778G", "SM7225" to "Snapdragon 750G", "SM6225" to "Snapdragon 680", "SM6375" to "Snapdragon 695",
        "SM8350" to "Snapdragon 888", "SM8450" to "Snapdragon 8 Gen 1", "SM8475" to "Snapdragon 8+ Gen 1", "SM8550" to "Snapdragon 8 Gen 2",
        "SM8650" to "Snapdragon 8 Gen 3", "SM8750" to "Snapdragon 8 Elite", "SM8850" to "Snapdragon 8 Elite Gen 5", "s5e8825" to "Exynos 1280", "s5e8835" to "Exynos 1380",
        "s5e8845" to "Exynos 1480", "s5e9925" to "Exynos 2200", "s5e9945" to "Exynos 2400", "s5e9955" to "Exynos 2500", "MT6769" to "Helio G85", "MT6789" to "Helio G99",
    )

    fun screenInches(display: String, wmSize: String): Double? {
        val dpi = Regex("([\\d.]+) x ([\\d.]+) dpi").find(display)?.groupValues?.drop(1)?.map { it.toDouble() } ?: return null
        val px = Regex("Physical size: (\\d+)x(\\d+)").find(wmSize)?.groupValues?.drop(1)?.map { it.toDouble() } ?: return null
        return Math.hypot(px[0] / dpi[0], px[1] / dpi[1])
    }

    /** Storage is sold as 64/128/256/512 GB; the OS reports less after formatting. */
    fun marketedGb(totalGb: Long): Long { var g = 16L; while (g < totalGb) g *= 2; return g }

    fun quickSpecs(r: ScanResult, today: java.time.LocalDate = java.time.LocalDate.now()): List<Spec> {
        val p = r.props
        val raw = r.raw
        val inches = screenInches(raw["display"].orEmpty(), raw["wmsize"].orEmpty())
        val hz = Components.maxRefreshRate(raw["display"].orEmpty())
        val model = p["ro.soc.model"] ?: p["ro.hardware.chipname"]
        val cores = raw["cpus"]?.trim()?.substringAfter("-")?.toIntOrNull()?.plus(1)
        val ghz = raw["cpufreq"].orEmpty().lines().mapNotNull { it.trim().toLongOrNull()?.takeIf { f -> f > 0 } }.maxOrNull()?.let { "%.1f GHz".format(it / 1_000_000.0) }
        val ramKb = Regex("MemTotal:\\s+(\\d+) kB").find(raw["meminfo"].orEmpty())?.groupValues?.get(1)?.toLong()
        val disk = Regex("Data-Free: (\\d+)K / (\\d+)K total").find(raw["diskstats"].orEmpty())?.groupValues
        val design = Regex("Estimated battery capacity: (\\d+)").find(raw["batterystats"].orEmpty())?.groupValues?.get(1)
        val cams = cameras(raw["camera"].orEmpty())
        val oneUi = p["ro.build.version.oneui"]?.toIntOrNull()?.let { "One UI ${it / 10000}.${it / 100 % 100}" }
        val board = Components.boardDate(p)
        return listOf(
            Spec("📱", t("Display", "Layar"), inches?.let { "%.1f ${t("in", "inci")}".format(it) } ?: "-", hz?.let { if (it >= 90) "$it Hz, ${t("smooth motion", "gerakan halus")}" else "$it Hz" } ?: ""),
            Spec("🧠", t("Processor", "Prosesor"), chipNames[model] ?: model ?: "-", listOfNotNull(cores?.let { "$it ${t("cores", "inti")}" }, ghz).joinToString(", ")),
            Spec("⚡", "RAM", ramKb?.let { "${Math.ceil(it / 1048576.0).toInt()} GB" } ?: "-", t("working memory", "memori kerja aplikasi")),
            Spec("💾", t("Storage", "Penyimpanan"), disk?.let { "${marketedGb(it[2].toLong() / 1048576)} GB" } ?: "-", disk?.let { "${t("free", "sisa")} ${it[1].toLong() / 1048576} GB" } ?: ""),
            Spec("🔋", t("Battery", "Baterai"), design?.let { "$it mAh" } ?: "-", r.battery["mSavedBatteryAsoc"]?.let { "${t("health", "kesehatan")} $it%" } ?: ""),
            cams.mapNotNull { it.maxMegapixels }.maxOrNull().let { full ->
                val main = cams.firstOrNull { !it.isFront }?.megapixels
                val camLabel = t("Camera", "Kamera")
                when {
                    cams.isEmpty() -> Spec("📷", camLabel, "-", "")
                    full != null -> Spec("📷", camLabel, "%.0f MP".format(full), t("${cams.size} cameras, high-res sensor", "${cams.size} kamera, sensor resolusi tinggi"))
                    else -> Spec("📷", camLabel, "${cams.size} ${t("cameras", "kamera")}", main?.let { "${t("main", "utama")} %.0f MP".format(it) } ?: "")
                }
            },
            Spec("🤖", t("System", "Sistem"), "Android ${p["ro.build.version.release"] ?: "-"}", oneUi ?: ""),
            Spec("🗓", t("Phone age", "Umur HP"), board?.let { Components.age(it, today).replace(" tahun", " thn").replace(" bulan", " bln") } ?: "-", board?.let { "${t("made", "dibuat")} ${it.monthValue}/${it.year}" } ?: ""),
        )
    }

    fun uptime(seconds: Long): String {
        val d = seconds / 86400; val h = seconds % 86400 / 3600; val m = seconds % 3600 / 60
        return if (d > 0) t("$d d $h hr", "$d hari $h jam") else t("$h hr $m min", "$h jam $m menit")
    }

    /** Public cameras only: ids listed by "Device N maps to"; others are hidden logical/combined cameras. */
    fun cameras(out: String): List<Camera> {
        val public = Regex("Device \\d+ maps to \"(\\d+)\"").findAll(out).map { it.groupValues[1] }.toSet()
        return Regex("== Camera HAL device \\S+/(\\d+) \\S+ static information: ==").findAll(out).mapNotNull { m ->
            val id = m.groupValues[1]
            if (id !in public) return@mapNotNull null
            val end = out.indexOf("== Camera HAL device", m.range.last).let { if (it < 0) out.length else it }
            val block = out.substring(m.range.last, end)
            fun values(key: String) = Regex("$key \\([0-9a-f]+\\): \\w+\\[\\d+]\\s*\\n\\s*\\[([^\\]]*)]").find(block)?.groupValues?.get(1)?.trim()?.split(Regex("\\s+"))
            val px = values("android.sensor.info.pixelArraySize")?.mapNotNull { it.toLongOrNull() }
            val pxMax = values("android.sensor.info.pixelArraySizeMaximumResolution")?.mapNotNull { it.toLongOrNull() }
            Camera(
                id = id,
                facing = Regex("Facing: (\\w+)").find(block)?.groupValues?.get(1)?.let { if (it == "Front") t("Front", "Depan") else t("Rear", "Belakang") } ?: "-",
                megapixels = px?.takeIf { it.size == 2 }?.let { it[0] * it[1] / 1_000_000.0 },
                aperture = values("android.lens.info.availableApertures")?.firstOrNull()?.toDoubleOrNull()?.let { "f/%.1f".format(it) },
                focalMm = values("android.lens.info.availableFocalLengths")?.firstOrNull()?.toDoubleOrNull()?.let { "%.1f mm".format(it) },
                flash = Regex("Has a flash unit: true").containsMatchIn(block),
                ois = values("android.lens.info.availableOpticalStabilization")?.contains("1") == true,
                maxMegapixels = pxMax?.takeIf { it.size == 2 }?.let { it[0] * it[1] / 1_000_000.0 },
            )
        }.toList().let(::withRoles)
    }

    /** Names back cameras by focal length relative to camera 0 (the main one): ultra-wide, main, zoom. */
    fun withRoles(cams: List<Camera>): List<Camera> {
        fun focal(c: Camera) = c.focalMm?.substringBefore(" ")?.toDoubleOrNull()
        val main = cams.firstOrNull { !it.isFront }?.let(::focal)
        return cams.map { c ->
            val f = focal(c)
            val role = when {
                c.isFront -> "Selfie"
                main == null || f == null -> ""
                f < main * 0.6 -> "Ultra-wide"
                f > main * 1.8 -> "Zoom ±%.0fx".format(f / main)
                else -> t("Main", "Utama")
            }
            c.copy(role = role)
        }
    }

    private val featureLabels: Map<String, String> get() = linkedMapOf(
        "android.hardware.telephony" to t("Phone & SIM", "Telepon & SIM"),
        "android.hardware.telephony.ims" to "VoLTE",
        "android.hardware.wifi" to "Wi-Fi",
        "android.hardware.wifi.direct" to "Wi-Fi Direct",
        "android.hardware.bluetooth_le" to "Bluetooth LE",
        "android.hardware.nfc" to "NFC",
        "android.hardware.location.gps" to "GPS",
        "android.hardware.fingerprint" to t("Fingerprint", "Sidik jari"),
        "android.hardware.camera.flash" to t("Camera flash", "Flash kamera"),
        "android.hardware.sensor.compass" to t("Compass", "Kompas"),
        "android.hardware.sensor.barometer" to t("Barometer", "Barometer"),
        "android.hardware.usb.host" to "USB OTG",
        "android.hardware.microphone" to t("Microphone", "Mikrofon"),
        "android.hardware.audio.output" to "Speaker",
        "android.hardware.touchscreen.multitouch.jazzhand" to "Multi-touch",
        "android.hardware.uwb" to "UWB",
        "com.sec.feature.spen_usp" to "S Pen",
    )

    fun features(out: String): List<Feature> {
        val have = out.lines().map { it.removePrefix("feature:").substringBefore("=").trim() }.toSet()
        return featureLabels.map { (k, label) -> Feature(label, k in have) }
    }

    /** Plain names for the most common sensor types. */
    fun sensorLabel(type: String) = when (type.substringAfterLast('.')) {
        "accelerometer" -> t("Accelerometer", "Sensor gerak")
        "gyroscope" -> t("Gyroscope", "Giroskop")
        "magnetic_field" -> t("Compass", "Kompas")
        "light" -> t("Light", "Cahaya")
        "proximity" -> t("Proximity", "Jarak")
        "pressure" -> t("Barometer", "Tekanan udara")
        "gravity" -> t("Gravity", "Gravitasi")
        "linear_acceleration" -> t("Linear accel.", "Percepatan")
        "rotation_vector", "game_rotation_vector" -> t("Rotation", "Rotasi")
        "step_counter", "step_detector" -> t("Step counter", "Langkah kaki")
        "significant_motion" -> t("Significant motion", "Gerakan besar")
        "grip" -> t("Grip", "Genggaman")
        "hallIC" -> t("Flip cover", "Sarung flip")
        else -> type.substringAfterLast('.').replace('_', ' ')
    }
}
