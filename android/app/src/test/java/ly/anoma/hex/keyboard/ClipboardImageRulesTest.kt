package ly.anoma.hex.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardImageRulesTest {
    @Test fun `image MIME type must match what the editor accepts`() {
        assertTrue(ClipboardImageRules.matches("image/png", listOf("image/png")))
        assertTrue(ClipboardImageRules.matches("image/png", listOf("text/plain", "image/*")))
        assertTrue(ClipboardImageRules.matches("image/png", listOf("*/*")))
        assertFalse(ClipboardImageRules.matches("image/png", listOf("image/jpeg")))
        assertFalse(ClipboardImageRules.matches("image/png", listOf("text/plain")))
        assertFalse(ClipboardImageRules.matches("text/plain", listOf("*/*")))
        assertFalse(ClipboardImageRules.matches("image/*", listOf("*/*")))
    }
}
