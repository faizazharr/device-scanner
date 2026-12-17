import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceInfoTest {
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
}
