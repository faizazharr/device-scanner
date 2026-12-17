import dadb.Dadb
import dadb.adbserver.AdbServer
import java.io.DataInputStream
import java.net.Socket

/** One line of `adb devices`: serial plus state (device, unauthorized, offline, no permissions...). */
data class DeviceEntry(val serial: String, val state: String) {
    val ready get() = state == "device"
    val stateLabel get() = when (state) {
        "device" -> t("Ready (USB debugging authorized)", "Siap (USB debugging diizinkan)")
        "unauthorized" -> t("Not authorized: tap 'Allow' on the phone", "Belum diizinkan: ketuk 'Izinkan' di HP")
        "offline" -> t("Offline: unplug and reconnect the cable", "Offline: cabut-colok kabel")
        "no permissions" -> t("Computer lacks USB permission: try another cable or port", "Komputer belum diberi izin USB: coba kabel atau port lain")
        "recovery", "sideload" -> t("Phone is in recovery mode: reboot normally", "HP sedang di mode recovery: nyalakan ulang HP secara normal")
        "authorizing", "connecting" -> t("Connecting...", "Sedang menghubungkan...")
        else -> t("Unknown state ($state): unplug and reconnect the cable", "Status tidak dikenal ($state): cabut-colok kabel")
    }
}

data class ScanResult(
    val identity: Map<String, String>,
    val props: Map<String, String>,
    val battery: Map<String, String>,
    /** Raw shell output per probe key (see Adb.probes). */
    val raw: Map<String, String>,
    val estimatedCapacityMah: Int?,
    /** adb serial used for follow-up actions (e.g. the fingerprint test). */
    val serial: String = "",
)

object Log {
    val listeners = mutableListOf<(String) -> Unit>()
    fun d(msg: String) {
        val line = "${java.time.LocalTime.now().withNano(0)}  $msg"
        println(line)
        listeners.forEach { it(line) }
    }
}

object Adb {
    /** Asks the local adb server (started by `adb`/dadb) for every attached device with its state. */
    fun listDevices(): List<DeviceEntry> {
        // listDadbs() starts the server but hides unauthorized/offline devices, so we read host:devices ourselves.
        ensureServer()
        val raw = Socket("localhost", 5037).use { s ->
            s.getOutputStream().apply { write("000chost:devices".toByteArray()); flush() }
            val input = DataInputStream(s.getInputStream())
            val status = String(ByteArray(4).also { input.readFully(it) })
            check(status == "OKAY") { "adb server menjawab $status" }
            val len = String(ByteArray(4).also { input.readFully(it) }).toInt(16)
            String(ByteArray(len).also { input.readFully(it) })
        }
        return parseDevices(raw)
    }

    class AdbMissing : Exception("adb not found")

    /**
     * Apps opened from Finder get a bare PATH and no ANDROID_HOME, so dadb's own lookup misses adb.
     * We look in the usual install places and start the server ourselves.
     */
    private fun findAdb(): java.io.File? {
        val home = System.getProperty("user.home")
        return listOfNotNull(
            System.getenv("ANDROID_HOME")?.let { "$it/platform-tools/adb" },
            System.getenv("ANDROID_SDK_ROOT")?.let { "$it/platform-tools/adb" },
            "$home/Library/Android/sdk/platform-tools/adb",
            "/opt/homebrew/bin/adb",
            "/usr/local/bin/adb",
        ).map { java.io.File(it) }.firstOrNull { it.canExecute() }
    }

    private fun serverRunning() = runCatching { Socket("localhost", 5037).close() }.isSuccess

    fun ensureServer() {
        if (serverRunning()) return
        val adb = findAdb() ?: throw AdbMissing()
        Log.d("Menyalakan adb server: $adb")
        ProcessBuilder(adb.absolutePath, "start-server").redirectErrorStream(true).start().waitFor()
    }

    fun parseDevices(raw: String) = raw.lines()
        .filter { it.isNotBlank() }
        .mapNotNull { line -> line.split("\t").takeIf { it.size == 2 }?.let { DeviceEntry(it[0], it[1]) } }

    private val identityProps = linkedMapOf(
        "Merek" to "ro.product.manufacturer",
        "Model" to "ro.product.model",
        "Kode produk" to "ro.product.name",
        "Android" to "ro.build.version.release",
        "SDK" to "ro.build.version.sdk",
        "Build" to "ro.build.display.id",
        "Patch keamanan" to "ro.build.version.security_patch",
        "CSC" to "ro.csc.sales_code",
        "Knox warranty bit" to "ro.boot.warranty_bit",
        "Bootloader" to "ro.boot.bootloader",
    )

