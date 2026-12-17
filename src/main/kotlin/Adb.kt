import dadb.Dadb
import dadb.adbserver.AdbServer
import java.io.DataInputStream
import java.net.Socket

/** One line of `adb devices`: serial plus state (device, unauthorized, offline, no permissions...). */
data class DeviceEntry(val serial: String, val state: String) {
    val ready get() = state == "device"
    val stateLabel get() = when (state) {
        "device" -> "Siap (USB debugging diizinkan)"
        "unauthorized" -> "Belum diizinkan: ketuk 'Izinkan' di HP"
        "offline" -> "Offline: cabut-colok kabel"
        "no permissions" -> "Komputer belum diberi izin USB: coba kabel atau port lain"
        "recovery", "sideload" -> "HP sedang di mode recovery: nyalakan ulang HP secara normal"
        "authorizing", "connecting" -> "Sedang menghubungkan..."
        else -> "Status tidak dikenal ($state): cabut-colok kabel"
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
    private val probeLabels = mapOf(
        "camera" to "Memeriksa kamera", "sensors" to "Memeriksa sensor", "display" to "Memeriksa layar",
        "fingerprint" to "Memeriksa sidik jari", "diskstats" to "Memeriksa penyimpanan", "meminfo" to "Memeriksa RAM",
        "wifi" to "Memeriksa Wi-Fi", "bluetooth" to "Memeriksa Bluetooth", "telephony" to "Memeriksa sinyal & SIM",
        "device_policy" to "Memeriksa kunci & pengelola", "owners" to "Memeriksa pemilik perangkat",
        "roles" to "Memeriksa peran perangkat cicilan", "users" to "Memeriksa pembatasan sistem",
        "supervision" to "Memeriksa pengawasan sistem", "knoxguard" to "Memeriksa riwayat Knox Guard",
        "knox_restrict" to "Memeriksa pembatasan Knox", "knox_custom" to "Memeriksa mode kiosk Knox",
        "lock_settings" to "Memeriksa DNS & pengaturan kunci", "net_online" to "Memeriksa koneksi internet",
        "accounts" to "Memeriksa akun pemilik", "packages" to "Memeriksa aplikasi",
        "packages_all" to "Memeriksa aplikasi sistem tersembunyi", "packages_disabled" to "Memeriksa aplikasi nonaktif",
        "features" to "Memeriksa fitur hardware",
        "a11y" to "Memeriksa izin aksesibilitas", "notif_listeners" to "Memeriksa pembaca notifikasi", "proxy" to "Memeriksa proxy",
        "installers" to "Memeriksa asal aplikasi", "launcher" to "Mencari aplikasi tersembunyi", "overlay" to "Memeriksa izin tampil di atas aplikasi",
        "unknown_sources" to "Memeriksa izin pasang aplikasi", "vpn" to "Memeriksa VPN", "su" to "Memeriksa akses root",
        "battprops" to "Membaca data baterai resmi Android", "tradein" to "Memeriksa Trade-in Mode", "batterystats" to "Memeriksa kapasitas baterai",
    )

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
            onStep(1, "Membaca identitas HP")
            val props = parseGetprop(sh(d, "getprop"))
            check(props.isNotEmpty()) { "getprop kosong" }
            val identity = identityProps.mapValues { (_, key) -> props[key].orEmpty().ifBlank { "-" } }
            onStep(2, "Memeriksa baterai")
            val battery = parseKeyValues(sh(d, "dumpsys battery"))
            var step = 2
            val raw = probes.mapValues { (key, cmd) ->
                onStep(++step, probeLabels[key] ?: "Membaca data perangkat")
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
                "ADB belum terpasang di komputer ini" to "Device Scanner butuh program ADB untuk berbicara dengan HP. Pasang lewat Terminal: brew install android-platform-tools, lalu klik Coba lagi."
            e is java.net.SocketTimeoutException || "timed out" in m || "timeout" in m ->
                "HP tidak merespons" to "Scan terlalu lama. Buka kunci layar HP, pastikan kabel terpasang kuat, lalu coba lagi."
            "unauthorized" in m ->
                "HP belum mengizinkan komputer ini" to "Buka kunci layar HP dan ketuk Izinkan pada pesan \"Allow USB debugging\"."
            "offline" in m ->
                "Koneksi ke HP terputus" to "Cabut lalu colok lagi kabel USB, kemudian coba lagi."
            "not found" in m || "closed" in m || "broken pipe" in m || "connection reset" in m || e is java.io.EOFException ->
                "HP terlepas saat scan" to "Kabel tercabut atau longgar. Colok kembali dan coba lagi."
            e is java.net.ConnectException || "connection refused" in m ->
                "Program ADB tidak berjalan" to "Komputer belum bisa berbicara dengan HP. Pastikan Android platform-tools terpasang (lihat README), lalu coba lagi."
            else -> "Scan gagal" to "Terjadi kesalahan saat membaca HP. Coba lagi. Jika masih gagal, cabut-colok kabel dan restart HP."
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
