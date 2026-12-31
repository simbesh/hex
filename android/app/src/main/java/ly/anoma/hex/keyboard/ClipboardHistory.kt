package ly.anoma.hex.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.net.Uri
import android.os.PersistableBundle
import android.util.AtomicFile
import java.io.File
import ly.anoma.hex.typing.TypingPreferences
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

internal sealed interface ClipboardContent {
    data class Text(val value: String) : ClipboardContent
}

internal data class ClipboardEntry(val content: ClipboardContent, val copiedAt: Long,
                                   val pinned: Boolean = false, val usedAt: Long = copiedAt) {
    constructor(text: String, copiedAt: Long, pinned: Boolean = false, usedAt: Long = copiedAt) :
        this(ClipboardContent.Text(text), copiedAt, pinned, usedAt)

    val text get() = (content as? ClipboardContent.Text)?.value
}

/** Clipboard history's rules, without Android: what is kept, in which order and for how long. */
internal object ClipboardRules {
    /** Unpinned texts kept, newest first; pinned ones have their own limit. */
    const val RECENT = 20
    val SIZES = listOf(20, 50, 100)
    const val PINNED = 20
    const val MAX_LENGTH = 10_000
    /** ClipDescription.EXTRA_IS_SENSITIVE from Android 13; password managers set the same key below it. */
    const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    /** On Hex's own copies (Home's Copy, the Quick Settings tile, Diagnostics), so a dictation never joins the history. */
    const val OWN = "ly.anoma.hex.extra.OWN_COPY"

    /** Whether a copy is kept: text only, never one marked sensitive or Hex's own, none copied while a password field
     * or a field that asks not to be learned from is open, and nothing blank or very long. */
    fun keeps(text: String?, isText: Boolean, sensitive: Boolean, own: Boolean, secureField: Boolean, noLearning: Boolean) =
        isText && !sensitive && !own && !secureField && !noLearning &&
            text != null && text.isNotBlank() && text.length <= MAX_LENGTH

    /** A clip's description marks it sensitive: the Android 13 constant and the literal key password managers set below
     * it are the same key. [extra] reads one boolean of the description's extras. */
    fun sensitive(extra: (String) -> Boolean) = extra(SENSITIVE)
    /** A clip is one of Hex's own copies ([hexClip]). */
    fun own(extra: (String) -> Boolean) = extra(OWN)

    /** Recopying content keeps its pin and moves it to the top. */
    fun add(items: List<ClipboardEntry>, content: ClipboardContent, at: Long, limit: Int = RECENT): List<ClipboardEntry> {
        val existing = items.firstOrNull { it.content == content }
        if (existing != null && existing.copiedAt > at) return items
        // Images reach the history after their bytes are copied. Respect the original copy time.
        val used = if (content is StoredClipboardImage) maxOf(at, existing?.usedAt ?: 0L) else latest(items, at)
        return ordered(listOf(ClipboardEntry(content, at, existing?.pinned == true, used)) +
            items.filter { it.content != content }, limit)
    }

    fun current(items: List<ClipboardEntry>, limit: Int = RECENT): List<ClipboardEntry> = ordered(items, limit)

    fun latestCopy(items: List<ClipboardEntry>): ClipboardEntry? = items.maxByOrNull { it.copiedAt }

    /** A successful paste refreshes recency without making the item a new copy. */
    fun pasted(items: List<ClipboardEntry>, content: ClipboardContent, now: Long, limit: Int = RECENT): List<ClipboardEntry> {
        if (items.none { it.content == content }) return items
        val latest = latest(items, now)
        return ordered(items.map { if (it.content == content) it.copy(usedAt = latest) else it }, limit)
    }

    private fun latest(items: List<ClipboardEntry>, now: Long) = maxOf(now, (items.maxOfOrNull { it.usedAt } ?: 0L) + 1)

