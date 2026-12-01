package ly.anoma.hex.updates

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

/** No auth, device identifiers, cookies or pairing data go to the update host. */
internal class ForkTransfer {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES).build()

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

    private fun open(address: String): Response {
        var url = address.toHttpUrlOrNull() ?: throw IOException("Invalid URL")
        repeat(6) {
            if (!allowed(url.toString())) throw IOException("Cancelled or invalid host")
            val call = client.newCall(Request.Builder().url(url)
                .header("User-Agent", "HexRemoteUpdater/1")
                .header("Accept", "application/vnd.github+json, application/octet-stream")
                .header("Accept-Encoding", "identity").build())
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

    }
}
