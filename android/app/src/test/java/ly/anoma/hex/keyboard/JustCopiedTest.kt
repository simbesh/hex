package ly.anoma.hex.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class JustCopiedTest {
    @Test fun thePreviewShowsTheFirstNonblankLine() {
        assertEquals("https://example.com/a", JustCopied.label("\n  https://example.com/a  \nsecond line"))
    }
}
