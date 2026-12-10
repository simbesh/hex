package ly.anoma.hex.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal object ClipboardImageRules {
    fun matches(image: String, accepted: List<String>) =
        image.startsWith("image/") && image.length > "image/".length && '*' !in image &&
            accepted.any { it == image || it == "image/*" || it == "*/*" }

    fun remaining(copiedAt: Long, now: Long, dismissedAt: Long): Long {
        val age = now - copiedAt
        return if (copiedAt > dismissedAt && age in 0 until JustCopied.FRESH_MS) JustCopied.FRESH_MS - age else 0
    }
}

internal fun ClipDescription.mayHaveClipboardImage() =
    hasMimeType("image/*") || hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST) || hasMimeType("application/octet-stream")

internal fun ClipData.imageUri(): Uri? = (0 until itemCount).firstNotNullOfOrNull { index ->
    getItemAt(index).uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
}

internal sealed interface ClipboardPreview {
    val copiedAt: Long
    data class Text(override val copiedAt: Long, val text: String) : ClipboardPreview
    data class Image(override val copiedAt: Long, val uri: Uri, val mimeType: String, val thumbnail: Bitmap) : ClipboardPreview
}

/** Preview the current clipboard even in fields that expose images only through Android's ordinary Paste action. */
internal class ClipboardPreviews(context: Context, private val clipboard: ClipboardManager,
                                 private val changed: () -> Unit) {
    private val resolver = context.contentResolver
    private val edge = (40 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val decoder = Dispatchers.IO.limitedParallelism(1)
    private var loading: Job? = null
    private var request: Request? = null
    private var dismissedAt = 0L
    var preview: ClipboardPreview? = null
        private set

    private data class Request(val copiedAt: Long, val images: Boolean, val text: Boolean)

    fun refresh(images: Boolean, text: Boolean) {
        val description = if (images || text) clipboard.primaryClipDescription else null
        val next = description?.takeIf { it.eligible() }?.let {
            Request(it.timestamp, images && it.mayHaveClipboardImage(), text && it.hasMimeType("text/*"))
        }?.takeIf { it.images || it.text }
        if (next == request) return
        loading?.cancel()
        request = next
        setPreview(null)
        if (next == null) return

        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount == 0 || clip.description.timestamp != next.copiedAt || !clip.description.eligible()) return
        val uri = if (next.images) clip.imageUri() else null
        val textValue = clip.getItemAt(0).text?.takeIf { next.text && it.length <= ClipboardRules.MAX_LENGTH }
            ?.toString()?.takeIf { it.isNotBlank() }
        loading = scope.launch {
            val image = uri?.let {
                withContext(decoder) {
                    runCatching { ClipboardImageFiles.thumbnail(edge) { resolver.openInputStream(uri) } }.getOrNull()
                        ?.let { (type, thumbnail) -> ClipboardPreview.Image(next.copiedAt, uri, type, thumbnail) }
                }
            }
            val current = image ?: textValue?.let { ClipboardPreview.Text(next.copiedAt, it) } ?: return@launch
            if (!isCurrent(current)) return@launch
            setPreview(current)
            delay(remaining(next.copiedAt))
            setPreview(null)
        }
    }

    fun isCurrent(item: ClipboardPreview): Boolean =
        clipboard.primaryClipDescription?.let { it.timestamp == item.copiedAt && it.eligible() } == true

    fun dismiss(item: ClipboardPreview) {
        dismissedAt = maxOf(dismissedAt, item.copiedAt)
        if (preview == item) {
            loading?.cancel()
            setPreview(null)
        }
    }

    fun close() = scope.cancel()

    private fun ClipDescription.eligible() = remaining(timestamp) > 0 &&
        extras?.getBoolean(ClipboardRules.SENSITIVE) != true && extras?.getBoolean(ClipboardRules.OWN) != true

    private fun remaining(copiedAt: Long) = ClipboardImageRules.remaining(copiedAt, System.currentTimeMillis(), dismissedAt)

    private fun setPreview(item: ClipboardPreview?) {
        if (preview == item) return
        preview = item
        changed()
    }
}