    /** Every read-only command we run; all work over plain ADB shell without root. */
    val probes = linkedMapOf(
        "camera" to "dumpsys media.camera",
        "sensors" to "dumpsys sensorservice",
        "display" to "dumpsys display",
        "fingerprint" to "dumpsys fingerprint",
        "diskstats" to "dumpsys diskstats",
        "meminfo" to "cat /proc/meminfo",
        "wifi" to "dumpsys wifi",
        "bluetooth" to "settings get global bluetooth_on",
        "telephony" to "dumpsys telephony.registry",
        "wmsize" to "wm size",
        "density" to "wm density",
        "cpus" to "cat /sys/devices/system/cpu/possible",
        "cpufreq" to "cat /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq",
        "gpu" to "dumpsys SurfaceFlinger | grep -m1 GLES:",
        "batterystats" to "dumpsys batterystats | grep -m1 'Estimated battery capacity'",
        "features" to "pm list features",
        "nfc" to "dumpsys nfc 2>/dev/null | grep -m1 'State:'",
        "location" to "settings get secure location_mode",
        "usb" to "dumpsys usb | grep -m1 current_functions",
        "apps_user" to "pm list packages -3 | wc -l",
        "apps_all" to "pm list packages | wc -l",
        "uptime" to "cat /proc/uptime",
        "device_policy" to "dumpsys device_policy",
        "owners" to "cmd device_policy list-owners 2>/dev/null",
        "roles" to "for r in FINANCED_DEVICE_KIOSK SYSTEM_SUPERVISION DEVICE_POLICY_MANAGEMENT_ROLE_HOLDER; do echo \$r=\$(cmd role get-role-holders android.app.role.\$r 2>/dev/null | tr '\\n' ','); done",
        // Keep only the active users & global device-policy restrictions; redact user display names.
        "users" to "dumpsys user 2>/dev/null | sed -n '1,/^User types/p' | sed -E 's/UserInfo\\{([0-9]+):[^:]*:([^}]*)\\}/UserInfo{\\1:USER:\\2}/g; s/Owner name: .*/Owner name: REDACTED/'",
        "supervision" to "dumpsys supervision 2>/dev/null | grep -iE 'supervisionEnabled|supervisionAppPackage|supervisionRoleHolders'",
        "knoxguard" to "dumpsys knoxguard_service 2>/dev/null | grep -iE 'KnoxGuard|kgState|active|locked|blink|broken|completing|prenormal|error' | tail -n 200",
        "knox_restrict" to "dumpsys restriction_policy 2>/dev/null | grep -iE '(\\[Admin Info|factoryresetallowed|firmwarerecoveryallowed|OTAUpgradeEnabled|powerOffAllowed|safeMode|preventAdmin|allowDeveloperMode|usbDebuggingEnabled|allowStopSystemApp)'",
        "knox_custom" to "dumpsys knoxcustom 2>/dev/null | grep -iE 'ProKioskManager:' | head -n 5",
        "lock_settings" to "for k in private_dns_mode private_dns_specifier airplane_mode_on device_provisioned device_demo_mode; do echo g:\$k=\$(settings get global \$k 2>/dev/null); done; for k in user_setup_complete always_on_vpn_app always_on_vpn_lockdown; do echo s:\$k=\$(settings get secure \$k 2>/dev/null); done",
        "net_online" to "dumpsys connectivity 2>/dev/null | grep -m5 -E 'Active default network|NetworkAgentInfo.*INTERNET.*VALIDATED'",
        // Only account header and types are kept; names (emails) are redacted on the device and never logged.
        "accounts" to "dumpsys account 2>/dev/null | grep -E '^  Accounts:|Account \\{' | sed -E 's/name=[^,}]*/name=REDACTED/g'",
        "packages" to "pm list packages",
        "packages_all" to "pm list packages -u",
        "packages_disabled" to "pm list packages -d",
        // Security & hijack indicators (all read-only).
        "a11y" to "settings get secure enabled_accessibility_services",
        "notif_listeners" to "settings get secure enabled_notification_listeners",
        "proxy" to "settings get global http_proxy",
        "devopts" to "settings get global development_settings_enabled",
        "adb_wifi" to "settings get global adb_wifi_enabled",
        "play_protect" to "settings get global package_verifier_user_consent",
        "installers" to "pm list packages -3 -i",
        "launcher" to "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER",
        "overlay" to "cmd appops query-op SYSTEM_ALERT_WINDOW allow",
        "unknown_sources" to "cmd appops query-op REQUEST_INSTALL_PACKAGES allow",
        "vpn" to "dumpsys connectivity | grep -m3 -E 'NetworkAgentInfo.*Transports: VPN'",
        "su" to "which su",
        "battprops" to BatteryProps.probe,
        "tradein" to TradeIn.probe,
    )

