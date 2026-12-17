import java.time.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class I18nTest {
    @BeforeTest fun useEnglish() { I18n.current = Lang.EN }
    @AfterTest fun restoreEnglish() { I18n.current = Lang.EN }

    private fun sampleScan(kg: String = "Completed", accounts: String = "  Accounts: 0") = ScanResult(
        emptyMap(),
        mapOf(
            "ro.product.manufacturer" to "samsung",
            "ro.product.model" to "SM-A528B",
            "ro.build.version.sdk" to "34",
            "ril.rfcal_date" to "2022.01.27",
            "ro.boot.warranty_bit" to "0",
            "ro.boot.verifiedbootstate" to "green",
            "ro.boot.flash.locked" to "1",
            "ro.build.version.security_patch" to "2026-10-01",
            "knox.kg.state" to kg,
            "gsm.sim.state" to "LOADED",
        ),
        mapOf("health" to "2", "status" to "2", "level" to "80", "mSavedBatteryAsoc" to "88", "LLB CAL" to "20220127"),
        mapOf(
            "device_policy" to "Current Device Policy Manager state:\n  Enabled Device Admins (User 0, provisioningState: 0):\n  Device Owner Type: -1",
            "packages" to "package:com.samsung.android.kgclient\npackage:com.sec.enterprise.knox.cloudmdm.smdms",
            "users" to "Users:\n  UserInfo{0:USER:4c13}\n    Effective restrictions:\n      none\nDevice properties:\n  Device managed: false",
            "net_online" to "Active default network: 1\n  NetworkAgentInfo{INTERNET&VALIDATED}",
            "accounts" to accounts,
        ),
        4500,
    )

    @Test fun enumLabelsAndFriendlyErrorsSwitchBetweenEnglishAndIndonesian() {
        assertEquals("Certain", Confidence.PASTI.label)
        assertEquals("Original", PartStatus.ASLI.label)
        assertEquals("Present", FeatureState.ADA.label)
        assertEquals("Attention", Severity.WARN.label())
        assertTrue(DeviceEntry("X", "device").stateLabel.startsWith("Ready"))
        assertEquals("Phone did not respond", Adb.friendlyError(java.net.SocketTimeoutException("Read timed out")).first)

        I18n.withLang(Lang.ID) {
            assertEquals("Pasti", Confidence.PASTI.label)
            assertEquals("Asli", PartStatus.ASLI.label)
            assertEquals("Ada", FeatureState.ADA.label)
            assertEquals("Perhatian", Severity.WARN.label())
            assertTrue(DeviceEntry("X", "device").stateLabel.startsWith("Siap"))
            assertEquals("HP tidak merespons", Adb.friendlyError(java.net.SocketTimeoutException("Read timed out")).first)
        }
        assertEquals(Lang.EN, I18n.current)
    }

    @Test fun englishReportAndFinancialLockWorkWithStableIds() {
        val r = sampleScan()
        val comps = Components.from(r)
        assertTrue(comps.all { it.id.isNotEmpty() })
        assertEquals("Locks & finance", comps.first { it.id == "locks" }.name)
        assertEquals("Security & hijacking", comps.first { it.id == "security" }.name)
        assertEquals("Battery", comps.first { it.id == "battery" }.name)

        val now = LocalDateTime.of(2026, 12, 17, 10, 0)
        val sEn = ScreeningReport.build(sampleScan(kg = "Prenormal"), now)
        assertEquals(Severity.WARN, sEn.verdictSeverity)
        assertTrue(sEn.verdict.contains("Financial", ignoreCase = true))
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val fEn = ScreeningReport.export(sEn, dir)
        val htmlEn = fEn.readText()
        assertTrue(fEn.name.startsWith("Report-Samsung-SM-A528B"))
        assertTrue(htmlEn.contains("<html lang=\"en\">"))
        assertTrue(htmlEn.contains("Phone Screening Report"))
        assertTrue(htmlEn.contains("Action:"))
        assertFalse(htmlEn.contains("Laporan Screening HP"))

        I18n.withLang(Lang.ID) {
            val sId = ScreeningReport.build(sampleScan(kg = "Prenormal"), now)
            val fId = ScreeningReport.export(sId, dir)
            val htmlId = fId.readText()
            assertTrue(fId.name.startsWith("Laporan-Samsung-SM-A528B"))
            assertTrue(htmlId.contains("<html lang=\"id\">"))
            assertTrue(htmlId.contains("Laporan Screening HP"))
            assertTrue(htmlId.contains("Tindakan:"))
        }
    }

    @Test fun hasFinancialRiskIsLanguageIndependent() {
        val frpOnly = sampleScan(accounts = "  Accounts: 1\n    Account {name=REDACTED, type=com.google}")
        val lockEn = FinancialLock.component(frpOnly)
        assertEquals(Severity.WARN, lockEn.severity)
        assertFalse(FinancialLock.hasFinancialRisk(lockEn))
        assertTrue(lockEn.checks.any { it.id == "frp" && it.name == "Owner accounts (FRP)" })

        val prenormal = sampleScan(kg = "Prenormal")
        assertTrue(FinancialLock.hasFinancialRisk(FinancialLock.component(prenormal)))
    }

    @Test fun cameraFacingAndRolesInEnglish() {
        val cams = DeviceInfo.withRoles(listOf(
            Camera("0", "Rear", 12.0, null, "6.0 mm", true, true),
            Camera("1", "Front", 12.0, null, "3.0 mm", false, false),
        ))
        assertEquals(listOf("Main", "Selfie"), cams.map { it.role })
        assertFalse(cams[0].isFront)
        assertTrue(cams[1].isFront)
    }
}
