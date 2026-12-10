package ly.anoma.hex.keyboard

import org.junit.Assert.assertEquals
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

    @Test fun `fresh image expires and each copy can be dismissed`() {
        val copiedAt = 1000L
        assertEquals(JustCopied.FRESH_MS, ClipboardImageRules.remaining(copiedAt, copiedAt, 0))
        assertEquals(1L, ClipboardImageRules.remaining(copiedAt, copiedAt + JustCopied.FRESH_MS - 1, 0))
        assertEquals(0L, ClipboardImageRules.remaining(copiedAt, copiedAt + JustCopied.FRESH_MS, 0))
        assertEquals(0L, ClipboardImageRules.remaining(copiedAt, copiedAt - 1, 0))
        assertEquals(0L, ClipboardImageRules.remaining(copiedAt, copiedAt + 1, copiedAt))
        assertEquals(JustCopied.FRESH_MS, ClipboardImageRules.remaining(copiedAt + 1, copiedAt + 1, copiedAt))
    }
}
