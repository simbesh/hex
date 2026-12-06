package ly.anoma.hex.typing

import java.util.Locale

/** Only word boundaries committed by this keyboard may teach the imported model. */
internal object GboardLearning {
    data class Entry(val word: String, val context: String)
    fun allowed(secure: Boolean, exact: Boolean, keyEvents: Boolean, learns: Boolean, standIn: Boolean) =
        !secure && !exact && !keyEvents && learns && !standIn

    fun word(text: String): String? = text.replace('\u2019', '\'').lowercase(Locale.ROOT).takeIf {
        it.length in 1..48 && it.first() in 'a'..'z' && it.last() in 'a'..'z' && it.all { c -> c in 'a'..'z' || c == '\'' }
    }

    fun entry(text: String, before: String): Entry? {
        val spelling = word(text) ?: return null
        // Do not retain whole surrounding text, addresses or cross-sentence context.
        val context = before.takeLast(150).substringAfterLast('\n').substringAfterLast('\r').trimEnd().split(Regex("\\s+"))
            .takeLast(2).asReversed().takeWhile { word(it) != null }.asReversed().mapNotNull(::word).joinToString(" ")
        return Entry(spelling, context)
    }
}
