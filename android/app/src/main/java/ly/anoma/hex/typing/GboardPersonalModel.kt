package ly.anoma.hex.typing

import com.google.android.keyboard.client.delight5.Decoder
import com.google.android.keyboard.client.delight5.DynamicLm
import java.io.File
import ly.anoma.hex.typing.GboardWire.Companion.encode

/** Native dynamic models, used only on the service's serialized Binder thread. No app text logs. */
internal class GboardPersonalModel(private val directory: File) {
    private val history get() = File(directory, "history.dict")
    private val dictionary get() = File(directory, "personal.dict")
    private var dictionaryWords: List<String>? = null
    private var updates = 0

    private fun descriptor(file: File, type: Int) = encode {
        number(1, type); text(4, file.absolutePath); text(7, "en"); text(8, "US")
    }

    fun load() {
        for ((file, type) in listOf(history to 3, dictionary to 4)) {
            if (file.exists()) check(Decoder.loadLanguageModelNative(encode { bytes(1, descriptor(file, type)) }))
        }
    }

    private fun update(file: File, type: Int, action: (ByteArray) -> Unit) {
        check(directory.isDirectory || directory.mkdirs())
        val model = descriptor(file, type)
        check(DynamicLm.openDynamicLmNative(model))
        try {
            action(model)
            DynamicLm.flushDynamicLmNative(model)
        } finally { DynamicLm.closeDynamicLmNative(model) }
    }

    private fun increment(model: ByteArray, word: String, before: String, count: Int = 1) {
        DynamicLm.incrementNgramInDynamicLmNative(encode {
            message(1) { text(1, word); text(2, before); number(3, count); number(4, System.currentTimeMillis() / 1000) }
            number(2, count); bytes(3, model)
        })
    }

    fun learn(word: String, before: String) {
        val entry = GboardLearning.entry(word, before) ?: return
        // Preserve existing history if its native limit is exceeded; never grow it without bound.
        if (history.length() > 8 * 1024 * 1024) return
        update(history, 3) { model ->
            val context = entry.context.split(' ').filter(String::isNotEmpty)
            // A native contextual n-gram needs the preceding words registered as unigrams too.
            for (previous in context) increment(model, previous, "")
            increment(model, entry.word, "")
            for (length in 1..context.size) increment(model, entry.word, context.takeLast(length).joinToString(" "))
            if (++updates % 128 == 0) DynamicLm.pruneDynamicLmIfNeededNative(encode {
                bytes(1, model); flag(2, true); number(3, System.currentTimeMillis() / 1000 - 90L * 86400); flag(5, true)
            })
        }
    }

    fun personalWords(words: List<String>) {
        val valid = words.take(10000).filter { GboardLearning.word(it) != null }.distinct().sorted()
        if (dictionaryWords == valid) return
        update(dictionary, 4) { model ->
            DynamicLm.clearDynamicLmNative(model)
            for (word in valid) increment(model, word, "")
        }
        dictionaryWords = valid
    }

    fun clearHistory() {
        // Reset the decoder first so no mapped history remains in its current synthetic session.
        Decoder.createOrResetDecoderNative(byteArrayOf())
        if (history.exists()) update(history, 3) { DynamicLm.clearDynamicLmNative(it) }
    }
}
