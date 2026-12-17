import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceInfoTest {
    @BeforeTest fun useIndonesian() { I18n.current = Lang.ID }
    @AfterTest fun restoreEnglish() { I18n.current = Lang.EN }
    private val camDump = """
Number of camera devices: 1
    Device 0 maps to "0"
== Camera HAL device device@3.5/legacy/0 (v3.5) static information: ==
  API1 info:
    Has a flash unit: true
    Facing: Back
  API2 camera characteristics:
      android.lens.info.availableApertures (90000): float[1]
        [1.79999995 ]
      android.lens.info.availableFocalLengths (90002): float[1]
        [5.23000002 ]
      android.lens.info.availableOpticalStabilization (90003): byte[2]
        [0 1 ]
      android.sensor.info.pixelArraySize (f0006): int32[2]
        [4624 3468 ]
== Camera HAL device device@3.5/legacy/20 (v3.5) static information: ==
    Facing: Back
""".trimIndent()

    @Test fun parsesPublicCamerasOnly() {
        val cams = DeviceInfo.cameras(camDump)
        assertEquals(1, cams.size)
        val c = cams[0]
        assertEquals("Belakang", c.facing)
        assertEquals(16, c.megapixels!!.toInt())
        assertEquals("f/1.8", c.aperture)
        assertEquals(true, c.flash)
        assertEquals(true, c.ois)
    }

    @Test fun features() {
        val f = DeviceInfo.features("feature:android.hardware.nfc\nfeature:android.hardware.vulkan.level=1\n")
        assertEquals(true, f.first { it.label == "NFC" }.present)
        assertEquals(false, f.first { it.label == "UWB" }.present)
    }

    @Test fun uptime() {
        assertEquals("1 hari 0 jam", DeviceInfo.uptime(87633))
        assertEquals("2 jam 5 menit", DeviceInfo.uptime(7500))
    }

    @Test fun rolesAndHighResSensor() {
        val cams = DeviceInfo.withRoles(listOf(
            Camera("0", "Belakang", 12.5, null, "6.3 mm", true, true, maxMegapixels = 200.0),
            Camera("2", "Belakang", 12.0, null, "2.2 mm", false, false),
            Camera("4", "Belakang", 10.0, null, "31.0 mm", false, true),
            Camera("1", "Depan", 12.0, null, "3.0 mm", false, false),
        ))
        assertEquals(listOf("Utama", "Ultra-wide", "Zoom ±5x", "Selfie"), cams.map { it.role })
    }

    /** Unknown or future models (new One UI, other brands) must degrade to "-"/gray, never crash. */
    @Test fun emptyScanDoesNotCrash() {
        val empty = ScanResult(emptyMap(), emptyMap(), emptyMap(), emptyMap(), null)
        val comps = Components.from(empty)
        assertEquals(true, comps.none { it.severity == Severity.BAD })
        DeviceInfo.sections(empty); DeviceInfo.quickSpecs(empty); DeviceInfo.cameras(""); DeviceInfo.features("")
    }
}
