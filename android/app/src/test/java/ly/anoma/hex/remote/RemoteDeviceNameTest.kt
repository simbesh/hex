package ly.anoma.hex.remote

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteDeviceNameTest {
    private val now = Instant.parse("2026-12-01T12:34:56Z")

    @Test fun `configured name wins over hardware description`() {
        assertEquals("My phone", RemoteDeviceName.choose(" My phone ", "Example", "Model 1", false, now))
    }
    @Test fun `fallback includes manufacturer without duplicating it`() {
        assertEquals("Example Model 1", RemoteDeviceName.choose(null, "Example", "Model 1", false, now))
        assertEquals("Example Model 1", RemoteDeviceName.choose("", "Example", "Example Model 1", false, now))
        assertEquals("Android device", RemoteDeviceName.choose(null, "unknown", "", false, now))
    }
    @Test fun `emulators always have a descriptive timestamped name`() {
        assertEquals("Android-emulated-20261201T123456Z", RemoteDeviceName.choose("sdk_gphone", "Google", "sdk", true, now))
    }
    @Test fun `names are bounded and contain no control characters`() {
        assertEquals("My phone", RemoteDeviceName.choose("My\n phone\t", "", "", false, now))
        assertEquals(64, RemoteDeviceName.choose("x".repeat(100), "", "", false, now).length)
    }
}
