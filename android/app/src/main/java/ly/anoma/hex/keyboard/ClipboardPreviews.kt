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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal object ClipboardImageRules {
    fun matches(image: String, accepted: List<String>) =
        image.startsWith("image/") && image.length > "image/".length && '*' !in image &&
            accepted.any { it == image || it == "image/*" || it == "*/*" }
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

/** Preview the system clipboard, or the latest retained copy when the system clipboard is empty. */
internal class ClipboardPreviews(context: Context, private val clipboard: ClipboardManager,
                                 private val changed: () -> Unit) {
    private val context = context.applicationContext
    private val resolver = context.contentResolver
    private val edge = (40 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val decoder = Dispatchers.IO.limitedParallelism(1)
    private var loading: Job? = null
    private var request: Request? = null
    private var dismissedAt: Long? = null
    var preview: ClipboardPreview? = null
        private set

    private data class Request(val copiedAt: Long, val images: Boolean, val text: Boolean,
                               val saved: ClipboardContent? = null)

    fun refresh(images: Boolean, text: Boolean, saved: ClipboardEntry?) {
        val next = if (saved == null) {
            val description = if (images || text) clipboard.primaryClipDescription else null
            description?.takeIf { it.eligible() }?.let {
                Request(it.timestamp, images && it.mayHaveClipboardImage(), text && it.hasMimeType("text/*"))
            }
        } else {
            Request(saved.copiedAt, images && saved.content is StoredClipboardImage,
                text && saved.content is ClipboardContent.Text, saved.content)
        }?.takeIf { (it.images || it.text) && it.copiedAt != dismissedAt }
        if (next == request) return
        loading?.cancel()
        request = next
        setPreview(null)
        if (next == null) return

        val clip = if (next.saved == null) {
            clipboard.primaryClip?.takeIf { it.itemCount > 0 && it.description.timestamp == next.copiedAt &&
                it.description.eligible() } ?: return
        } else null
        val uri = if (next.images) when (val content = next.saved) {
            is StoredClipboardImage -> ClipboardImageFiles.uri(context, content)
            else -> clip?.imageUri()
        } else null
        val textValue = if (next.text) ((next.saved as? ClipboardContent.Text)?.value ?: clip?.getItemAt(0)?.text)
            ?.takeIf { it.length <= ClipboardRules.MAX_LENGTH && it.isNotBlank() }?.toString() else null
        loading = scope.launch {
            val image = uri?.let {
                withContext(decoder) {
                    runCatching { ClipboardImageFiles.thumbnail(edge, square = true) { resolver.openInputStream(uri) } }.getOrNull()
                        ?.let { (type, thumbnail) -> ClipboardPreview.Image(next.copiedAt, uri, type, thumbnail) }
                }
            }
            val current = image ?: textValue?.let { ClipboardPreview.Text(next.copiedAt, it) } ?: return@launch
            if (next.saved == null && clipboard.primaryClipDescription?.let { it.timestamp == next.copiedAt && it.eligible() } != true) return@launch
            setPreview(current)
        }
    }

    fun dismiss(item: ClipboardPreview) {
        if (preview != item) return
        dismissedAt = item.copiedAt
        loading?.cancel()
        setPreview(null)
    }

    fun close() = scope.cancel()

    private fun ClipDescription.eligible() = extras?.getBoolean(ClipboardRules.SENSITIVE) != true &&
        (extras?.getBoolean(ClipboardRules.OWN) != true || mayHaveClipboardImage())

    private fun setPreview(item: ClipboardPreview?) {
        if (preview == item) return
        preview = item
        changed()
    }
}
