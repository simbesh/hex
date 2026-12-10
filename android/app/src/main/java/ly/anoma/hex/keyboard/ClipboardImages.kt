package ly.anoma.hex.keyboard

import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal object ClipboardImageRules {
    fun acceptsImages(type: String) = type == "*/*" || type.startsWith("image/")

    fun matches(image: String, accepted: List<String>) =
        image.startsWith("image/") && image.length > "image/".length && '*' !in image &&
            accepted.any { it == image || it == "image/*" || it == "*/*" }

    fun remaining(copiedAt: Long, now: Long, dismissedAt: Long): Long {
        val age = now - copiedAt
        return if (copiedAt > dismissedAt && age in 0 until JustCopied.FRESH_MS) JustCopied.FRESH_MS - age else 0
    }
}

internal data class CopiedImage(val uri: Uri, val mimeType: String, val copiedAt: Long, val thumbnail: Bitmap)

/** Previews the current clipboard image while Hex is shown in a compatible editor. All state is in memory. */
internal class ClipboardImages(context: Context, private val clipboard: ClipboardManager,
                              private val changed: () -> Unit) {
    private val resolver = context.contentResolver
    private val edge = (48 * context.resources.displayMetrics.density).roundToInt()
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val decoder = Dispatchers.IO.limitedParallelism(1)
    private var loading: Job? = null
    private var request: Request? = null
    private var dismissedAt = 0L
    var preview: CopiedImage? = null
        private set

    private data class Request(val copiedAt: Long, val types: List<String>)

    fun refresh(types: List<String>) {
        val description = if (types.isEmpty()) null else clipboard.primaryClipDescription
        val next = description?.takeIf { it.eligible() }?.let { Request(it.timestamp, types) }
        if (next == request) return
        loading?.cancel()
        request = next
        setPreview(null)
        if (next == null) return

        val clip = clipboard.primaryClip ?: return
        if (clip.description.timestamp != next.copiedAt || !clip.description.eligible()) return
        val uri = (0 until clip.itemCount).firstNotNullOfOrNull { index ->
            clip.getItemAt(index).uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
        } ?: return
        loading = scope.launch {
            val image = withContext(decoder) {
                try {
                    val type = resolver.getType(uri)
                    if (type == null || !ClipboardImageRules.matches(type, types)) return@withContext null
                    val thumbnail = resolver.loadThumbnail(uri, Size(edge, edge), null)
                    CopiedImage(uri, type, next.copiedAt, thumbnail)
                } catch (_: IOException) {
                    null
                } catch (_: RuntimeException) {
                    // The source app can revoke or remove the URI while it is being opened.
                    null
                }
            } ?: return@launch
            if (!isCurrent(image, types)) return@launch
            setPreview(image)
            delay(remaining(next.copiedAt))
            setPreview(null)
        }
    }

    /** Recheck the clipboard and field before sending a URI that was previewed asynchronously. */
    fun isCurrent(image: CopiedImage, types: List<String>): Boolean =
        ClipboardImageRules.matches(image.mimeType, types) &&
            clipboard.primaryClipDescription?.let { it.timestamp == image.copiedAt && it.eligible() } == true

    fun dismiss(image: CopiedImage) {
        dismissedAt = maxOf(dismissedAt, image.copiedAt)
        refresh(emptyList())
    }

    fun close() = scope.cancel()

    private fun ClipDescription.eligible() =
        hasMimeType("image/*") && extras?.getBoolean(ClipboardRules.SENSITIVE) != true && remaining(timestamp) > 0

    private fun remaining(copiedAt: Long) = ClipboardImageRules.remaining(copiedAt, System.currentTimeMillis(), dismissedAt)

    private fun setPreview(image: CopiedImage?) {
        if (preview == image) return
        preview = image
        changed()
    }
}