    private fun ordered(items: List<ClipboardEntry>, limit: Int): List<ClipboardEntry> {
        val (pinned, recent) = items.sortedByDescending { it.usedAt }.partition { it.pinned }
        var remaining = ClipboardImageFiles.MAX_HISTORY_BYTES
        fun withinBudget(item: ClipboardEntry): Boolean {
            val bytes = (item.content as? StoredClipboardImage)?.bytes ?: return true
            if (bytes > remaining) return false
            remaining -= bytes
            return true
        }
        return pinned.asSequence().filter(::withinBudget).take(PINNED).toList() +
            recent.asSequence().filter(::withinBudget).take(limit).toList()
    }

    fun pin(items: List<ClipboardEntry>, content: ClipboardContent, on: Boolean, limit: Int = RECENT) =
        ordered(items.map { if (it.content == content) it.copy(pinned = on) else it }, limit)
    fun delete(items: List<ClipboardEntry>, content: ClipboardContent) = items.filter { it.content != content }
    fun clear(items: List<ClipboardEntry>) = items.filter { it.pinned }

    /** Labs › Keyboard › Delete all copied texts: offered only while a text is pinned, since Clear deletes the rest. */
    fun canDeleteAll(enabled: Boolean, items: List<ClipboardEntry>) =
        enabled && items.any { it.pinned && it.content is ClipboardContent.Text }

    fun clearTexts(items: List<ClipboardEntry>) = items.filterNot { it.content is ClipboardContent.Text }

    /** How a kept text reads in the panel: its own lines, each trimmed, without the blank ones. */
    fun preview(text: String) = text.lines().map(String::trim).filter(String::isNotEmpty).joinToString("\n")
}

/** Whether Hex listens for copies at all: only while the lab is on. Off, the listener is never added and the
 * clipboard is never read for history; turning it off removes the listener and deletes everything it kept. */
internal class ClipboardKeeper(private val enabled: () -> Boolean, private val listen: (Boolean) -> Unit,
                               private val read: () -> Unit, private val forget: () -> Unit) {
    var listening = false
        private set
    /** The lab's setting, as Hex starts or as it changes. */
    fun sync() {
        val on = enabled()
        if (on == listening) return
        listening = on
        listen(on)
        if (!on) forget()
    }
    /** Android announced a copy, or the keyboard opened on one it may have missed. */
    fun copied() { if (listening && enabled()) read() }
    /** The keyboard is going away: the listener goes, what was kept stays. */
    fun stop() { if (listening) { listening = false; listen(false) } }
}

/** A copy Hex makes itself (a dictation, a diagnostics report), marked so Clipboard history never keeps it. */
internal fun hexClip(label: CharSequence, text: CharSequence): ClipData = ClipData.newPlainText(label, text).apply {
    description.extras = PersistableBundle().apply { putBoolean(ClipboardRules.OWN, true) }
}

/** Coalesces clipboard-history snapshots and full-wipe deletes onto one background thread so
 * `AtomicFile.finishWrite` (`fsync`) never blocks the IME main thread, and `deleteAll` always
 * orders after or supersedes any queued write. */
internal class ClipboardPersistence<T>(
    private val executor: Executor,
    private val write: (File, T) -> Unit,
    private val remove: (File) -> Unit = { AtomicFile(it).delete() },
) {
    private sealed interface Action<out T> {
        val file: File
        data class Write<T>(override val file: File, val snapshot: T) : Action<T>
        data class Delete(override val file: File) : Action<Nothing>
    }

    private val lock = Any()
    private var pending: Action<T>? = null
    private var running = false

    fun save(file: File, snapshot: T) = enqueue(Action.Write(file, snapshot))
    fun delete(file: File) = enqueue(Action.Delete(file))

    private fun enqueue(action: Action<T>) {
        val start: Boolean
        synchronized(lock) {
            pending = action
            start = !running
            if (start) running = true
        }
        if (start) executor.execute(::drain)
    }

    private fun drain() {
        try {
            while (true) {
                val next = synchronized(lock) {
                    val a = pending ?: run { running = false; return }
                    pending = null
                    a
                }
                runCatching {
                    when (next) {
                        is Action.Write -> write(next.file, next.snapshot)
                        is Action.Delete -> remove(next.file)
                    }
                }
            }
        } catch (t: Throwable) {
            synchronized(lock) { running = false }
            throw t
        }
    }
}

