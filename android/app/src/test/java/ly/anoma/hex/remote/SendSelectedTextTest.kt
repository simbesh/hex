package ly.anoma.hex.remote

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class SendSelectedTextTest {
    private fun text(value: CharSequence?, action: String? = Intent.ACTION_PROCESS_TEXT, mime: String? = "text/plain") =
        SendSelectedText.text(action, mime, value)

    @Test fun `selection preserves whitespace Unicode and numeric codes`() {
        for (value in listOf("  hello\n世界 👋  ", "00123456")) assertEquals(value, text(StringBuilder(value)))
    }
    @Test fun `unsupported or malformed external intents do not yield text`() {
        assertNull(text("hello", Intent.ACTION_SEND))
        assertNull(text("hello", null))
        assertNull(text("hello", mime = "text/html"))
        assertNull(text("hello", mime = null))
        for (value in listOf(null, "", " \n\t", "hello\u0000world", "a".repeat(10_001))) assertNull(text(value))
        assertNotNull(text("a".repeat(10_000)))
    }
}
