import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SecurityTest {
    @BeforeTest fun useIndonesian() { I18n.current = Lang.ID }
    @AfterTest fun restoreEnglish() { I18n.current = Lang.EN }
    private fun scan(raw: Map<String, String>, props: Map<String, String> = emptyMap()) = ScanResult(emptyMap(), props, emptyMap(), raw, null)
    private fun check(r: ScanResult, name: String) = Security.checks(r).first { it.name == name }

    @Test fun bundledListLoads() = assertTrue(Security.stalkerware.size > 400)

    @Test fun knownStalkerwareIsCertain() {
        val pkg = Security.stalkerware.keys.first()
        val c = check(scan(mapOf("packages" to "package:com.whatsapp\npackage:$pkg")), "Aplikasi penyadap dikenal")
        assertEquals(Severity.BAD, c.severity)
        assertEquals(Confidence.PASTI, c.confidence)
    }

    @Test fun cleanPhone() {
        val r = scan(mapOf("packages" to "package:com.whatsapp", "installers" to "package:com.whatsapp  installer=com.android.vending", "proxy" to "null", "a11y" to "null"))
        assertEquals(Severity.OK, Security.component(r).severity)
    }

    @Test fun thirdPartyAccessibilityWarns() {
        val c = check(scan(mapOf("packages" to "package:x", "a11y" to "com.evil.rat/.Svc:com.samsung.android.accessibility/.X")), "Izin aksesibilitas")
        assertEquals(Severity.WARN, c.severity)
        assertTrue(c.text.contains("com.evil.rat") && !c.text.contains("com.samsung"))
    }

    @Test fun hiddenSideloadedApp() {
        val r = scan(mapOf(
            "packages" to "package:com.hidden.spy\npackage:com.visible",
            "installers" to "package:com.hidden.spy  installer=null\npackage:com.visible  installer=null",
            "launcher" to "com.visible/.Main\n",
        ))
        val c = check(r, "Aplikasi tersembunyi")
        assertTrue(c.text.contains("com.hidden.spy") && !c.text.contains("com.visible"))
    }

    @Test fun proxyAndRoot() {
        val r = scan(mapOf("packages" to "package:com.topjohnwu.magisk", "proxy" to "10.0.0.5:8080"))
        assertEquals(Severity.BAD, check(r, "Penyadapan internet").severity)
        assertEquals(Severity.BAD, check(r, "Akses root").severity)
    }

    @Test fun reportVerdictFlagsSpyware() {
        val pkg = Security.stalkerware.keys.first()
        val s = ScreeningReport.build(scan(mapOf("packages" to "package:$pkg")))
        assertEquals("Ditemukan risiko keamanan serius", s.verdict)
    }
}
