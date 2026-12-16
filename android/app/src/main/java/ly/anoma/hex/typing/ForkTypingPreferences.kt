package ly.anoma.hex.typing

import android.content.SharedPreferences
import ly.anoma.hex.keyboard.ClipboardRules
import ly.anoma.hex.keyboard.PushToTalkDelay

/** Fork-only keyboard settings share the existing typing store and change listener. */
internal class ForkTypingPreferences(private val prefs: SharedPreferences) {
    /** Labs › Typing engine: the bundled Hex model remains the default. */
    var gboardTyping: Boolean
        get() = prefs.getBoolean(GBOARD_TYPING, false)
        set(value) { prefs.edit().putBoolean(GBOARD_TYPING, value).apply() }

    var clipboardHistorySize: Int
        get() = prefs.getInt(CLIPBOARD_HISTORY_SIZE, ClipboardRules.RECENT)
            .takeIf { it in ClipboardRules.SIZES } ?: ClipboardRules.RECENT
        set(value) { prefs.edit().putInt(CLIPBOARD_HISTORY_SIZE,
            value.takeIf { it in ClipboardRules.SIZES } ?: ClipboardRules.RECENT).apply() }

    /** Labs › Keyboard › Paste copied images: allow standalone previews and opt into saving images with Clipboard history. */
    var pasteCopiedImages: Boolean
        get() = prefs.getBoolean(PASTE_COPIED_IMAGES, false)
        set(value) { prefs.edit().putBoolean(PASTE_COPIED_IMAGES, value).apply() }

    var pushToTalkDelayMs: Long
        get() = prefs.getLong(PUSH_TO_TALK_DELAY_MS, PushToTalkDelay.DEFAULT_MS)
            .takeIf { it in PushToTalkDelay.choices } ?: PushToTalkDelay.DEFAULT_MS
        set(value) { prefs.edit().putLong(PUSH_TO_TALK_DELAY_MS, value).apply() }

    companion object {
        const val GBOARD_TYPING = "gboardTyping"
        const val CLIPBOARD_HISTORY_SIZE = "clipboardHistorySize"
        const val PASTE_COPIED_IMAGES = "pasteCopiedImages"
        const val PUSH_TO_TALK_DELAY_MS = "pushToTalkDelayMs"
    }
}
