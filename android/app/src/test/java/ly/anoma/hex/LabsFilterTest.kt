package ly.anoma.hex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabsFilterTest {
    private val screenshot = listOf("Keyboard", "Save screenshots to clipboard",
        "Show a thumbnail you can tap to paste.")

    @Test fun emptyFilterShowsAllSettings() {
        assertTrue(LabsFilter("").matches(screenshot))
        assertTrue(LabsFilter("   ").matches(screenshot))
    }

    @Test fun matchesAllTermsAcrossHeadingNameAndDescriptionInAnyOrder() {
        assertTrue(LabsFilter("  paste   SCREEN  keyb ").matches(screenshot))
        assertTrue(LabsFilter("thumb").matches(screenshot))
        assertFalse(LabsFilter("paste signature").matches(screenshot))
        assertFalse(LabsFilter("gboard").matches(screenshot))
    }

    @Test fun findsHyphenatedNamesAndLocalizedLabels() {
        assertTrue(LabsFilter("push to talk").matches(listOf("Push-to-talk delay")))
        assertTrue(LabsFilter("push-to-talk").matches(listOf("Push to talk")))
        assertTrue(LabsFilter("ввод").matches(listOf("Голосовой ввод")))
        assertTrue(LabsFilter("截图").matches(listOf("将屏幕截图保存到剪贴板")))
    }
}