    /** Plain-language name of each probe, shown while scanning. */
    private fun probeLabel(key: String) = when (key) {
        "camera" -> t("Checking cameras", "Memeriksa kamera")
        "sensors" -> t("Checking sensors", "Memeriksa sensor")
        "display" -> t("Checking display", "Memeriksa layar")
        "fingerprint" -> t("Checking fingerprint sensor", "Memeriksa sidik jari")
        "diskstats" -> t("Checking storage", "Memeriksa penyimpanan")
        "meminfo" -> t("Checking RAM", "Memeriksa RAM")
        "wifi" -> t("Checking Wi-Fi", "Memeriksa Wi-Fi")
        "bluetooth" -> t("Checking Bluetooth", "Memeriksa Bluetooth")
        "telephony" -> t("Checking signal & SIM", "Memeriksa sinyal & SIM")
        "device_policy" -> t("Checking locks & device policy", "Memeriksa kunci & pengelola")
        "owners" -> t("Checking device owners", "Memeriksa pemilik perangkat")
        "roles" -> t("Checking financed device roles", "Memeriksa peran perangkat cicilan")
        "users" -> t("Checking system restrictions", "Memeriksa pembatasan sistem")
        "supervision" -> t("Checking system supervision", "Memeriksa pengawasan sistem")
        "knoxguard" -> t("Checking Knox Guard history", "Memeriksa riwayat Knox Guard")
        "knox_restrict" -> t("Checking Knox restrictions", "Memeriksa pembatasan Knox")
        "knox_custom" -> t("Checking Knox kiosk mode", "Memeriksa mode kiosk Knox")
        "lock_settings" -> t("Checking DNS & lock settings", "Memeriksa DNS & pengaturan kunci")
        "net_online" -> t("Checking internet connectivity", "Memeriksa koneksi internet")
        "accounts" -> t("Checking owner accounts", "Memeriksa akun pemilik")
        "packages" -> t("Checking installed apps", "Memeriksa aplikasi")
        "packages_all" -> t("Checking hidden system apps", "Memeriksa aplikasi sistem tersembunyi")
        "packages_disabled" -> t("Checking disabled apps", "Memeriksa aplikasi nonaktif")
        "features" -> t("Checking hardware features", "Memeriksa fitur hardware")
        "a11y" -> t("Checking accessibility services", "Memeriksa izin aksesibilitas")
        "notif_listeners" -> t("Checking notification listeners", "Memeriksa pembaca notifikasi")
        "proxy" -> t("Checking proxy settings", "Memeriksa proxy")
        "installers" -> t("Checking app sources", "Memeriksa asal aplikasi")
        "launcher" -> t("Looking for hidden apps", "Mencari aplikasi tersembunyi")
        "overlay" -> t("Checking overlay permissions", "Memeriksa izin tampil di atas aplikasi")
        "unknown_sources" -> t("Checking unknown-app install permissions", "Memeriksa izin pasang aplikasi")
        "vpn" -> t("Checking VPN", "Memeriksa VPN")
        "su" -> t("Checking root access", "Memeriksa akses root")
        "battprops" -> t("Reading official Android battery data", "Membaca data baterai resmi Android")
        "tradein" -> t("Checking Trade-in Mode", "Memeriksa Trade-in Mode")
        "batterystats" -> t("Checking battery capacity", "Memeriksa kapasitas baterai")
        else -> t("Reading device data", "Membaca data perangkat")
    }

    /** Total progress steps: getprop + battery + every probe. */
    val totalSteps get() = 2 + probes.size

    /**
     * Reads everything over one ADB connection. A single failing probe leaves its data empty (shown gray);
     * losing the phone or the connection throws, which the UI turns into an error state.
     */
    fun scan(serial: String, onStep: (step: Int, label: String) -> Unit = { _, _ -> }): ScanResult {
        // socketTimeout makes a hung phone fail instead of blocking the scan forever.
        val dadb = AdbServer.createDadb(deviceQuery = "host:transport:$serial", connectTimeout = 5_000, socketTimeout = 30_000)
        return dadb.use { d ->
            Log.d("[$serial] scan mulai")
            onStep(1, t("Reading phone identity", "Membaca identitas HP"))
            val props = parseGetprop(sh(d, "getprop"))
            check(props.isNotEmpty()) { t("getprop is empty", "getprop kosong") }
            val identity = identityProps.mapValues { (_, key) -> props[key].orEmpty().ifBlank { "-" } }
            onStep(2, t("Checking battery", "Memeriksa baterai"))
            val battery = parseKeyValues(sh(d, "dumpsys battery"))
            var step = 2
            val raw = probes.mapValues { (key, cmd) ->
                onStep(++step, probeLabel(key))
                try { sh(d, cmd) } catch (e: Exception) {
                    // Connection-level failures mean the phone is gone: stop the whole scan.
                    if (e is java.io.IOException) throw e
                    Log.d("  gagal: $e"); ""
                }
            }
            ScanResult(identity, props, battery, raw, estimateCapacityMah(battery), serial)
        }
    }

