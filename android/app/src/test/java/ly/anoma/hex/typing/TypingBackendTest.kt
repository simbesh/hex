package ly.anoma.hex.typing

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class TypingBackendTest {
    private class Engine : TypingBackend {
        var context = ""
        var calls = 0
        override fun words(before: String, token: String, taps: List<TypingBackend.Tap>, grid: KeyGrid?, swears: Boolean): TypingBackend.Result {
            calls++; context = before
            return if (token.isEmpty()) TypingBackend.Result(listOf("much", "very"))
                else TypingBackend.Result(listOf("the", "they"), "the")
        }
        override fun swipe(before: String, xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int,
                           grid: KeyGrid, swears: Boolean): List<String> {
            calls++; context = before; return listOf("hello", "help")
        }
    }
    private val model = TypingModel.file(File("src/main/assets/typing/en.hextm"), "en")
    private val grid = KeyGrid(mapOf('t' to KeyPoint(20.0, 20.0), 'g' to KeyPoint(60.0, 20.0), 'e' to KeyPoint(100.0, 20.0)), 40.0, 56.0)
    private fun TypingWord.type(text: String) {
        for (c in text) letter(c.toString(), grid.centres.getValue(c).x, 20.0, grid)
    }
    @Test fun oneBackendOwnsTapsCorrectionNextWordsAndSwipeWithFullContext() {
        val engine = Engine(); val decoder = SpatialDecoder(model, engine); val word = TypingWord(decoder, true)
        word.reset("I would like "); word.type("tge")
        assertEquals("the", word.replacement())
        assertTrue(word.strip().any { it.text == "the" && it.kind == Suggestion.Kind.Fix })
        assertEquals(Correction("tge", "the"), word.finish())
        assertEquals("I would like ", engine.context)
        assertEquals(listOf("much", "very"), word.predictions("thank you so "))
        assertEquals("thank you so ", engine.context)
        decoder.swipe.prepare(false, "would you like to ")
        assertEquals("hello", decoder.swipe.decode(doubleArrayOf(20.0, 60.0), doubleArrayOf(20.0, 20.0), null, 2, grid, "to", 3).candidates.first().text)
        assertEquals("would you like to ", engine.context)
        // The bundled engine has no native dependency when selected again.
        assertNull(SpatialDecoder(model).backend)
    }
    @Test fun rejectedNativeCorrectionsStayBlockedAfterUpstreamMerge() {
        val word = TypingWord(SpatialDecoder(model, Engine()), true)
        word.type("tge")
        assertNull(word.finish(blocked = { original, replacement -> original == "tge" && replacement == "the" }))
    }
    @Test fun apostropheInvalidatesNativeCandidates() {
        val engine = Engine(); val word = TypingWord(SpatialDecoder(model, engine), true)
        word.type("tge"); word.strip(); val calls = engine.calls
        word.apostrophe("'"); word.strip()
        assertTrue(engine.calls > calls)
    }
    @Test fun restoredWordsAreNeverAutomaticallyCorrectedAndShortcutsStillWin() {
        val engine = Engine(); val decoder = SpatialDecoder(model, engine); val word = TypingWord(decoder, true)
        word.restored("tge", ""); assertNull(word.replacement())
        decoder.personal = PersonalWords(model, emptyList(), mapOf("tge" to "my phrase"))
        assertEquals("my phrase", word.replacement())
    }
    @Test fun unsupportedLanguagesAndAddressContextsDoNotReachBackend() {
        val engine = Engine(); val word = TypingWord(SpatialDecoder(model, engine), true)
        word.standIn = true; word.type("tge")
        assertNull(word.replacement()); assertTrue(word.predictions("thank you so ").isEmpty()); word.strip()
        assertEquals(0, engine.calls)
        word.standIn = false
        assertTrue(word.predictions("person@example.com ").isEmpty())
        assertEquals(0, engine.calls)
    }
}
