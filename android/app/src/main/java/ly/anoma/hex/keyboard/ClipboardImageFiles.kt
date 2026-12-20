package ly.anoma.hex.keyboard

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal data class StoredClipboardImage(val id: String, val mimeType: String, val bytes: Long) : ClipboardContent

internal object ClipboardImageFiles {
    const val MAX_IMAGE_BYTES = 10L * 1024 * 1024
    const val MAX_HISTORY_BYTES = 64L * 1024 * 1024
    private val idPattern = Regex("[0-9a-f]{64}")

    fun directory(context: Context) = File(context.noBackupFilesDir, "clipboard-images")
    fun file(context: Context, id: String): File? = id.takeIf(idPattern::matches)?.let { File(directory(context), it) }

    fun uri(context: Context, image: StoredClipboardImage): Uri =
        Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT)
            .authority("${context.packageName}.clipboard").appendPath(image.id).build()

    /** Copy the original bytes while Android still grants access to the source. [keep] runs before the temporary file
     * is removed, and moves approved copies into the history directory. */
    fun capture(context: Context, uri: Uri, keep: (File, StoredClipboardImage) -> Unit) {
        val resolver = context.contentResolver
        if (bounds { resolver.openInputStream(uri) } == null) return
        val directory = directory(context).apply { mkdirs() }
        val temporary = File.createTempFile("capture-", ".tmp", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = resolver.openInputStream(uri) ?: return
            val size = input.use { source ->
                temporary.outputStream().use { out ->
                    var total = 0L
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = source.read(buffer)
                        if (count == -1) break
                        total += count
                        if (total > MAX_IMAGE_BYTES) return
                        digest.update(buffer, 0, count)
                        out.write(buffer, 0, count)
                    }
                    out.fd.sync()
                    total
                }
            }
            val mimeType = bounds { temporary.inputStream() }?.mimeType ?: return
            val id = digest.digest().joinToString("") { "%02x".format(it) }
            keep(temporary, StoredClipboardImage(id, mimeType, size))
        } finally {
            temporary.delete()
        }
    }

    fun thumbnail(edge: Int, square: Boolean = false, open: () -> InputStream?): Pair<String, Bitmap>? {
        val (mimeType, width, height) = bounds(open) ?: return null
        val region = if (square && width != height) squareRegion(edge, open) else null
        // Some formats only support full-frame decoding. Bound that decode just as for history tiles.
        val decoded = region ?: open()?.use { BitmapFactory.decodeStream(it, null, options(maxOf(width, height), edge)) }
            ?: return null
        val bitmap = if (square && decoded.width != decoded.height) {
            val crop = centeredSquare(decoded.width, decoded.height)
            Bitmap.createBitmap(decoded, crop.left, crop.top, crop.width(), crop.height()).also { decoded.recycle() }
        } else decoded
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= edge) return mimeType to bitmap
        val scale = edge.toFloat() / longest
        val thumbnail = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        bitmap.recycle()
        return mimeType to thumbnail
    }

    private fun centeredSquare(width: Int, height: Int): Rect {
        val side = minOf(width, height)
        val left = (width - side) / 2
        val top = (height - side) / 2
        return Rect(left, top, left + side, top + side)
    }

    // Sample the short side without decoding the entire length of a scrolling screenshot.
    private fun squareRegion(edge: Int, open: () -> InputStream?): Bitmap? = try {
        open()?.use { input ->
            val decoder = BitmapRegionDecoder.newInstance(input) ?: return@use null
            try {
                val crop = centeredSquare(decoder.width, decoder.height)
                decoder.decodeRegion(crop, options(crop.width(), edge))
            } finally {
                decoder.recycle()
            }
        }
    } catch (_: IOException) {
        null
    }

    private fun options(side: Int, edge: Int) = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (side / inSampleSize > edge * 2) inSampleSize *= 2
    }

    private data class Bounds(val mimeType: String, val width: Int, val height: Int)
    private fun bounds(open: () -> InputStream?): Bounds? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val input = open() ?: return null
        input.use { BitmapFactory.decodeStream(it, null, options) }
        val type = options.outMimeType ?: return null
        if (!ClipboardImageRules.matches(type, listOf("image/*")) || options.outWidth <= 0 || options.outHeight <= 0) return null
        return Bounds(type, options.outWidth, options.outHeight)
    }
}

/** Serves only retained image files, with Android's per-URI read grants. */
class ClipboardImageProvider : ContentProvider() {
    override fun onCreate() = true

    private fun image(uri: Uri): StoredClipboardImage? {
        val context = context ?: return null
        val id = uri.pathSegments.singleOrNull() ?: return null
        return ClipboardHistory.image(context, id)
    }

    override fun getType(uri: Uri): String? = image(uri)?.mimeType

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException()
        val image = image(uri) ?: throw FileNotFoundException()
        val file = ClipboardImageFiles.file(context, image.id) ?: throw FileNotFoundException()
        if (mode != "r") throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            val image = image(uri) ?: return@apply
            val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(image.mimeType)
            addRow(columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> if (extension == null) "image" else "image.$extension"
                    OpenableColumns.SIZE -> image.bytes
                    else -> null
                }
            })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