/** Text and original image bytes stay in the app's no-backup directory. */
internal object ClipboardHistory {
    private const val FILE = "clipboard-history.json"
    private data class Snapshot(val seen: Long, val items: List<ClipboardEntry>)

    private var loaded: List<ClipboardEntry>? = null
    private var seen = 0L
    private var generation = 0L

    private val persistence = ClipboardPersistence<Snapshot>(
        executor = Executors.newSingleThreadExecutor { Thread(it, "Hex clipboard history").apply { isDaemon = true } },
        write = ::writeSnapshot,
    )
    private val images = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(2),
        { Thread(it, "Hex clipboard images").apply { isDaemon = true } }, ThreadPoolExecutor.DiscardOldestPolicy())
        .apply { allowCoreThreadTimeOut(true) }

    @Volatile var changed: (() -> Unit)? = null

    private fun targetFile(context: Context) = File(context.noBackupFilesDir, FILE)
    private fun limit(context: Context) = TypingPreferences(context).fork.clipboardHistorySize

    @Synchronized fun items(context: Context): List<ClipboardEntry> {
        if (loaded == null) {
            val entries = read(context)
            loaded = entries
            val ids = entries.mapNotNull { (it.content as? StoredClipboardImage)?.id }.toSet()
            ClipboardImageFiles.directory(context).listFiles()?.forEach { if (it.name !in ids) it.delete() }
        }
        val all = loaded.orEmpty()
        val current = ClipboardRules.current(all, limit(context))
        if (current != all) update(context, current)
        return current
    }

    @Synchronized fun begin(context: Context) {
        items(context)
        seen = maxOf(seen, System.currentTimeMillis())
        write(context)
        changed?.invoke()
    }

    @Synchronized fun copied(context: Context, description: ClipDescription?, clip: () -> ClipData?,
                             secureField: Boolean, noLearning: Boolean, keepImages: Boolean) {
        description ?: return
        val at = description.timestamp.takeIf { it > 0 } ?: System.currentTimeMillis()
        val items = items(context)
        if (at <= seen) return
        seen = at
        val extras = description.extras
        val sensitive = ClipboardRules.sensitive { extras?.getBoolean(it) == true }
        val own = ClipboardRules.own { extras?.getBoolean(it) == true }
        val isText = description.hasMimeType("text/*")
        val mayHaveImage = keepImages && description.mayHaveClipboardImage()
        if (sensitive || own || secureField || noLearning || (!isText && !mayHaveImage)) {
            write(context)
            return
        }
        val current = clip()?.takeIf { description.timestamp == it.description.timestamp && it.itemCount > 0 }
        val image = if (mayHaveImage) current?.imageUri() else null
        if (image != null) {
            captureImage(context.applicationContext, image, at, generation)
            write(context)
            return
        }
        val text = current?.getItemAt(0)?.text?.toString()
        if (ClipboardRules.keeps(text, isText, sensitive, own, secureField, noLearning)) {
            update(context, ClipboardRules.add(items, ClipboardContent.Text(text!!), at, limit(context)))
        } else write(context)
    }

    private fun captureImage(context: Context, uri: Uri, at: Long, epoch: Long) {
        images.execute {
            runCatching {
                ClipboardImageFiles.capture(context, uri) { temporary, image ->
                    keepImage(context, temporary, image, at, epoch)
                }
            }
        }
    }

    @Synchronized private fun keepImage(context: Context, temporary: File, image: StoredClipboardImage, at: Long, epoch: Long) {
        val prefs = TypingPreferences(context)
        if (epoch != generation || !prefs.clipboardHistory || !prefs.fork.pasteCopiedImages) return
        val existing = items(context)
        val next = ClipboardRules.add(existing, image, at, limit(context))
        if (next == existing || next.none { it.content == image }) return
        val target = ClipboardImageFiles.file(context, image.id) ?: return
        if (!target.isFile && !temporary.renameTo(target)) return
        update(context, next)
    }

    @Synchronized fun image(context: Context, id: String): StoredClipboardImage? =
        items(context).firstNotNullOfOrNull { (it.content as? StoredClipboardImage)?.takeIf { image -> image.id == id } }

    @Synchronized fun pasted(context: Context, content: ClipboardContent) =
        update(context, ClipboardRules.pasted(items(context), content, System.currentTimeMillis(), limit(context)))

    @Synchronized fun pin(context: Context, content: ClipboardContent, on: Boolean) =
        update(context, ClipboardRules.pin(items(context), content, on, limit(context)))

    @Synchronized fun delete(context: Context, content: ClipboardContent) =
        update(context, ClipboardRules.delete(items(context), content))

    @Synchronized fun clearUnpinned(context: Context) {
        generation++
        images.queue.clear()
        update(context, ClipboardRules.clear(items(context)))
    }

    // The confirmation covers text only. Keep images, pending image saves and the last seen timestamp.
    @Synchronized fun clearTexts(context: Context) = update(context, ClipboardRules.clearTexts(items(context)))

    @Synchronized fun deleteAll(context: Context) {
        generation++
        images.queue.clear()
        loaded = emptyList(); seen = 0L
        ClipboardImageFiles.directory(context).listFiles()?.forEach { it.delete() }
        persistence.delete(targetFile(context))
        changed?.invoke()
    }

    private fun update(context: Context, items: List<ClipboardEntry>) {
        val previous = loaded.orEmpty()
        loaded = items
        val kept = items.mapNotNull { (it.content as? StoredClipboardImage)?.id }.toSet()
        for (entry in previous) {
            val image = entry.content as? StoredClipboardImage ?: continue
            if (image.id !in kept) ClipboardImageFiles.file(context, image.id)?.delete()
        }
        write(context)
        changed?.invoke()
    }

    private fun read(context: Context): List<ClipboardEntry> = runCatching {
        val json = JSONObject(String(AtomicFile(targetFile(context)).readFully()))
        seen = json.optLong("seen")
        val list = json.getJSONArray("items")
        (0 until list.length()).mapNotNull { i ->
            runCatching {
                val item = list.getJSONObject(i)
                val at = item.getLong("at")
                val content = if (item.has("image")) {
                    val image = item.getJSONObject("image")
                    val id = image.getString("id")
                    val file = ClipboardImageFiles.file(context, id)?.takeIf { it.isFile } ?: return@mapNotNull null
                    StoredClipboardImage(id, image.getString("mimeType"), file.length())
                } else ClipboardContent.Text(item.getString("text"))
                ClipboardEntry(content, at, item.optBoolean("pinned"), item.optLong("usedAt", at))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun write(context: Context) {
        persistence.save(targetFile(context), Snapshot(seen, loaded.orEmpty().toList()))
    }

    private fun writeSnapshot(target: File, snapshot: Snapshot) {
        val json = JSONObject().put("seen", snapshot.seen).put("items", JSONArray().apply {
            for (entry in snapshot.items) {
                val item = JSONObject().put("at", entry.copiedAt).put("pinned", entry.pinned).put("usedAt", entry.usedAt)
                when (val content = entry.content) {
                    is ClipboardContent.Text -> item.put("text", content.value)
                    is StoredClipboardImage -> item.put("image", JSONObject().put("id", content.id).put("mimeType", content.mimeType))
                }
                put(item)
            }
        })
        val bytes = json.toString().toByteArray()
        val file = AtomicFile(target)
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (failure: Throwable) {
            file.failWrite(out)
            throw failure
        }
    }
}
