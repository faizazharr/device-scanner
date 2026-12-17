import java.time.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScreeningReportTest {
    @BeforeTest fun useIndonesian() { I18n.current = Lang.ID }
    @AfterTest fun restoreEnglish() { I18n.current = Lang.EN }
    private val now = LocalDateTime.of(2026, 12, 17, 10, 0)
    private val cleanLockRaw = mapOf(
        "device_policy" to "Current Device Policy Manager state:\n  Enabled Device Admins (User 0, provisioningState: 0):\n  Device Owner Type: -1",
        "packages" to "package:com.samsung.android.kgclient\npackage:com.sec.enterprise.knox.cloudmdm.smdms",
        "users" to "Users:\n  UserInfo{0:USER:4c13}\n    Effective restrictions:\n      none\nDevice properties:\n  Device managed: false",
        "net_online" to "Active default network: 1\n  NetworkAgentInfo{INTERNET&VALIDATED}",
        "accounts" to "  Accounts: 0",
    )

    private fun scan(battDate: String?, knox: String = "0", kg: String = "Completed") = ScanResult(
        emptyMap(),
        mapOf("ril.rfcal_date" to "2022.01.27", "ro.boot.warranty_bit" to knox, "knox.kg.state" to kg, "ro.product.model" to "SM-A528B", "ro.product.manufacturer" to "samsung"),
        buildMap { put("health", "2"); put("mSavedBatteryAsoc", "85"); battDate?.let { put("LLB CAL", it) } },
        cleanLockRaw, null,
    )

    @Test fun originalPhone() {
        val s = ScreeningReport.build(scan("20220127"), now)
        assertEquals(Severity.OK, s.verdictSeverity)
        assertEquals(PartStatus.ASLI, s.parts.first { it.name == "Baterai" }.status)
    }

    @Test fun replacedBattery() {
        val s = ScreeningReport.build(scan("20250301"), now)
        assertEquals("Ada komponen yang diganti", s.verdict)
        assertEquals(PartStatus.DIGANTI, s.parts.first { it.name == "Baterai" }.status)
    }

    @Test fun financeLockWins() {
        assertEquals(Severity.BAD, ScreeningReport.build(scan("20220127", kg = "Locked"), now).verdictSeverity)
    }

    @Test fun lowCoverageIsNotAClean() {
        val s = ScreeningReport.build(ScanResult(emptyMap(), emptyMap(), emptyMap(), emptyMap(), null), now)
        assertEquals(Severity.UNKNOWN, s.verdictSeverity)
    }

    @Test fun mainboardIsOnlyAWeakHint() {
        val p = ScreeningReport.build(scan("20220127"), now).parts.first { it.name.startsWith("Mesin") }
        assertEquals(PartStatus.BERFUNGSI, p.status)
        assertEquals(Confidence.LEMAH, p.confidence)
    }

    @Test fun unavailableDataIsMarkedNotGuessed() {
        val s = ScreeningReport.build(ScanResult(emptyMap(), emptyMap(), emptyMap(), emptyMap(), null), now)
        assertTrue(s.parts.none { it.status == PartStatus.ASLI || it.status == PartStatus.DIGANTI })
        assertTrue(s.usage.all { it.value == null })
    }

    @Test fun exportWritesEscapedHtml() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val f = ScreeningReport.export(ScreeningReport.build(scan("20220127"), now), dir)
        val html = f.readText()
        assertTrue(f.name.startsWith("Laporan-Samsung-SM-A528B"))
        assertTrue(html.contains("Laporan Screening HP") && html.contains("Riwayat pemakaian"))
        assertTrue(!html.contains("<script"))
    }

    @Test fun friendlyErrors() {
        assertEquals("HP tidak merespons", Adb.friendlyError(java.net.SocketTimeoutException("Read timed out")).first)
        assertEquals("Program ADB tidak berjalan", Adb.friendlyError(java.net.ConnectException("Connection refused")).first)
        assertEquals("HP belum mengizinkan komputer ini", Adb.friendlyError(IllegalStateException("device unauthorized")).first)
        assertEquals("HP terlepas saat scan", Adb.friendlyError(IllegalStateException("device 'X' not found")).first)
    }
}

class AdbMissingTest {
    @BeforeTest fun useIndonesian() { I18n.current = Lang.ID }
    @AfterTest fun restoreEnglish() { I18n.current = Lang.EN }
    @Test fun missingAdbHasInstallHint() {
        val (title, detail) = Adb.friendlyError(Adb.AdbMissing())
        assertEquals("ADB belum terpasang di komputer ini", title)
        assertTrue(detail.contains("brew install android-platform-tools"))
    }
}
