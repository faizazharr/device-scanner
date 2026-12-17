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
        else -> state
    }
}

data class ScanResult(
    val identity: Map<String, String>,
    val props: Map<String, String>,
    val battery: Map<String, String>,
    /** Raw shell output per probe key (see Adb.probes). */
    val raw: Map<String, String>,
    val estimatedCapacityMah: Int?,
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
        // Only used to start the adb server; it can throw on an offline emulator, which must not hide other devices.
        runCatching { AdbServer.listDadbs() }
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
        // Only account types are used; names (emails) are never shown or logged.
        "accounts" to "dumpsys account | grep -E 'Account \\{'",
        "packages" to "pm list packages",
    )

    fun scan(serial: String): ScanResult {
        val dadb = AdbServer.createDadb(deviceQuery = "host:transport:$serial")
        return dadb.use { d ->
            Log.d("[$serial] scan mulai")
            val props = parseGetprop(sh(d, "getprop"))
            val identity = identityProps.mapValues { (_, key) -> props[key].orEmpty().ifBlank { "-" } }
            val battery = parseKeyValues(sh(d, "dumpsys battery"))
            val raw = probes.mapValues { (_, cmd) -> runCatching { sh(d, cmd) }.getOrElse { Log.d("  gagal: $it"); "" } }
            ScanResult(identity, props, battery, raw, estimateCapacityMah(battery))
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
