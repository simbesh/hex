package ly.anoma.hex.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ly.anoma.hex.R
import ly.anoma.hex.typing.ForkTypingPreferences

internal object ScreenshotRules {
    // Catch up when Android restarts the IME, without bringing back old screenshots.
    private const val RECENT_MS = 5 * 60_000L
    private val types = setOf("image/png", "image/jpeg", "image/webp")
    fun candidate(name: String, mime: String, bytes: Long, modified: Long, after: Long, now: Long) =
        name.startsWith("Screenshot", ignoreCase = true) &&
            mime in types && bytes > 0 &&
            modified > after && modified in (now - RECENT_MS)..now

    fun canCopy(modified: Long, seen: Long, clipTime: Long?, secure: Boolean) =
        !secure && modified > seen && (clipTime == null || clipTime in 1L until modified)
}

private const val SCREENSHOT = "ly.anoma.hex.extra.SCREENSHOT"
internal fun ClipDescription.isScreenshot() = extras?.getBoolean(SCREENSHOT) == true

/** Media changes are hints only. Read files through the selected directory's read grant.
 * Recheck on keyboard open for devices that skip notifications while the IME is hidden. */
internal class ScreenshotClipboard(context: Context, private val prefs: ForkTypingPreferences,
                                   private val clipboard: ClipboardManager, private val secure: () -> Boolean) {
    private val resolver = context.contentResolver
    private val label = context.getString(R.string.keyboard_clipboard_image)
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private var pending: Job? = null
    private var listening = false
    private val media = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = check(settle = true)
    }
    private val copied = ClipboardManager.OnPrimaryClipChangedListener {
        // A clear also supersedes an earlier file, even if its query is still running.
        if (listening && !clipboard.hasPrimaryClip()) prefs.screenshotSeen = System.currentTimeMillis()
    }

    fun sync() {
        pending?.cancel()
        val enabled = prefs.screenshotFolder != null
        if (listening == enabled) return
        listening = enabled
        if (enabled) {
            clipboard.addPrimaryClipChangedListener(copied)
            runCatching { resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, media) }
        } else stop()
    }

    fun check(settle: Boolean = false) {
        val folder = prefs.screenshotFolder ?: return
        pending?.cancel()
        // Skip the scan itself in password fields. A later non-private editor must not replay it.
        if (secure()) {
            prefs.screenshotSeen = System.currentTimeMillis()
            return
        }
        val after = prefs.screenshotSeen
        pending = scope.launch {
            if (settle) delay(350)
            val result = withContext(worker) { runCatching { latest(Uri.parse(folder), after) } }
            if (folder != prefs.screenshotFolder) return@launch
            if (result.exceptionOrNull() is SecurityException) {
                prefs.setScreenshotFolder(null, 0L)
                return@launch
            }
            val file = result.getOrNull() ?: return@launch
            val seen = prefs.screenshotSeen
            val current = clipboard.primaryClipDescription?.timestamp
            if (ScreenshotRules.canCopy(file.modified, seen, current, secure())) {
                val clip = ClipData(label, arrayOf(file.mime), ClipData.Item(file.uri))
                clip.description.extras = PersistableBundle().apply { putBoolean(SCREENSHOT, true) }
                // The document may have been deleted or its grant revoked during the query.
                if (runCatching { clipboard.setPrimaryClip(clip) }.isFailure) return@launch
            }
            if (file.modified > seen) prefs.screenshotSeen = file.modified
        }
    }

    private data class Image(val uri: Uri, val mime: String, val modified: Long)

    private fun latest(tree: Uri, after: Long): Image? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        var newest: Image? = null
        resolver.query(children, columns, null, null, null)?.use { rows ->
            val now = System.currentTimeMillis()
            while (rows.moveToNext()) {
                val modified = rows.getLong(4)
                val cutoff = newest?.modified ?: after
                if (modified <= cutoff) continue
                val mime = rows.getString(2) ?: continue
                if (!ScreenshotRules.candidate(rows.getString(1).orEmpty(), mime, rows.getLong(3), modified, cutoff, now)) continue
                newest = Image(DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0)), mime, modified)
            }
        }
        return newest
    }

    private fun stop() {
        clipboard.removePrimaryClipChangedListener(copied)
        resolver.unregisterContentObserver(media)
    }

    fun close() {
        scope.cancel()
        if (listening) stop()
        listening = false
    }
}
