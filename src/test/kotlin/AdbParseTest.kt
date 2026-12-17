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
