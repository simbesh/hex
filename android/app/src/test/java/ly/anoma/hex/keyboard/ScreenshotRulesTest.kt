package ly.anoma.hex.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotRulesTest {
    private val now = 1_000_000L

    private fun candidate(name: String = "Screenshot_20261201-123456.png", mime: String = "image/png",
                          bytes: Long = 4096, modified: Long = now, after: Long = 1) =
        ScreenshotRules.candidate(name, mime, bytes, modified, after, now)

    @Test fun onlyCompletedScreenshotImagesQualify() {
        assertTrue(candidate())
        assertTrue(candidate("Screenshot_20261201_123456_Example.jpg", "image/jpeg"))
        assertTrue(candidate("screenshot-1.webp", "image/webp"))
        assertFalse(candidate("IMG_123.jpg", "image/jpeg"))
        assertFalse(candidate(".pending-123-Screenshot_1.png"))
        assertFalse(candidate(mime = "video/mp4"))
        assertFalse(candidate(bytes = 0))
    }

    @Test fun noReplayAfterEnableDismissalOrRestart() {
        assertFalse(candidate(after = now))
        assertFalse(candidate(modified = now - 1, after = now))
        assertFalse(candidate(modified = now - 300_001))
        assertFalse(candidate(modified = now + 1))
        assertTrue(candidate(modified = now - 10_000))
    }

    @Test fun recheckClipboardAndFieldAfterQuery() {
        assertTrue(ScreenshotRules.canCopy(now, 0, null, false))
        assertTrue(ScreenshotRules.canCopy(now, 0, now - 1, false))
        assertFalse(ScreenshotRules.canCopy(now, 0, now + 1, false))
        assertFalse(ScreenshotRules.canCopy(now, 0, now, false))
        assertFalse(ScreenshotRules.canCopy(now, 0, 0, false))
        assertFalse(ScreenshotRules.canCopy(now, now + 1, null, false))
        assertFalse(ScreenshotRules.canCopy(now, 0, null, true))
    }
}
