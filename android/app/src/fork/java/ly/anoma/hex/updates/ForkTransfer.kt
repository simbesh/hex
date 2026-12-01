package ly.anoma.hex.updates

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** No auth, device identifiers, cookies or pairing data go to the update host. */
internal class ForkTransfer {
    private val active = AtomicReference<Call?>()
    @Volatile private var cancelled = false
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES).build()

    val isCancelled: Boolean get() = cancelled

    fun cancel() { cancelled = true; active.get()?.cancel() }

    fun latest(installedCode: Long): ForkRelease? = open(ForkRelease.API).use { response ->
        val body = response.body ?: throw IOException("Missing response")
        val text = body.byteStream().use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > 2 * 1024 * 1024) throw IOException("Release metadata too large")
                output.write(buffer, 0, count)
            }
            output.toString("UTF-8")
        }
        ForkRelease.latest(text, installedCode)
    }

    fun download(release: ForkRelease, folder: File, progress: (Int) -> Unit): File {
        folder.mkdirs()
        val part = File(folder, "update-${release.code}.part")
        // Android may reuse an installer task for the same content URI. Each build
        // needs its own filename so a subsequent update cannot reopen the old result.
        val target = File(folder, "update-${release.code}.apk")
        folder.listFiles()?.filter { it.extension in setOf("apk", "part") }?.forEach { it.delete() }
        part.delete(); target.delete()
        try {
            open(release.url).use { response ->
                val body = response.body ?: throw IOException("Missing download")
                if (body.contentLength() >= 0 && body.contentLength() != release.size) throw IOException("Size mismatch")
                body.byteStream().use { input -> part.outputStream().use { output ->
                    copyVerified(input, output, release.size, release.sha256, { cancelled }, progress)
                } }
            }
            if (!part.renameTo(target)) throw IOException("Could not store update")
            return target
        } finally { part.delete() }
    }

    private fun open(address: String): Response {
        var url = address.toHttpUrlOrNull() ?: throw IOException("Invalid URL")
        repeat(6) {
            if (cancelled || !allowed(url.toString())) throw IOException("Cancelled or invalid host")
            val call = client.newCall(Request.Builder().url(url)
                .header("User-Agent", "HexRemoteUpdater/1")
                .header("Accept", "application/vnd.github+json, application/octet-stream")
                .header("Accept-Encoding", "identity").build())
            active.set(call)
            if (cancelled) call.cancel()
            val response = call.execute()
            if (response.code == 200) return response
            val next = if (response.code in setOf(301, 302, 303, 307, 308))
                response.header("Location")?.let(url::resolve) else null
            response.close()
            url = next ?: throw IOException("Update server unavailable")
        }
        throw IOException("Too many redirects")
    }

    companion object {
        fun allowed(address: String): Boolean {
            val url = address.toHttpUrlOrNull() ?: return false
            return url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
                url.host in setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
        }

        fun copyVerified(input: InputStream, output: OutputStream, size: Long, expected: String,
                         cancelled: () -> Boolean = { false }, progress: (Int) -> Unit = {}) {
            require(size in 1..ForkRelease.MAX_APK)
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var count = 0L
            var percent = -1
            while (true) {
                if (cancelled()) throw IOException("Cancelled")
                val n = input.read(buffer)
                if (n < 0) break
                count += n
                if (count > size) throw IOException("Download exceeds expected size")
                digest.update(buffer, 0, n); output.write(buffer, 0, n)
                val now = (count * 100 / size).toInt()
                if (now != percent) { percent = now; progress(now) }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (count != size || actual != expected) throw IOException("Update checksum mismatch")
        }
    }
}
