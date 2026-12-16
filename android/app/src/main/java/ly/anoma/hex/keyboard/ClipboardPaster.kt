package ly.anoma.hex.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.net.Uri
import android.os.PersistableBundle
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.widget.Toast
import ly.anoma.hex.R

/** The editor can accept an image via the IME API or via its own Paste action. */
internal class ClipboardPaster(private val ime: HexKeyboard, private val clipboard: ClipboardManager) {
    private fun pasteImage(uri: Uri, mimeType: String): Boolean {
        val editor = ime.currentInputEditorInfo ?: return false
        if (!ClipboardImageRules.matches(mimeType, editor.contentMimeTypes.orEmpty().toList())) return false
        return try {
            val content = InputContentInfo(uri, ClipDescription("", arrayOf(mimeType)), null)
            ime.currentInputConnection?.commitContent(content, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null) == true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun nativePaste() = ime.currentInputConnection?.performContextMenuAction(android.R.id.paste) == true

    fun pasteCurrent(preview: ClipboardPreview?) {
        val committed = !ime.engine.secure && when (preview) {
            is ClipboardPreview.Image -> pasteImage(preview.uri, preview.mimeType)
            is ClipboardPreview.Text -> false
            null -> pasteCurrentImageWithoutPreview()
        }
        if (committed || nativePaste()) {
            ime.engine.pasted()
            if (preview is ClipboardPreview.Text && ime.feedback.clipboardHistory) {
                ClipboardHistory.pasted(ime, ClipboardContent.Text(preview.text))
            }
        }
    }

    private fun pasteCurrentImageWithoutPreview(): Boolean {
        if (!ime.feedback.keyboardTools && !ime.feedback.fork.pasteCopiedImages) return false
        val types = ime.currentInputEditorInfo?.contentMimeTypes.orEmpty().toList()
        if (types.isEmpty()) return false
        val description = clipboard.primaryClipDescription ?: return false
        if (description.extras?.getBoolean(ClipboardRules.SENSITIVE) == true) return false
        val mime = (0 until description.mimeTypeCount).firstNotNullOfOrNull { index ->
            description.getMimeType(index).takeIf { ClipboardImageRules.matches(it, types) }
        } ?: return false
        val clip = clipboard.primaryClip?.takeIf { it.description.timestamp == description.timestamp } ?: return false
        val uri = clip.imageUri() ?: return false
        return pasteImage(uri, mime)
    }

    fun pasteSaved(content: ClipboardContent) {
        if (ime.engine.secure || !ime.feedback.clipboardHistory || ime.currentInputConnection == null) return
        val pasted = when (content) {
            is ClipboardContent.Text -> ime.currentInputConnection?.commitText(content.value, 1) == true
            is StoredClipboardImage -> pasteSavedImage(content)
        }
        if (pasted) {
            ime.engine.pasted()
            ClipboardHistory.pasted(ime, content)
        }
    }

    private fun pasteSavedImage(image: StoredClipboardImage): Boolean {
        if (ClipboardHistory.image(ime, image.id) != image) return false
        val uri = ClipboardImageFiles.uri(ime, image)
        if (pasteImage(uri, image.mimeType)) return true

        // A native Paste is handled asynchronously by the editor. Leave this image on Android's clipboard so
        // the editor can resolve it there, and mark the internal copy to avoid recapturing it or syncing it.
        val label = ime.getString(R.string.keyboard_clipboard_image)
        val clip = ClipData(label, arrayOf(image.mimeType), ClipData.Item(uri))
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipboardRules.OWN, true) }
        val pasted = try {
            clipboard.setPrimaryClip(clip)
            nativePaste()
        } catch (_: SecurityException) {
            false
        }
        if (!pasted) Toast.makeText(ime, R.string.keyboard_paste_image_failed, Toast.LENGTH_SHORT).show()
        return pasted
    }
}