    /** Total fingerprint accept/reject counters, or null when the phone reports no fingerprint stats. */
    fun fingerprintCounts(serial: String): Pair<Int, Int>? {
        val out = AdbServer.createDadb(deviceQuery = "host:transport:$serial", connectTimeout = 5_000, socketTimeout = 15_000).use { it.shell("dumpsys fingerprint").output }
        return parseFingerprintCounts(out)
    }

    fun parseFingerprintCounts(out: String): Pair<Int, Int>? {
        val acc = Regex("\"accept\":(\\d+)").findAll(out).sumOf { it.groupValues[1].toInt() }
        val rej = Regex("\"reject\":(\\d+)").findAll(out).sumOf { it.groupValues[1].toInt() }
        return if (out.contains("\"accept\"")) acc to rej else null
    }

    /** Turns a scan/connection failure into a title and an explanation for non-technical users. */
    fun friendlyError(e: Throwable): Pair<String, String> {
        val m = (e.message ?: e.toString()).lowercase()
        return when {
            e is AdbMissing ->
                t("ADB is not installed on this computer", "ADB belum terpasang di komputer ini") to
                    t("Device Scanner needs ADB to talk to your phone. Install via Terminal: brew install android-platform-tools, then click Try again.", "Device Scanner butuh program ADB untuk berbicara dengan HP. Pasang lewat Terminal: brew install android-platform-tools, lalu klik Coba lagi.")
            e is java.net.SocketTimeoutException || "timed out" in m || "timeout" in m ->
                t("Phone did not respond", "HP tidak merespons") to
                    t("The scan took too long. Unlock the phone screen, make sure the cable is firmly connected, then try again.", "Scan terlalu lama. Buka kunci layar HP, pastikan kabel terpasang kuat, lalu coba lagi.")
            "unauthorized" in m ->
                t("Phone has not authorized this computer", "HP belum mengizinkan komputer ini") to
                    t("Unlock the phone screen and tap Allow on the \"Allow USB debugging\" prompt.", "Buka kunci layar HP dan ketuk Izinkan pada pesan \"Allow USB debugging\".")
            "offline" in m ->
                t("Connection to phone lost", "Koneksi ke HP terputus") to
                    t("Unplug and reconnect the USB cable, then try again.", "Cabut lalu colok lagi kabel USB, kemudian coba lagi.")
            "not found" in m || "closed" in m || "broken pipe" in m || "connection reset" in m || e is java.io.EOFException ->
                t("Phone disconnected during scan", "HP terlepas saat scan") to
                    t("The cable was unplugged or loose. Reconnect it and try again.", "Kabel tercabut atau longgar. Colok kembali dan coba lagi.")
            e is java.net.ConnectException || "connection refused" in m ->
                t("ADB server is not running", "Program ADB tidak berjalan") to
                    t("The computer cannot talk to the phone yet. Make sure Android platform-tools is installed (see README), then try again.", "Komputer belum bisa berbicara dengan HP. Pastikan Android platform-tools terpasang (lihat README), lalu coba lagi.")
            else ->
                t("Scan failed", "Scan gagal") to
                    t("An error occurred while reading the phone. Try again. If it keeps failing, reconnect the cable and restart the phone.", "Terjadi kesalahan saat membaca HP. Coba lagi. Jika masih gagal, cabut-colok kabel dan restart HP.")
        }
    }

    private fun sh(d: Dadb, cmd: String): String {
        val r = d.shell(cmd)
        Log.d("  \$ $cmd -> exit ${r.exitCode}, ${r.output.length} chars")
        if (r.errorOutput.isNotBlank()) Log.d("  stderr: ${r.errorOutput.trim()}")
        return r.output
    }

    /** `[ro.product.model]: [SM-S918B]` lines into a map. */
    fun parseGetprop(out: String) = Regex("""\[(.+?)]: \[(.*?)]""").findAll(out)
        .associate { it.groupValues[1] to it.groupValues[2] }

    /** `  level: 85` lines from dumpsys into a map (first occurrence wins). */
    fun parseKeyValues(out: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        out.lines().forEach { line ->
            val i = line.indexOf(':')
            if (i > 0 && i < line.length - 1) map.putIfAbsent(line.substring(0, i).trim(), line.substring(i + 1).trim())
        }
        return map
    }

    /**
     * Full capacity ≈ current charge / level. charge_counter is in µAh.
     * shortcut: rough estimate, compare with Samsung's own ASOC field when present.
     */
    fun estimateCapacityMah(b: Map<String, String>): Int? {
        val level = b["level"]?.toIntOrNull()?.takeIf { it in 5..100 } ?: return null
        val uah = b["Charge counter"]?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return (uah / 1000 * 100 / level).toInt()
    }
}
