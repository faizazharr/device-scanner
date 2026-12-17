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
        val spyTitle = t("Known stalkerware", "Aplikasi penyadap dikenal")
        if (all.isEmpty()) out += Check(spyTitle, Severity.UNKNOWN, t("Package list could not be read. Scan again.", "Daftar aplikasi tidak terbaca. Scan ulang."), Confidence.LEMAH, id = "stalkerware")
        else {
            val hits = all.mapNotNull { p -> stalkerware[p]?.let { "$it ($p)" } }
            out += if (hits.isNotEmpty()) Check(
                spyTitle, Severity.BAD,
                t("Known spyware installed: ${hits.joinToString()}. These apps can read chats, location, and photos without the owner's knowledge.", "Terpasang aplikasi penyadap yang dikenal: ${hits.joinToString()}. Aplikasi ini bisa membaca chat, lokasi, dan foto tanpa sepengetahuan pemilik."),
                Confidence.PASTI,
                t("Revoke its device admin and accessibility permissions first, then uninstall via Settings > Apps. If the phone belongs to someone else, alert the owner.", "Cabut izin admin dan aksesibilitasnya dulu, lalu hapus lewat Settings > Apps. Jika HP milik orang lain, beri tahu pemiliknya."),
                id = "stalkerware",
            ) else Check(spyTitle, Severity.OK, t("None of the ${stalkerware.size} known stalkerware apps were found.", "Tidak ada dari ${stalkerware.size} aplikasi penyadap yang dikenal."), Confidence.KUAT, id = "stalkerware")
        }

        // 2. Accessibility services: the main door for remote-control and banking malware.
        val a11y = componentPackages(raw["a11y"]).filterNot(::isSystemish)
        val a11yTitle = t("Accessibility services", "Izin aksesibilitas")
        out += if (a11y.isNotEmpty()) Check(
            a11yTitle, Severity.WARN,
            t("These apps can view and control the screen: ${a11y.joinToString()}. Normal if intentionally installed (e.g. mirroring), dangerous if unfamiliar.", "Aplikasi ini bisa melihat dan mengendalikan layar: ${a11y.joinToString()}. Wajar jika memang dipasang sendiri (misalnya mirroring), berbahaya jika tidak dikenal."),
            Confidence.LEMAH,
            t("Settings > Accessibility > Installed apps, turn off anything unfamiliar.", "Settings > Accessibility > Installed apps, matikan yang tidak dikenal."),
            id = "a11y",
        ) else Check(a11yTitle, Severity.OK, t("No third-party apps have screen-control access.", "Tidak ada aplikasi pihak ketiga yang bisa mengendalikan layar."), Confidence.KUAT, id = "a11y")

        // 3. Notification listeners: can read every chat/OTP notification.
        val notif = componentPackages(raw["notif_listeners"]).filterNot(::isSystemish)
        if (notif.isNotEmpty()) out += Check(
            t("Notification listeners", "Pembaca notifikasi"), Severity.WARN,
            t("These apps can read all notifications, including chats and OTP codes: ${notif.joinToString()}.", "Aplikasi ini bisa membaca semua notifikasi, termasuk chat dan kode OTP: ${notif.joinToString()}."),
            Confidence.LEMAH,
            t("Settings > Notifications > Device & app notifications, turn off anything unfamiliar.", "Settings > Notifications > Device & app notifications, matikan yang tidak dikenal."),
            id = "notif",
        )

        // 4. Apps installed outside official stores, and hidden ones among them.
        if (third.isNotEmpty()) {
            val outside = third.filterValues { it == null || it !in trustedInstallers }.keys.filterNot(::isSystemish)
            val hidden = outside.filter { launcherPkgs.isNotEmpty() && it !in launcherPkgs }
            out += when {
                hidden.isNotEmpty() -> Check(
                    t("Hidden apps", "Aplikasi tersembunyi"), Severity.WARN,
                    t("${hidden.size} apps installed outside official stores have no launcher icon: ${hidden.take(8).joinToString()}${if (hidden.size > 8) ", ..." else ""}. Spyware often hides like this, though plugins and add-ons do too.", "${hidden.size} aplikasi dari luar Play Store tidak punya ikon di layar: ${hidden.take(8).joinToString()}${if (hidden.size > 8) ", ..." else ""}. Penyadap sering bersembunyi seperti ini, tapi plugin dan add-on juga begitu."),
                    Confidence.LEMAH,
                    t("Check Settings > Apps. Uninstall anything unfamiliar to the owner.", "Cek di Settings > Apps. Hapus yang tidak dikenal pemilik HP."),
                    id = "hidden_apps",
                )
                outside.isNotEmpty() -> Check(t("Sideloaded apps", "Aplikasi dari luar Play Store"), Severity.OK, t("${outside.size} apps were installed outside official stores; all have visible icons.", "${outside.size} aplikasi dipasang dari luar toko resmi, semuanya punya ikon dan terlihat."), Confidence.LEMAH, id = "hidden_apps")
                else -> Check(t("App sources", "Asal aplikasi"), Severity.OK, t("All apps were installed from Play Store or Galaxy Store.", "Semua aplikasi dipasang dari Play Store atau Galaxy Store."), Confidence.KUAT, id = "hidden_apps")
            }
        }

        // 5. Overlay and install-unknown-apps permissions held by third-party apps.
        val overlay = raw["overlay"].orEmpty().lines().map { it.trim() }.filter { it in third.keys }
        val installs = raw["unknown_sources"].orEmpty().lines().map { it.trim() }.filter { it in third.keys }
        if (installs.isNotEmpty()) out += Check(
            t("Install unknown apps", "Izin memasang aplikasi lain"), Severity.WARN,
            t("These apps can install other apps outside official stores: ${installs.joinToString()}.", "Aplikasi ini boleh memasang aplikasi lain tanpa toko resmi: ${installs.joinToString()}."),
            Confidence.LEMAH,
            t("Settings > Apps > Special access > Install unknown apps, disable unnecessary entries.", "Settings > Apps > Special access > Install unknown apps, matikan yang tidak perlu."),
            id = "unknown_sources",
        )
        if (overlay.isNotEmpty()) out += Check(
            t("Draw over other apps", "Tampil di atas aplikasi lain"), Severity.OK,
            t("${overlay.size} apps can display over other apps (e.g. chat bubbles). Normal unless unfamiliar.", "${overlay.size} aplikasi boleh tampil di atas aplikasi lain (misalnya bubble chat). Wajar, kecuali aplikasinya tidak dikenal."),
            Confidence.LEMAH,
            id = "overlay",
        )

        // 6. Traffic interception: global proxy or active VPN.
        val proxy = raw["proxy"]?.trim()?.takeIf { it.isNotEmpty() && it != "null" && it != ":0" }
        val vpn = raw["vpn"].orEmpty().isNotBlank()
        val trafficTitle = t("Traffic interception", "Penyadapan internet")
        out += when {
            proxy != null -> Check(trafficTitle, Severity.BAD, t("Internet traffic is routed through proxy $proxy. Data could be inspected.", "Internet HP dialihkan lewat proxy $proxy. Lalu lintas data bisa diintip."), Confidence.PASTI,
                t("Settings > Connections > Wi-Fi > (network) > Proxy: None. If it persists, have a technician remove it.", "Settings > Connections > Wi-Fi > (jaringan) > Proxy: None. Jika tetap muncul, minta teknisi menghapusnya."), id = "traffic")
            vpn -> Check(trafficTitle, Severity.WARN, t("A VPN is active. Normal if installed by the owner, risky if unfamiliar.", "VPN sedang aktif. Wajar jika dipasang pemilik, berbahaya jika tidak dikenal."), Confidence.KUAT,
                t("Settings > Connections > More connection settings > VPN, disconnect anything unfamiliar.", "Settings > Connections > More connection settings > VPN, putuskan yang tidak dikenal."), id = "traffic")
            else -> Check(trafficTitle, Severity.OK, t("No proxy or VPN is redirecting internet traffic.", "Tidak ada proxy atau VPN yang mengalihkan internet."), Confidence.KUAT, id = "traffic")
        }

        // 7. Root.
        val root = all.filter { it in rootApps } + listOfNotNull("su".takeIf { raw["su"].orEmpty().trim().startsWith("/") })
        val rootTitle = t("Root access", "Akses root")
        out += if (root.isNotEmpty() || r.props["ro.boot.verifiedbootstate"] == "orange") Check(
            rootTitle, Severity.BAD, t("Phone is rooted or unlocked (${root.joinToString().ifBlank { t("orange verified boot", "verified boot oranye") }}). Malicious apps can take full control.", "HP di-root atau sistemnya terbuka (${root.joinToString().ifBlank { "verified boot oranye" }}). Aplikasi jahat bisa mengambil alih penuh."), Confidence.PASTI,
            t("Visit an authorized service center to re-flash official firmware.", "Bawa ke service center untuk flash ulang firmware resmi."), id = "root",
        ) else Check(rootTitle, Severity.OK, t("No signs of root.", "Tidak ada tanda root."), Confidence.KUAT, id = "root")

        // 8. Debug switches: harmless while scanning, risky if left on.
        val wifiDebug = raw["adb_wifi"]?.trim() == "1"
        out += if (wifiDebug) Check(t("Wireless debugging", "Debug lewat Wi-Fi"), Severity.WARN, t("Wireless debugging is enabled. Others on the same network may attempt to access the phone.", "Wireless debugging menyala. Orang di jaringan yang sama bisa mencoba mengakses HP."), Confidence.PASTI,
            t("Settings > Developer options > turn off Wireless debugging.", "Settings > Developer options > matikan Wireless debugging."), id = "debug")
        else Check(t("Developer mode", "Mode pengembang"), Severity.OK, t("USB debugging is on for this scan. Turn it off afterward in Settings > Developer options.", "USB debugging menyala untuk scan ini. Matikan lagi setelah selesai di Settings > Developer options."), Confidence.PASTI, id = "debug")

        // 9. Play Protect.
        when (raw["play_protect"]?.trim()) {
            "-1", "0" -> out += Check("Google Play Protect", Severity.WARN, t("Google app scanning is turned off.", "Pemindaian aplikasi oleh Google dimatikan."), Confidence.LEMAH, t("Play Store > Profile > Play Protect > turn on Scan apps.", "Play Store > Profil > Play Protect > nyalakan Scan apps."), id = "play_protect")
            "1" -> out += Check("Google Play Protect", Severity.OK, t("Google app scanning is active.", "Pemindaian aplikasi oleh Google aktif."), Confidence.LEMAH, id = "play_protect")
        }
        return out
    }

    fun component(r: ScanResult): Component {
        val checks = checks(r)
        val worst = checks.maxOfOrNull { it.severity }?.takeIf { it != Severity.UNKNOWN } ?: Severity.UNKNOWN
        val summary = when (worst) {
            Severity.BAD -> checks.first { it.severity == Severity.BAD }.text
            Severity.WARN -> t("No known spyware found, but ${checks.count { it.severity == Severity.WARN }} permission or app items should be reviewed by the owner.", "Tidak ada penyadap yang dikenal, tapi ada ${checks.count { it.severity == Severity.WARN }} izin atau aplikasi yang perlu dicek pemilik HP.")
            Severity.OK -> t("No signs of spyware, stalkerware, or hijacking apps found.", "Tidak ditemukan tanda virus, penyadap, atau aplikasi pembajak.")
            Severity.UNKNOWN -> t("App data could not be read. Scan again.", "Data aplikasi tidak terbaca. Scan ulang.")
        }
        val conf = checks.filter { it.severity == worst }.minOfOrNull { it.confidence.ordinal }?.let { Confidence.entries[it] } ?: Confidence.LEMAH
        return Component(
            t("Security & hijacking", "Keamanan & pembajakan"), "🦠", worst, summary, conf,
            linkedMapOf(
                t("Limitation", "Batasan") to t("Not a full antivirus. Without root, APK file contents cannot be scanned; only permissions, settings, and package lists are checked.", "Bukan antivirus penuh. Tanpa root, isi file aplikasi tidak bisa dipindai; yang dicek adalah izin, pengaturan, dan daftar aplikasi."),
                t("Indicator list", "Daftar penyadap") to t("AssoEchap stalkerware-indicators (CC-BY 4.0), ${stalkerware.size} packages", "AssoEchap stalkerware-indicators (CC-BY 4.0), ${stalkerware.size} paket"),
            ),
            checks,
            id = "security",
        )
    }
}
