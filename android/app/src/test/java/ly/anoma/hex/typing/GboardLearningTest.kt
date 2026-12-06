package ly.anoma.hex.typing

import org.junit.Assert.*
import org.junit.Test

class GboardLearningTest {
    @Test fun privateAndUnsupportedFieldsNeverTeachTheModel() {
        assertTrue(GboardLearning.allowed(false, false, false, true, false))
        assertFalse(GboardLearning.allowed(true, false, false, true, false))
        assertFalse(GboardLearning.allowed(false, true, false, true, false))
        assertFalse(GboardLearning.allowed(false, false, true, true, false))
        assertFalse(GboardLearning.allowed(false, false, false, false, false))
        assertFalse(GboardLearning.allowed(false, false, false, true, true))
    }
    @Test fun onlyBoundedWordContextIsRetained() {
        assertEquals(GboardLearning.Entry("zorvex", "hello my"), GboardLearning.entry("Zorvex", "some older text hello my "))
        assertEquals("my", GboardLearning.entry("zorvex", "hello. my ")!!.context)
        assertEquals("", GboardLearning.entry("zorvex", "person@example.com ")!!.context)
        assertNull(GboardLearning.entry("secret123", ""))
        assertNull(GboardLearning.entry("person@example.com", ""))
        assertNull(GboardLearning.entry("a".repeat(49), ""))
        assertEquals("can't", GboardLearning.entry("can’t", "")!!.word)
    }
}
