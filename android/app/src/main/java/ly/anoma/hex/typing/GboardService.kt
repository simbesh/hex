package ly.anoma.hex.typing

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import java.io.File

/** A native decoder fault cannot take down the IME or its dictation session. Not exported. */
class GboardService : Service() {
    private var native: GboardNative? = null
    private var historyEpoch = 0
    private val personal by lazy { GboardPersonalModel(File(noBackupFilesDir, "gboard-learning")) }
    private val endpoint = object : Binder() {
        @Synchronized override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(DESCRIPTOR)
            val request = requireNotNull(data.readBundle(javaClass.classLoader))
            val result = try { query(request) } catch (_: Exception) { Bundle() } catch (_: LinkageError) { Bundle() }
            result.putInt("historyEpoch", historyEpoch)
            reply?.writeNoException(); reply?.writeBundle(result)
            return true
        }
    }
    override fun onBind(intent: Intent): IBinder = endpoint
    override fun onDestroy() {
        super.onDestroy()
        // This dedicated process owns imported native globals and transient editor context.
        android.os.Process.killProcess(android.os.Process.myPid())
    }
    private fun query(request: Bundle): Bundle {
        val engine = native ?: GboardNative(directory(this), personal).also { native = it }
        if (request.getBoolean("warm")) return Bundle().apply { putBoolean("ready", true) }
        when (request.getString("operation")) {
            "learn" -> {
                // A clear discards learning queued by other clients before that clear.
                if (request.getInt("historyEpoch") != historyEpoch) return Bundle().apply { putBoolean("ok", true) }
                val word = request.getString("word").orEmpty(); val context = request.getString("context").orEmpty()
                require(word.length <= 48 && context.length <= 150)
                personal.learn(word, context)
                return Bundle().apply { putBoolean("ok", true) }
            }
            "personal" -> {
                val words = request.getStringArrayList("personal").orEmpty()
                require(words.size <= 10000 && words.all { it.length <= 48 })
                personal.personalWords(words)
                return Bundle().apply { putBoolean("ok", true) }
            }
            "clear" -> { personal.clearHistory(); historyEpoch++; return Bundle().apply { putBoolean("ok", true) } }
        }
        val before = request.getString("before").orEmpty(); val token = request.getString("token").orEmpty()
        require(before.length <= 1024 && token.length <= TypingWord.MAX_LENGTH)
        val grid = GboardRequest.grid(request)
        val swears = request.getBoolean("swears")
        val result = if (request.getBoolean("swipe")) {
            val xs = requireNotNull(request.getDoubleArray("xs")); val ys = requireNotNull(request.getDoubleArray("ys"))
            require(xs.size in 2..2048 && ys.size == xs.size && xs.all(Double::isFinite) && ys.all(Double::isFinite))
            TypingBackend.Result(engine.swipe(before, xs, ys, request.getDoubleArray("times"), xs.size, grid, swears))
        } else {
            val texts = request.getStringArray("taps").orEmpty()
            val xs = request.getDoubleArray("xs") ?: doubleArrayOf(); val ys = request.getDoubleArray("ys") ?: doubleArrayOf()
            require(texts.size <= TypingWord.MAX_LENGTH && texts.size == xs.size && texts.size == ys.size)
            require(texts.all { it.length == 1 && (it[0].isLetter() || it == "'") })
            require(xs.all(Double::isFinite) && ys.all(Double::isFinite))
            engine.words(before, token, texts.mapIndexed { i, text -> TypingBackend.Tap(text, xs[i], ys[i]) }, grid, swears)
        }
        return Bundle().apply { putStringArrayList("words", ArrayList(result.words)); putString("correction", result.correction) }
    }
    companion object {
        const val DESCRIPTOR = "ly.anoma.hex.GboardDecoder"
        internal fun directory(context: android.content.Context) = File(context.noBackupFilesDir, "gboard/" + GboardModelFile.VERSION)
    }
}

internal object GboardRequest {
    fun putGrid(bundle: Bundle, grid: KeyGrid?) {
        val keys = grid ?: GboardNative.defaultGrid
        bundle.putString("keys", keys.centres.keys.joinToString(""))
        bundle.putDoubleArray("keyX", keys.centres.values.map { it.x }.toDoubleArray())
        bundle.putDoubleArray("keyY", keys.centres.values.map { it.y }.toDoubleArray())
        bundle.putDouble("pitchX", keys.pitchX); bundle.putDouble("pitchY", keys.pitchY)
        keys.space?.let { bundle.putDoubleArray("space", doubleArrayOf(it.left, it.top, it.right, it.bottom)) }
    }
    fun grid(bundle: Bundle): KeyGrid {
        val letters = bundle.getString("keys").orEmpty()
        val xs = requireNotNull(bundle.getDoubleArray("keyX")); val ys = requireNotNull(bundle.getDoubleArray("keyY"))
        val px = bundle.getDouble("pitchX"); val py = bundle.getDouble("pitchY")
        require(letters.length in 1..100 && letters.length == xs.size && xs.size == ys.size)
        require(px.isFinite() && py.isFinite() && px > 0 && py > 0 && xs.all(Double::isFinite) && ys.all(Double::isFinite))
        val space = bundle.getDoubleArray("space")?.let { require(it.size == 4 && it.all(Double::isFinite)); KeyRect(it[0], it[1], it[2], it[3]) }
        return KeyGrid(letters.mapIndexed { i, c -> c to KeyPoint(xs[i], ys[i]) }.toMap(), px, py, space)
    }
}
