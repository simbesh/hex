package ly.anoma.hex.remote

import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import ly.anoma.hex.keyboard.ClipboardRules
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** One upload and at most one pending copy. New copies replace pending copies; nothing is saved or retried.
 * The caller checks consent again immediately before networking. */
internal class ClipboardDelivery(private val executor: Executor) {
    private var pending: (() -> Unit)? = null
    private var running = false
    @Synchronized fun submit(send: () -> Unit) {
        pending = send
        if (running) return
        running = true
        executor.execute(::drain)
    }
    @Synchronized fun clear() { pending = null }
    private fun drain() {
        while (true) {
            val job = synchronized(this) {
                val next = pending
                pending = null
                if (next == null) { running = false; return }
                next
            }
            runCatching { job() }
        }
    }
}

/** Android permits the selected default IME to observe copies even while its view is hidden.
 * Owned by the IME service, independently of the on-device clipboard history lab. */
internal class RemoteClipboard(context: Context, private val privateField: () -> Boolean) {
    private val context = context.applicationContext
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val store = RemoteStore(context)
    private val prefs = context.getSharedPreferences(RemoteStore.FILE, Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "Hex clipboard sync").apply { isDaemon = true } }
    private val delivery = ClipboardDelivery(executor)
    private val lock = Any()
    private var generation = 0L
    private var active: RemoteClient? = null
    private var listening = false
    private var seen = 0L
    private val changed = ClipboardManager.OnPrimaryClipChangedListener { copied() }
    private val preferences = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in setOf("clipboardSync", "paired", "enabled")) sync()
    }

    fun start() { prefs.registerOnSharedPreferenceChangeListener(preferences); sync() }
    private fun sync() {
        synchronized(lock) { generation++; active?.cancel(); active = null }
        delivery.clear()
        val on = store.clipboardSync && store.paired
        if (on == listening) return
        listening = on
        if (on) clipboard.addPrimaryClipChangedListener(changed)
        else clipboard.removePrimaryClipChangedListener(changed)
    }
    private fun copied() {
        if (!listening || !store.clipboardSync) return
        val description = clipboard.primaryClipDescription ?: return
        if (description.timestamp > 0 && description.timestamp == seen) return
        seen = description.timestamp
        // Clear queued work even when the replacement is private or not text.
        delivery.clear()
        synchronized(lock) { generation++; active?.cancel(); active = null }
        val extras = description.extras
        val isText = description.hasMimeType("text/*")
        val sensitive = ClipboardRules.sensitive { extras?.getBoolean(it) == true }
        val own = ClipboardRules.own { extras?.getBoolean(it) == true }
        if (!ClipboardRules.keeps("-", isText, sensitive, own, privateField(), false)) return
        // Never coerce a URI: this feature sends plain text, not content-provider data.
        val clip = clipboard.primaryClip ?: return
        val text = clip.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (!ClipboardRules.keeps(text, isText, sensitive, own, privateField(), false) || text!!.contains('\u0000')) return
        val epoch = synchronized(lock) { generation }
        delivery.submit {
            var client: RemoteClient? = null
            try {
                // Decrypt credentials off the keyboard thread and recheck consent before networking.
                val target = store.clipboardSelection() ?: return@submit
                client = RemoteClient(RemoteEndpoint.parse(target.address, target.allowHttp), timeoutSeconds = 5)
                synchronized(lock) {
                    if (epoch != generation || !store.clipboardSync) return@submit
                    active = client
                }
                client.sendClipboard(target.token, text)
            } catch (_: Exception) {
                // No offline replay, clipboard persistence, or payload/error-body logging.
            } finally {
                synchronized(lock) { if (active === client) active = null }
            }
        }
    }
    fun stop() {
        prefs.unregisterOnSharedPreferenceChangeListener(preferences)
        if (listening) clipboard.removePrimaryClipChangedListener(changed)
        listening = false
        synchronized(lock) { generation++; active?.cancel(); active = null }
        delivery.clear()
        executor.shutdown()
    }
}
