package ly.anoma.hex.remote

import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

internal data class RemoteServiceInfo(val version: String, val fork: String, val model: String, val language: String,
    val modelLoaded: Boolean, val mode: String, val cleanup: Boolean, val transformations: Int, val backend: String, val computeDevice: String,
    val clipboardSupported: Boolean = false, val clipboardEnabled: Boolean = false)

internal class PairingResult(val token: String, val machineId: String, val name: String)
internal class RemoteTranscript(val text: String, val raw: String)

/** One cancellable operation. No redirects, retry uploads, cookies, cache, proxies or request logging.
 * A failed response is classified without surfacing its body (which could contain dictated text). */
internal class RemoteClient(private val endpoint: RemoteEndpoint, timeoutSeconds: Long = 120) {
    @Volatile private var cancelled = false
    @Volatile private var call: okhttp3.Call? = null
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS).callTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (endpoint.url.scheme == "http" && (addresses.isEmpty() || addresses.any { !RemoteEndpoint.privateAddress(it) }))
                    throw RemoteFailure(RemoteProblem.Address)
                return addresses
            }
        }).build()

    fun cancel() { cancelled = true; call?.cancel() }

    fun pair(code: String, label: String): PairingResult {
        val body = JSONObject().put("code", code.trim()).put("label", label.take(64)).put("platform", "android").toString()
        val request = Request.Builder().url(endpoint.url.resolve("pair")!!)
            .post(body.toRequestBody("application/json".toMediaType())).build()
        val json = request(request, pairing = true)
        return try {
            val token = json.getString("token")
            val id = json.getString("machineId")
            val name = json.getString("machineLabel")
            if (!token.matches(Regex("hexr_[a-fA-F0-9]{64}")) || id.isBlank() || id.length > 128 || name.isBlank())
                throw RemoteFailure(RemoteProblem.Response)
            PairingResult(token, id, name.take(128))
        } catch (error: RemoteFailure) { throw error }
        catch (_: Exception) { throw RemoteFailure(RemoteProblem.Response) }
    }

    fun serviceInfo(token: String): RemoteServiceInfo {
        val json = request(Request.Builder().url(endpoint.url.resolve("remote/settings")!!)
            .header("Authorization", "Bearer $token").header("X-Hex-Application", "Android").get().build(), pairing = false)
        return try {
            RemoteServiceInfo(json.getString("version"), json.optString("fork"), json.getString("model"),
                json.getString("language"), json.getBoolean("modelLoaded"), json.getString("mode"),
                json.getBoolean("cleanup"), json.getInt("transformations"),
                json.optString("backend", "").takeUnless { it == "null" }.orEmpty(),
                json.optString("computeDevice", "").takeUnless { it == "null" }.orEmpty(),
                json.optBoolean("clipboardSupported"), json.optBoolean("clipboardEnabled"))
        } catch (_: Exception) { throw RemoteFailure(RemoteProblem.Response) }
    }

    fun sendClipboard(token: String, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (text.isBlank() || text.contains('\u0000') || bytes.size > 40_000) throw RemoteFailure(RemoteProblem.Response)
        val json = request(Request.Builder().url(endpoint.url.resolve("remote/clipboard")!!)
            .header("Authorization", "Bearer $token")
            .post(bytes.toRequestBody("text/plain; charset=utf-8".toMediaType())).build(), pairing = false)
        if (!json.optBoolean("copied")) throw RemoteFailure(RemoteProblem.Response)
    }

    fun transcribe(token: String, pcm: ShortArray, count: Int): RemoteTranscript {
        val request = Request.Builder().url(endpoint.url.resolve("remote/dictations?progress=1")!!)
            .header("Authorization", "Bearer $token").header("X-Hex-Application", "Android")
            .post(wav(pcm, count).toRequestBody("audio/wav".toMediaType())).build()
        val json = request(request, pairing = false)
        return try { RemoteTranscript(json.getString("text"), json.optString("raw", json.getString("text"))) }
        catch (_: Exception) { throw RemoteFailure(RemoteProblem.Response) }
    }

    private fun request(request: Request, pairing: Boolean): JSONObject {
        if (cancelled) throw RemoteFailure(RemoteProblem.Cancelled)
        val active = client.newCall(request)
        call = active
        if (cancelled) { active.cancel(); throw RemoteFailure(RemoteProblem.Cancelled) }
        try {
            active.execute().use { response ->
                if (response.code != 200) throw RemoteFailure(when (response.code) {
                    401 -> RemoteProblem.NotPaired
                    403 -> if (pairing) RemoteProblem.PairingCode else RemoteProblem.NotPaired
                    404 -> if (request.method == "GET") RemoteProblem.Unsupported else RemoteProblem.Response
                    409, 429 -> RemoteProblem.Busy
                    503 -> RemoteProblem.Model
                    else -> RemoteProblem.Response
                })
                val source = response.body?.source() ?: throw RemoteFailure(RemoteProblem.Response)
                if (response.header("Content-Type").orEmpty().contains("ndjson")) {
                    // Heartbeats arrive while queued or transcribing. Bound each line and the whole response.
                    var total = 0L
                    while (!source.exhausted()) {
                        val line = source.readUtf8LineStrict(1_048_576)
                        total += line.length
                        if (total > 4_194_304 || cancelled) throw RemoteFailure(
                            if (cancelled) RemoteProblem.Cancelled else RemoteProblem.Response)
                        if (line.isBlank()) continue
                        val event = JSONObject(line)
                        when (event.optString("stage")) {
                            "done" -> return event
                            "failed" -> throw RemoteFailure(problem(event.optString("code")))
                        }
                    }
                    throw RemoteFailure(RemoteProblem.Response)
                }
                if (source.request(1_048_577)) throw RemoteFailure(RemoteProblem.Response)
                return JSONObject(source.readUtf8())
            }
        } catch (error: RemoteFailure) { throw error }
        catch (_: SocketTimeoutException) { throw RemoteFailure(RemoteProblem.Timeout) }
        catch (_: IOException) { throw RemoteFailure(if (cancelled) RemoteProblem.Cancelled else RemoteProblem.Unreachable) }
        catch (_: Exception) { throw RemoteFailure(RemoteProblem.Response) }
        finally { call = null; client.connectionPool.evictAll() }
    }

    companion object {
        private fun problem(code: String) = when (code) {
            "not-paired" -> RemoteProblem.NotPaired
            "queue-full", "stream-busy" -> RemoteProblem.Busy
            "model-not-ready", "model-not-loaded" -> RemoteProblem.Model
            else -> RemoteProblem.Response
        }

        /** Canonical mono PCM16 WAV, matching Carl's iOS upload (16 kHz). Audio stays in memory. */
        fun wav(pcm: ShortArray, count: Int): ByteArray {
            require(count in 0..pcm.size && count <= 16_000 * 60)
            return ByteBuffer.allocate(44 + count * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + count * 2); put("WAVEfmt ".toByteArray())
                putInt(16); putShort(1); putShort(1); putInt(16_000); putInt(32_000); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(count * 2)
                for (i in 0 until count) putShort(pcm[i])
            }.array()
        }
    }
}
