/**
 * "Keamanan & pembajakan": indicators of spyware, stalkerware and remote-control apps, read without root.
 * This is not an antivirus: it cannot read app files, only settings, permissions and package lists.
 * Nothing on the phone is changed.
 */
object Security {
    /** Package -> product name, from AssoEchap/stalkerware-indicators (CC-BY 4.0), bundled as a resource. */
    val stalkerware: Map<String, String> by lazy {
        Thread.currentThread().contextClassLoader.getResourceAsStream("stalkerware.tsv")?.bufferedReader()?.useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        } ?: emptyMap()
    }

    private val trustedInstallers = setOf("com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket", "com.xiaomi.market", "com.heytap.market")
    private val rootApps = setOf("com.topjohnwu.magisk", "eu.chainfire.supersu", "com.kingroot.kinguser", "me.weishu.kernelsu", "io.github.huskydg.magisk")
    private fun isSystemish(pkg: String) = pkg.startsWith("com.android.") || pkg.startsWith("com.google.android.") || pkg.startsWith("com.samsung.") || pkg.startsWith("com.sec.") || pkg == "android"

    /** "pkg/component:pkg2/component2" settings value -> package names. */
    fun componentPackages(v: String?) = v.orEmpty().trim().takeIf { it.isNotEmpty() && it != "null" }
        ?.split(':')?.map { it.substringBefore('/') }?.filter { it.isNotBlank() }?.distinct() ?: emptyList()

    /** `pm list packages -3 -i` -> package to installer (null when unknown, e.g. sideloaded). */
    fun installers(out: String) = Regex("package:(\\S+)\\s+installer=(\\S+)").findAll(out)
        .associate { it.groupValues[1] to it.groupValues[2].takeIf { i -> i != "null" } }

    fun checks(r: ScanResult): List<Check> {
        val raw = r.raw
        val all = raw["packages"].orEmpty().lines().map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() }.toSet()
        val third = installers(raw["installers"].orEmpty())
        val launcherPkgs = raw["launcher"].orEmpty().lines().mapNotNull { it.trim().substringBefore('/', "").ifEmpty { null } }.toSet()
        val out = mutableListOf<Check>()

        // 1. Known stalkerware / spy apps (exact package match).
        if (all.isEmpty()) out += Check("Aplikasi penyadap dikenal", Severity.UNKNOWN, "Daftar aplikasi tidak terbaca. Scan ulang.", Confidence.LEMAH)
        else {
            val hits = all.mapNotNull { p -> stalkerware[p]?.let { "$it ($p)" } }
            out += if (hits.isNotEmpty()) Check(
                "Aplikasi penyadap dikenal", Severity.BAD,
                "Terpasang aplikasi penyadap yang dikenal: ${hits.joinToString()}. Aplikasi ini bisa membaca chat, lokasi, dan foto tanpa sepengetahuan pemilik.",
                Confidence.PASTI,
                "Cabut izin admin dan aksesibilitasnya dulu, lalu hapus lewat Settings > Apps. Jika HP milik orang lain, beri tahu pemiliknya.",
            ) else Check("Aplikasi penyadap dikenal", Severity.OK, "Tidak ada dari ${stalkerware.size} aplikasi penyadap yang dikenal.", Confidence.KUAT)
        }

        // 2. Accessibility services: the main door for remote-control and banking malware.
        val a11y = componentPackages(raw["a11y"]).filterNot(::isSystemish)
        out += if (a11y.isNotEmpty()) Check(
            "Izin aksesibilitas", Severity.WARN,
            "Aplikasi ini bisa melihat dan mengendalikan layar: ${a11y.joinToString()}. Wajar jika memang dipasang sendiri (misalnya mirroring), berbahaya jika tidak dikenal.",
            Confidence.LEMAH, "Settings > Accessibility > Installed apps, matikan yang tidak dikenal.",
        ) else Check("Izin aksesibilitas", Severity.OK, "Tidak ada aplikasi pihak ketiga yang bisa mengendalikan layar.", Confidence.KUAT)

        // 3. Notification listeners: can read every chat/OTP notification.
        val notif = componentPackages(raw["notif_listeners"]).filterNot(::isSystemish)
        if (notif.isNotEmpty()) out += Check(
            "Pembaca notifikasi", Severity.WARN,
            "Aplikasi ini bisa membaca semua notifikasi, termasuk chat dan kode OTP: ${notif.joinToString()}.",
            Confidence.LEMAH, "Settings > Notifications > Device & app notifications, matikan yang tidak dikenal.",
        )

        // 4. Apps installed outside official stores, and hidden ones among them.
        if (third.isNotEmpty()) {
            val outside = third.filterValues { it == null || it !in trustedInstallers }.keys.filterNot(::isSystemish)
            val hidden = outside.filter { launcherPkgs.isNotEmpty() && it !in launcherPkgs }
            out += when {
                hidden.isNotEmpty() -> Check(
                    "Aplikasi tersembunyi", Severity.WARN,
                    "${hidden.size} aplikasi dari luar Play Store tidak punya ikon di layar: ${hidden.take(8).joinToString()}${if (hidden.size > 8) ", ..." else ""}. Penyadap sering bersembunyi seperti ini, tapi plugin dan add-on juga begitu.",
                    Confidence.LEMAH, "Cek di Settings > Apps. Hapus yang tidak dikenal pemilik HP.",
                )
                outside.isNotEmpty() -> Check("Aplikasi dari luar Play Store", Severity.OK, "${outside.size} aplikasi dipasang dari luar toko resmi, semuanya punya ikon dan terlihat.", Confidence.LEMAH)
                else -> Check("Asal aplikasi", Severity.OK, "Semua aplikasi dipasang dari Play Store atau Galaxy Store.", Confidence.KUAT)
            }
        }

        // 5. Overlay and install-unknown-apps permissions held by third-party apps.
        val overlay = raw["overlay"].orEmpty().lines().map { it.trim() }.filter { it in third.keys }
        val installs = raw["unknown_sources"].orEmpty().lines().map { it.trim() }.filter { it in third.keys }
        if (installs.isNotEmpty()) out += Check(
            "Izin memasang aplikasi lain", Severity.WARN,
            "Aplikasi ini boleh memasang aplikasi lain tanpa toko resmi: ${installs.joinToString()}.",
            Confidence.LEMAH, "Settings > Apps > Special access > Install unknown apps, matikan yang tidak perlu.",
        )
        if (overlay.size > 0) out += Check(
            "Tampil di atas aplikasi lain", Severity.OK,
            "${overlay.size} aplikasi boleh tampil di atas aplikasi lain (misalnya bubble chat). Wajar, kecuali aplikasinya tidak dikenal.",
            Confidence.LEMAH,
        )

        // 6. Traffic interception: global proxy or active VPN.
        val proxy = raw["proxy"]?.trim()?.takeIf { it.isNotEmpty() && it != "null" && it != ":0" }
        val vpn = raw["vpn"].orEmpty().isNotBlank()
        out += when {
            proxy != null -> Check("Penyadapan internet", Severity.BAD, "Internet HP dialihkan lewat proxy $proxy. Lalu lintas data bisa diintip.", Confidence.PASTI,
                "Settings > Connections > Wi-Fi > (jaringan) > Proxy: None. Jika tetap muncul, minta teknisi menghapusnya.")
            vpn -> Check("Penyadapan internet", Severity.WARN, "VPN sedang aktif. Wajar jika dipasang pemilik, berbahaya jika tidak dikenal.", Confidence.KUAT,
                "Settings > Connections > More connection settings > VPN, putuskan yang tidak dikenal.")
            else -> Check("Penyadapan internet", Severity.OK, "Tidak ada proxy atau VPN yang mengalihkan internet.", Confidence.KUAT)
        }

        // 7. Root.
        val root = all.filter { it in rootApps } + listOfNotNull("su".takeIf { raw["su"].orEmpty().trim().startsWith("/") })
        out += if (root.isNotEmpty() || r.props["ro.boot.verifiedbootstate"] == "orange") Check(
            "Akses root", Severity.BAD, "HP di-root atau sistemnya terbuka (${root.joinToString().ifBlank { "verified boot oranye" }}). Aplikasi jahat bisa mengambil alih penuh.", Confidence.PASTI,
            "Bawa ke service center untuk flash ulang firmware resmi.",
        ) else Check("Akses root", Severity.OK, "Tidak ada tanda root.", Confidence.KUAT)

        // 8. Debug switches: harmless while scanning, risky if left on.
        val wifiDebug = raw["adb_wifi"]?.trim() == "1"
        out += if (wifiDebug) Check("Debug lewat Wi-Fi", Severity.WARN, "Wireless debugging menyala. Orang di jaringan yang sama bisa mencoba mengakses HP.", Confidence.PASTI,
            "Settings > Developer options > matikan Wireless debugging.")
        else Check("Mode pengembang", Severity.OK, "USB debugging menyala untuk scan ini. Matikan lagi setelah selesai di Settings > Developer options.", Confidence.PASTI)

        // 9. Play Protect.
        when (raw["play_protect"]?.trim()) {
            "-1", "0" -> out += Check("Google Play Protect", Severity.WARN, "Pemindaian aplikasi oleh Google dimatikan.", Confidence.LEMAH, "Play Store > Profil > Play Protect > nyalakan Scan apps.")
            "1" -> out += Check("Google Play Protect", Severity.OK, "Pemindaian aplikasi oleh Google aktif.", Confidence.LEMAH)
        }
        return out
    }

    fun component(r: ScanResult): Component {
        val checks = checks(r)
        val worst = checks.maxOfOrNull { it.severity }?.takeIf { it != Severity.UNKNOWN } ?: Severity.UNKNOWN
        val summary = when (worst) {
            Severity.BAD -> checks.first { it.severity == Severity.BAD }.text
            Severity.WARN -> "Tidak ada penyadap yang dikenal, tapi ada ${checks.count { it.severity == Severity.WARN }} izin atau aplikasi yang perlu dicek pemilik HP."
            Severity.OK -> "Tidak ditemukan tanda virus, penyadap, atau aplikasi pembajak."
            Severity.UNKNOWN -> "Data aplikasi tidak terbaca. Scan ulang."
        }
        val conf = checks.filter { it.severity == worst }.minOfOrNull { it.confidence.ordinal }?.let { Confidence.entries[it] } ?: Confidence.LEMAH
        return Component(
            "Keamanan & pembajakan", "🦠", worst, summary, conf,
            linkedMapOf(
                "Batasan" to "Bukan antivirus penuh. Tanpa root, isi file aplikasi tidak bisa dipindai; yang dicek adalah izin, pengaturan, dan daftar aplikasi.",
                "Daftar penyadap" to "AssoEchap stalkerware-indicators (CC-BY 4.0), ${stalkerware.size} paket",
            ),
            checks,
        )
    }
}
