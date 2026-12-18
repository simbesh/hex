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

    val screenshotFolder: String? get() = prefs.getString(SCREENSHOT_FOLDER, null)
    var screenshotSeen: Long
        get() = prefs.getLong(SCREENSHOT_SEEN, 0L)
        set(value) { prefs.edit().putLong(SCREENSHOT_SEEN, value).apply() }

    fun setScreenshotFolder(folder: String?, now: Long) {
        val edit = prefs.edit()
        if (folder == null) edit.remove(SCREENSHOT_FOLDER).remove(SCREENSHOT_SEEN)
        else edit.putString(SCREENSHOT_FOLDER, folder).putLong(SCREENSHOT_SEEN, now)
        edit.apply()
    }

    var pushToTalkDelayMs: Long
        get() = prefs.getLong(PUSH_TO_TALK_DELAY_MS, PushToTalkDelay.DEFAULT_MS)
            .takeIf { it in PushToTalkDelay.choices } ?: PushToTalkDelay.DEFAULT_MS
        set(value) { prefs.edit().putLong(PUSH_TO_TALK_DELAY_MS, value).apply() }

    companion object {
        const val GBOARD_TYPING = "gboardTyping"
        const val CLIPBOARD_HISTORY_SIZE = "clipboardHistorySize"
        const val PASTE_COPIED_IMAGES = "pasteCopiedImages"
        const val SCREENSHOT_FOLDER = "screenshotFolder"
        private const val SCREENSHOT_SEEN = "screenshotSeen"
        const val PUSH_TO_TALK_DELAY_MS = "pushToTalkDelayMs"
    }
}
