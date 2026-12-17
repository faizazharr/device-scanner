/** One line of the inventory: technical value plus a one-sentence explanation for non-technical users. */
data class InfoRow(val label: String, val value: String, val hint: String = "")

data class InfoSection(val title: String, val glyph: String, val rows: List<InfoRow>)

data class Camera(
    val id: String, val facing: String, val megapixels: Double?, val aperture: String?, val focalMm: String?, val flash: Boolean, val ois: Boolean,
    /** Full sensor resolution for high-res sensors (e.g. 200 MP), which shoot binned photos by default. */
    val maxMegapixels: Double? = null,
    val role: String = "",
)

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
        val identity = InfoSection("Identitas", "🪪", listOf(
            InfoRow("Model", "${prop("ro.product.manufacturer")} ${prop("ro.product.model")}", "Nama resmi tipe HP."),
            InfoRow("Kode produk", prop("ril.product_code"), "Kode lengkap model, warna, dan negara tujuan penjualan."),
            InfoRow("Nomor seri", prop("ro.serialno"), "Sama dengan yang tertera di dus dan Settings > About phone."),
            InfoRow("Region (CSC)", prop("ro.csc.sales_code"), "XID = resmi Indonesia. Kode lain berarti HP dari luar negeri."),
            InfoRow("Tanggal produksi", board?.let { "${it.dayOfMonth}/${it.monthValue}/${it.year}" } ?: "-", "Tanggal mesin HP selesai dirakit di pabrik."),
            InfoRow("IMEI", "Tidak bisa dibaca lewat kabel", "Cek dengan menekan *#06# di HP, cocokkan dengan dus."),
        ))

        val patch = prop("ro.build.version.security_patch")
        val software = InfoSection("Sistem operasi", "⚙️", listOf(
            InfoRow("Android", "${prop("ro.build.version.release")} (SDK ${prop("ro.build.version.sdk")})", "Versi sistem Android."),
            InfoRow("One UI", oneUi ?: "-", "Versi tampilan khusus Samsung."),
            InfoRow("Firmware", prop("ro.build.PDA"), "Versi software resmi dari Samsung."),
            InfoRow("Patch keamanan", patch, "Makin baru makin aman dari virus dan pembobolan."),
            InfoRow("Android awal", "SDK ${prop("ro.product.first_api_level")}", "Versi Android saat HP pertama dijual."),
            InfoRow("Trade-in Mode", if (TradeIn.parse(raw["tradein"].orEmpty()) != null) "Tersedia" else "Tidak tersedia", "Mode cek HP bekas resmi Android 16. Memberi data baterai, umur penyimpanan, dan status FRP."),
            InfoRow("Data baterai resmi", if (BatteryProps.from(r).anyAvailable) "Tersedia" else "Tidak disediakan", "Data kesehatan baterai resmi Android 14+. Tergantung dukungan model."),
            InfoRow("Lama menyala", raw["uptime"]?.trim()?.split(" ")?.firstOrNull()?.toDoubleOrNull()?.let { uptime(it.toLong()) } ?: "-", "Waktu sejak HP terakhir dinyalakan ulang."),
        ))

        val knox = p["ro.boot.warranty_bit"]
        val vb = p["ro.boot.verifiedbootstate"]
        val security = InfoSection("Keamanan", "🛡", listOf(
            InfoRow("Knox", when (knox) { "0" -> "Utuh (0)"; "1" -> "Rusak (1)"; else -> "-" }, "Utuh berarti HP belum pernah di-root atau dipasang software tidak resmi."),
            InfoRow("Verified boot", when (vb) { "green" -> "Hijau (asli)"; "orange" -> "Oranye (terbuka)"; "yellow" -> "Kuning"; "red" -> "Merah"; else -> "-" }, "Hijau berarti sistem yang berjalan asli dari Samsung."),
            InfoRow("Bootloader", if (p["ro.boot.flash.locked"] == "1" || p["ro.boot.vbmeta.device_state"] == "locked") "Terkunci" else "Terbuka", "Terkunci itu normal dan aman."),
            InfoRow("Enkripsi", if (p["ro.crypto.state"] == "encrypted") "Aktif (${prop("ro.crypto.type")})" else "Tidak aktif", "Data di HP diacak sehingga tidak bisa dibaca orang lain jika HP hilang."),
            InfoRow("Versi Knox", prop("ro.config.knox"), "Versi sistem keamanan Samsung."),
        ))

        val cores = raw["cpus"]?.trim()?.substringAfter("-")?.toIntOrNull()?.plus(1)
        val maxGhz = raw["cpufreq"].orEmpty().lines().mapNotNull { it.trim().toLongOrNull()?.takeIf { f -> f > 0 } }.maxOrNull()?.let { "%.2f GHz".format(it / 1_000_000.0) }
        val gpu = raw["gpu"].orEmpty().substringAfter("GLES:", "").split(",").map { it.trim() }
        val mem = Regex("(\\w+):\\s+(\\d+) kB").findAll(raw["meminfo"].orEmpty()).associate { it.groupValues[1] to it.groupValues[2].toLong() }
        val ramTotal = mem["MemTotal"]?.let { Math.ceil(it / 1048576.0).toInt() }
        val ramFree = mem["MemAvailable"]?.let { "%.1f GB".format(it / 1048576.0) }
        val performance = InfoSection("Prosesor & memori", "🧠", listOf(
            InfoRow("Chipset", "${prop("ro.soc.manufacturer")} ${prop("ro.soc.model")} (${prop("ro.board.platform")})", "Otak utama HP."),
            InfoRow("Inti prosesor", cores?.let { "$it core" } ?: "-", "Makin banyak makin lancar menjalankan banyak aplikasi."),
            InfoRow("Kecepatan maksimal", maxGhz ?: "-", "Kecepatan tertinggi prosesor."),
            InfoRow("GPU", gpu.getOrNull(1) ?: "-", "Pengolah grafis untuk game dan video."),
            InfoRow("RAM", ramTotal?.let { "$it GB (tersedia $ramFree)" } ?: "-", "Memori kerja. Menentukan berapa aplikasi bisa terbuka sekaligus."),
            InfoRow("Arsitektur", prop("ro.product.cpu.abi"), "Jenis instruksi prosesor, 64-bit."),
        ))

        val display = raw["display"].orEmpty()
        val nits = Regex("mMaxLuminance=([\\d.]+)").find(display)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt()
        val screen = InfoSection("Layar", "📱", listOf(
            InfoRow("Resolusi", Regex("Physical size: (\\S+)").find(raw["wmsize"].orEmpty())?.groupValues?.get(1) ?: "-", "Jumlah titik gambar. Makin besar makin tajam."),
            InfoRow("Kerapatan", Regex("Physical density: (\\d+)").find(raw["density"].orEmpty())?.groupValues?.get(1)?.let { "$it dpi" } ?: "-", "Seberapa rapat titik gambar."),
            InfoRow("Refresh rate", Components.maxRefreshRate(display)?.let { "hingga $it Hz" } ?: "-", "Makin tinggi makin halus saat scroll."),
            InfoRow("Kecerahan HDR", nits?.let { "$it nits" } ?: "-", "Seberapa terang layar untuk video HDR."),
        ))

        val b = r.battery
        val design = Regex("Estimated battery capacity: (\\d+)").find(raw["batterystats"].orEmpty())?.groupValues?.get(1)?.toInt()
        val battery = InfoSection("Baterai", "🔋", listOf(
            InfoRow("Kapasitas desain", design?.let { "$it mAh" } ?: "-", "Kapasitas baterai saat baru dari pabrik."),
            InfoRow("Estimasi sekarang", r.estimatedCapacityMah?.let { "± $it mAh" } ?: "-", "Perkiraan isi penuh saat ini, dihitung dari data pengisian."),
            InfoRow("Kesehatan (ASOC)", b["mSavedBatteryAsoc"]?.let { "$it%" } ?: "-", "Sisa kemampuan baterai dibanding saat baru. Di bawah 80% mulai cepat habis."),
            InfoRow("Suhu tertinggi tercatat", b["mSavedBatteryMaxTemp"]?.toIntOrNull()?.let { "%.1f °C".format(it / 10.0) } ?: "-", "Di atas 60 °C bisa merusak baterai."),
            InfoRow("Tanggal produksi baterai", Components.parseDate(b["LLB CAL"])?.let { "${it.dayOfMonth}/${it.monthValue}/${it.year}" } ?: "-", "Harus dekat dengan tanggal produksi HP jika baterai belum pernah diganti."),
            InfoRow("Sumber daya", when { b["AC powered"] == "true" -> "Charger"; b["USB powered"] == "true" -> "USB"; b["Wireless powered"] == "true" -> "Wireless"; else -> "Baterai" }, "Dari mana HP mendapat daya sekarang."),
            InfoRow("Fast charging", if (b["Adaptive Fast Charging Settings"] == "true") "Aktif" else "Mati", "Pengisian cepat."),
            InfoRow("Teknologi", b["technology"] ?: "-", "Jenis sel baterai."),
        ))

        val storageInfo = Regex("Data-Free: (\\d+)K / (\\d+)K total").find(raw["diskstats"].orEmpty())
        val sysFree = Regex("System-Free: (\\d+)K / (\\d+)K total").find(raw["diskstats"].orEmpty())
        val storage = InfoSection("Penyimpanan", "💾", listOf(
            InfoRow("Data pengguna", storageInfo?.let { "${it.groupValues[1].toLong() / 1048576} GB bebas dari ${it.groupValues[2].toLong() / 1048576} GB" } ?: "-", "Tempat foto, video, dan aplikasi."),
            InfoRow("Sistem", sysFree?.let { "${it.groupValues[2].toLong() / 1048576} GB" } ?: "-", "Ruang untuk Android, terkunci dan selalu penuh. Normal."),
            InfoRow("Kartu memori", if (p["ro.build.characteristics"]?.contains("nosdcard") == true) "Tidak didukung" else "Didukung", "Slot microSD."),
            InfoRow("Aplikasi terpasang", raw["apps_user"]?.trim()?.let { "$it dari pengguna, ${raw["apps_all"]?.trim()} total" } ?: "-", "Aplikasi bawaan ikut dihitung di total."),
        ))

        val wifiOn = raw["wifi"].orEmpty().contains("Wi-Fi is enabled")
        val connectivity = InfoSection("Konektivitas", "📡", listOf(
            InfoRow("Wi-Fi", if (wifiOn) "Menyala" else "Mati", "Internet tanpa kabel."),
            InfoRow("Bluetooth", if (raw["bluetooth"]?.trim() == "1") "Menyala" else "Mati", "Untuk earphone, jam pintar, dan berbagi file."),
            InfoRow("NFC", raw["nfc"]?.substringAfter("State:")?.trim()?.let { if (it == "on") "Menyala" else "Mati" } ?: "-", "Untuk tap kartu e-money dan bayar."),
            InfoRow("Lokasi (GPS)", when (raw["location"]?.trim()) { "0" -> "Mati"; null, "" -> "-"; else -> "Menyala" }, "Untuk peta dan ojek online."),
            InfoRow("Mode USB", raw["usb"]?.substringAfter("=")?.trim()?.ifBlank { null } ?: "-", "Fungsi kabel USB saat ini. MTP = transfer file."),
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
            Spec("📱", "Layar", inches?.let { "%.1f inci".format(it) } ?: "-", hz?.let { if (it >= 90) "$it Hz, gerakan halus" else "$it Hz" } ?: ""),
            Spec("🧠", "Prosesor", chipNames[model] ?: model ?: "-", listOfNotNull(cores?.let { "$it inti" }, ghz).joinToString(", ")),
            Spec("⚡", "RAM", ramKb?.let { "${Math.ceil(it / 1048576.0).toInt()} GB" } ?: "-", "memori kerja aplikasi"),
            Spec("💾", "Penyimpanan", disk?.let { "${marketedGb(it[2].toLong() / 1048576)} GB" } ?: "-", disk?.let { "sisa ${it[1].toLong() / 1048576} GB" } ?: ""),
            Spec("🔋", "Baterai", design?.let { "$it mAh" } ?: "-", r.battery["mSavedBatteryAsoc"]?.let { "kesehatan $it%" } ?: ""),
            cams.mapNotNull { it.maxMegapixels }.maxOrNull().let { full ->
                val main = cams.firstOrNull { it.facing == "Belakang" }?.megapixels
                when {
                    cams.isEmpty() -> Spec("📷", "Kamera", "-", "")
                    full != null -> Spec("📷", "Kamera", "%.0f MP".format(full), "${cams.size} kamera, sensor resolusi tinggi")
                    else -> Spec("📷", "Kamera", "${cams.size} kamera", main?.let { "utama %.0f MP".format(it) } ?: "")
                }
            },
            Spec("🤖", "Sistem", "Android ${p["ro.build.version.release"] ?: "-"}", oneUi ?: ""),
            Spec("🗓", "Umur HP", board?.let { Components.age(it, today).replace(" tahun", " thn").replace(" bulan", " bln") } ?: "-", board?.let { "dibuat ${it.monthValue}/${it.year}" } ?: ""),
        )
    }

    fun uptime(seconds: Long): String {
        val d = seconds / 86400; val h = seconds % 86400 / 3600; val m = seconds % 3600 / 60
        return if (d > 0) "$d hari $h jam" else "$h jam $m menit"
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
                facing = Regex("Facing: (\\w+)").find(block)?.groupValues?.get(1)?.let { if (it == "Front") "Depan" else "Belakang" } ?: "-",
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
        val main = cams.firstOrNull { it.facing == "Belakang" }?.let(::focal)
        return cams.map { c ->
            val f = focal(c)
            val role = when {
                c.facing == "Depan" -> "Selfie"
                main == null || f == null -> ""
                f < main * 0.6 -> "Ultra-wide"
                f > main * 1.8 -> "Zoom ±%.0fx".format(f / main)
                else -> "Utama"
            }
            c.copy(role = role)
        }
    }

    private val featureLabels = linkedMapOf(
        "android.hardware.telephony" to "Telepon & SIM",
        "android.hardware.telephony.ims" to "VoLTE",
        "android.hardware.wifi" to "Wi-Fi",
        "android.hardware.wifi.direct" to "Wi-Fi Direct",
        "android.hardware.bluetooth_le" to "Bluetooth LE",
        "android.hardware.nfc" to "NFC",
        "android.hardware.location.gps" to "GPS",
        "android.hardware.fingerprint" to "Sidik jari",
        "android.hardware.camera.flash" to "Flash kamera",
        "android.hardware.sensor.compass" to "Kompas",
        "android.hardware.sensor.barometer" to "Barometer",
        "android.hardware.usb.host" to "USB OTG",
        "android.hardware.microphone" to "Mikrofon",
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
        "accelerometer" -> "Sensor gerak"
        "gyroscope" -> "Giroskop"
        "magnetic_field" -> "Kompas"
        "light" -> "Cahaya"
        "proximity" -> "Jarak"
        "pressure" -> "Tekanan udara"
        "gravity" -> "Gravitasi"
        "linear_acceleration" -> "Percepatan"
        "rotation_vector", "game_rotation_vector" -> "Rotasi"
        "step_counter", "step_detector" -> "Langkah kaki"
        "significant_motion" -> "Gerakan besar"
        "grip" -> "Genggaman"
        "hallIC" -> "Sarung flip"
        else -> type.substringAfterLast('.').replace('_', ' ')
    }
}
