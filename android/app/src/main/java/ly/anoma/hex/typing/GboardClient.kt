package ly.anoma.hex.typing

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Bounded IPC: a slow or crashed imported engine never leaves a key or swipe waiting indefinitely. */
internal class GboardClient(context: Context, private val unavailable: () -> Unit = {}) : TypingBackend, AutoCloseable {
    private val app = context.applicationContext
    @Volatile private var endpoint: IBinder? = null
    @Volatile private var ready = false
    @Volatile private var closed = false
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(1),
        { task -> Thread(task, "hex-gboard-client") }, ThreadPoolExecutor.AbortPolicy())
    private var reported = false
    private fun failed() {
        Handler(Looper.getMainLooper()).post { if (!closed && !reported) { reported = true; unavailable() } }
    }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (closed) return
            endpoint = service
            try { worker.execute {
                ready = transact(Bundle().apply { putBoolean("warm", true) }).getBoolean("ready")
                if (!ready) failed()
            } } catch (_: java.util.concurrent.RejectedExecutionException) { /* Already closed. */ }
        }
        override fun onServiceDisconnected(name: ComponentName) { endpoint = null; ready = false; failed() }
        override fun onBindingDied(name: ComponentName) { endpoint = null; ready = false; failed() }
    }
    private val bound = app.bindService(Intent(app, GboardService::class.java), connection, Context.BIND_AUTO_CREATE)
    private fun transact(request: Bundle): Bundle {
        val binder = endpoint ?: return Bundle()
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(GboardService.DESCRIPTOR); data.writeBundle(request)
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)) return Bundle()
            reply.readException(); reply.readBundle(javaClass.classLoader) ?: Bundle()
        } catch (_: Exception) { failed(); Bundle() } finally { data.recycle(); reply.recycle() }
    }
    private fun query(request: Bundle): Bundle {
        if (!ready || closed) return Bundle()
        return try {
            val future = worker.submit<Bundle> { transact(request) }
            try { future.get(120, TimeUnit.MILLISECONDS) } finally { future.cancel(false) }
        } catch (_: Exception) { failed(); Bundle() }
    }
    override fun words(before: String, token: String, taps: List<TypingBackend.Tap>, grid: KeyGrid?, swears: Boolean): TypingBackend.Result {
        if (token.length > TypingWord.MAX_LENGTH) return TypingBackend.Result()
        val response = query(Bundle().apply {
            putString("before", before.takeLast(1024)); putString("token", token); putBoolean("swears", swears)
            putStringArray("taps", taps.map { it.text }.toTypedArray())
            putDoubleArray("xs", taps.map { it.x }.toDoubleArray()); putDoubleArray("ys", taps.map { it.y }.toDoubleArray())
            GboardRequest.putGrid(this, grid)
        })
        return TypingBackend.Result(response.getStringArrayList("words").orEmpty(), response.getString("correction"))
    }
    override fun swipe(before: String, xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int,
                       grid: KeyGrid, swears: Boolean): List<String> {
        if (count !in 2..2048) return emptyList()
        return query(Bundle().apply {
            putBoolean("swipe", true); putBoolean("swears", swears); putString("before", before.takeLast(1024))
            putDoubleArray("xs", xs.copyOf(count)); putDoubleArray("ys", ys.copyOf(count))
            times?.let { putDoubleArray("times", it.copyOf(count)) }; GboardRequest.putGrid(this, grid)
        }).getStringArrayList("words").orEmpty()
    }
    override fun close() {
        closed = true; ready = false; endpoint = null
        if (bound) app.unbindService(connection)
        worker.shutdownNow()
    }
}
