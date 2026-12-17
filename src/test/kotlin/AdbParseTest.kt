import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AdbParseTest {
    @Test fun devices() {
        val d = Adb.parseDevices("R5CT123\tdevice\nR5CT999\tunauthorized\n")
        assertEquals(listOf(DeviceEntry("R5CT123", "device"), DeviceEntry("R5CT999", "unauthorized")), d)
    }

    @Test fun getprop() {
        val p = Adb.parseGetprop("[ro.product.model]: [SM-S918B]\n[ro.boot.warranty_bit]: [0]\n[empty]: []")
        assertEquals("SM-S918B", p["ro.product.model"])
        assertEquals("0", p["ro.boot.warranty_bit"])
        assertEquals("", p["empty"])
    }

    @Test fun batteryAndCapacity() {
        val b = Adb.parseKeyValues(
            """
            Current Battery Service state:
              AC powered: false
              level: 80
              Charge counter: 3600000
              temperature: 312
            """.trimIndent()
        )
        assertEquals("80", b["level"])
        assertEquals("312", b["temperature"])
        assertEquals(4500, Adb.estimateCapacityMah(b))
        assertEquals(null, Adb.estimateCapacityMah(mapOf("level" to "0", "Charge counter" to "1")))
    }
}

class ComponentsTest {
    @BeforeTest fun useIndonesian() { I18n.current = Lang.ID }
    @AfterTest fun restoreEnglish() { I18n.current = Lang.EN }
    private fun scan(
        props: Map<String, String> = mapOf("ril.rfcal_date" to "2022.01.27", "ro.boot.warranty_bit" to "0", "ro.build.version.security_patch" to "2025-09-01"),
        battery: Map<String, String> = mapOf("health" to "2", "mSavedBatteryAsoc" to "80", "LLB CAL" to "20220127"),
        raw: Map<String, String> = emptyMap(),
    ) = ScanResult(emptyMap(), props, battery, raw, null)

    private val today = java.time.LocalDate.of(2026, 1, 1)

    @Test fun batteryOriginalAndHealthy() {
        val c = Components.battery(scan())
        assertEquals(Severity.OK, c.severity)
        assertEquals(true, c.summary.contains("bawaan pabrik"))
    }

    @Test fun batteryReplacedWhenDatesDiffer() {
        val c = Components.battery(scan(battery = mapOf("health" to "2", "mSavedBatteryAsoc" to "95", "LLB CAL" to "20240610")))
        assertEquals(Severity.WARN, c.severity)
        assertEquals(true, c.summary.contains("diganti"))
    }

    @Test fun batteryWornIsBad() {
        assertEquals(Severity.BAD, Components.battery(scan(battery = mapOf("health" to "2", "mSavedBatteryAsoc" to "65"))).severity)
    }

    @Test fun knox() {
        assertEquals(Severity.OK, Components.security(scan(), java.time.LocalDate.of(2026, 1, 1)).severity)
        val tripped = Components.security(scan(props = mapOf("ro.boot.warranty_bit" to "1")), today)
        assertEquals(Severity.BAD, tripped.severity)
        assertEquals(Confidence.PASTI, tripped.confidence)
    }

    @Test fun screenOriginalWhenUdfpsWorks() {
        val fp = """{"service":"Fingerprint21","isUdfps":true,"prints":[{"id":0,"count":2}]}
HAL deaths since last reboot: 0"""
        val c = Components.screen(scan(raw = mapOf("fingerprint" to fp, "display" to "fps=120.00001, x fps=60.0")))
        assertEquals(Severity.OK, c.severity)
        assertEquals("120 Hz", c.details["Refresh rate maksimal"])
    }

    @Test fun missingProximityIsBad() {
        val sensors = """
0x0000000b) lsm6dso Accelerometer Non-wakeup | STMicro         | ver: 15932 | type: android.sensor.accelerometer(1) | perm: n/a
0x00000015) ak0991x Magnetometer Non-wakeup | akm             | ver: 10077 | type: android.sensor.magnetic_field(2) | perm: n/a
0x00000029) lsm6dso Gyroscope Non-wakeup | STMicro         | ver: 15932 | type: android.sensor.gyroscope(4) | perm: n/a
0x00000033) stk_stk31610 Ambient Light Sensor Non-wakeup | sensortek       | ver: 2000 | type: android.sensor.light(5) | perm: n/a
""".trimIndent()
        assertEquals(4, Components.parseSensors(sensors).size)
        val c = Components.sensors(scan(raw = mapOf("sensors" to sensors)))
        assertEquals(Severity.BAD, c.severity)
        assertEquals(true, c.summary.contains("Sensor jarak"))
    }

    @Test fun storageUsage() {
        val c = Components.storage(scan(raw = mapOf("diskstats" to "Data-Free: 29562068K / 236439532K total = 12% free")))
        assertEquals(Severity.OK, c.severity)
        assertEquals("88%", c.details["Terpakai"])
    }

    @Test fun networkCountsOnlyCurrentStatePerSim() {
        val tel = "mServiceState={mVoiceRegState=0(IN_SERVICE)\nmSignalStrength=x level=4\nmServiceState={mVoiceRegState=1(OUT_OF_SERVICE)\nmSignalStrength=x level=0\nmServiceState={mVoiceRegState=0(IN_SERVICE)"
        val c = Components.network(scan(props = mapOf("gsm.sim.state" to "LOADED,LOADED", "gsm.operator.alpha" to "A,B"), raw = mapOf("telephony" to tel)))
        assertEquals("1 dari 2 SIM", c.details["Terhubung jaringan"])
    }

    @Test fun lockCleanPhone() {
        val c = Components.locks(scan(
            props = mapOf("knox.kg.state" to "Completed", "gsm.sim.state" to "LOADED"),
            raw = mapOf(
                "device_policy" to "  Enabled Device Admins (User 0, provisioningState: 3):\n    com.google.android.gms/.mdm.receivers.MdmDeviceAdminReceiver:\n      uid=1\n  Device Owner Type: -1",
                "packages" to "package:com.samsung.android.kgclient\npackage:com.sec.enterprise.knox.cloudmdm.smdms",
                "users" to "Users:\n  UserInfo{0:USER:4c13}\n    Effective restrictions:\n      none\nDevice properties:\n  Device managed: false",
                "net_online" to "Active default network: 1\n  NetworkAgentInfo{INTERNET&VALIDATED}",
                "accounts" to "  Accounts: 0",
            ),
        ))
        assertEquals(Severity.OK, c.severity)
    }

    @Test fun lockFinancedAndAdmin() {
        val c = Components.locks(scan(
            props = mapOf("knox.kg.state" to "Active"),
            raw = mapOf(
                "device_policy" to "  Enabled Device Admins (User 0, provisioningState: 3):\n    com.lender.app/.Admin:\n      uid=1\n  Other:",
                "accounts" to "    Account {name=x, type=com.google}",
            ),
        ))
        assertEquals(Severity.BAD, c.severity)
        assertEquals(true, c.checks.any { it.text.contains("com.lender.app") })
        assertEquals(true, c.checks.any { it.name.startsWith("Akun") && it.severity == Severity.WARN })
    }

    @Test fun lockDeviceOwnerIsCertain() {
        val c = Components.locks(scan(raw = mapOf("device_policy" to "Device Owner: \n    admin=ComponentInfo{com.mdm.x/com.mdm.x.Admin}")))
        assertEquals(Severity.BAD, c.checks.first { it.name == "Pengelola perangkat" }.severity)
    }
}
