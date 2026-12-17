import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InnovationTest {
    // Real shape of `service call batteryproperties 1 i32 N`: supported (status 0) and unsupported (status 1).
    private val supported = "Result: Parcel(\n0x00000000: 00000000 00000000 00000001 61f1e680 '....'\n0x00000010: 00000000                            '....            ')"
    private val unsupported = "Result: Parcel(\n0x00000000: 00000000 00000001 00000001 00000000 '................'\n0x00000010: 80000000                            '....            ')"

    @Test fun parsesSupportedAndSkipsUnsupported() {
        val v = BatteryProps.parse("id=7\n$supported\nid=8\n$unsupported\n")
        assertEquals(0x61f1e680L, v[7])
        assertNull(v[8])
    }

    private fun scan(props: Map<String, String>, battery: Map<String, String> = emptyMap(), raw: Map<String, String> = emptyMap()) =
        ScanResult(emptyMap(), props, battery, raw, null)

    @Test fun officialManufacturingDateDetectsReplacement() {
        // 0x61f1e680 = 2022-01-27; mainboard made 2020-03-01 -> replaced.
        val r = scan(mapOf("ril.rfcal_date" to "2020.03.01"), raw = mapOf("battprops" to "id=7\n$supported\n"))
        assertEquals(LocalDate.of(2022, 1, 27), BatteryProps.from(r).manufactured)
        assertEquals(true, Components.batteryReplaced(r).first)
    }

    @Test fun partStatusReplacedWins() {
        val part = supported.replace("61f1e680", "00000002")
        val r = scan(mapOf("ril.rfcal_date" to "2022.01.27"), mapOf("LLB CAL" to "20220127"), mapOf("battprops" to "id=12\n$part\n"))
        assertEquals(true, Components.batteryReplaced(r).first)
    }

    @Test fun tradeIn() {
        assertNull(TradeIn.parse(TradeIn.NOT_AVAILABLE))
        val t = TradeIn.parse("""{"battery":{"cycle_count":312},"storage":{"useful_lifetime_remaining":90},"locks":{"factory_reset_protection":true}}""")!!
        assertEquals(312, t.cycleCount); assertEquals(90, t.storageLifeRemaining); assertEquals(true, t.frpLocked)
    }

    @Test fun refreshBelowSpecFlagsScreen() {
        val r = scan(mapOf("ro.product.model" to "SM-S928B"), raw = mapOf("display" to "fps=60.0"))
        assertEquals(Severity.WARN, Components.screen(r).severity)
    }

    @Test fun historyDetectsNewBattery() {
        val t = LocalDateTime.of(2026, 1, 1, 0, 0)
        val c = ScanHistory.changes(listOf(PastScan(t, "2022-01-27", "80", "A")), PastScan(t, "2025-06-01", "99", "A"))
        assertEquals(2, c.size)
    }

    @Test fun historyRoundTrip() {
        ScanHistory.dir = kotlin.io.path.createTempDirectory().toFile()
        val p = PastScan(LocalDateTime.of(2026, 1, 1, 10, 0), "2022-01-27", "80", "OK")
        assertTrue(ScanHistory.previousThenRecord("SER/1", p).isEmpty())
        assertEquals(listOf(p), ScanHistory.previousThenRecord("SER/1", p))
    }

    @Test fun fingerprintCounters() {
        assertEquals(77 to 15, Adb.parseFingerprintCounts("""{"prints":[{"accept":70,"reject":14},{"accept":7,"reject":1}]}"""))
        assertNull(Adb.parseFingerprintCounts("no data"))
    }
}
