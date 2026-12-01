package ly.anoma.hex.updates

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** GitHub prereleases are intentional: the fork publishes development APKs. */
internal data class ForkRelease(val version: String, val code: Long, val url: String, val size: Long, val sha256: String) {
    /** Persist the validated selection in the same format we validate from GitHub. */
    fun json(): String = JSONArray().put(JSONObject()
        .put("tag_name", "android-v$version").put("draft", false)
        .put("assets", JSONArray().put(JSONObject()
            .put("name", "hex-remote-$version-arm64.apk").put("state", "uploaded")
            .put("size", size).put("digest", "sha256:$sha256")
            .put("browser_download_url", url)))).toString()

    companion object {
        const val API = "https://api.github.com/repos/simbesh/hex/releases?per_page=100"
        const val PAGE = "https://github.com/simbesh/hex/releases"
        const val MAX_APK = 400_000_000L
        private val tagPattern = Regex("android-v(\\d+\\.\\d+\\.\\d+\\+simbesh\\.([1-9]\\d*))")

        fun latest(text: String, installedCode: Long): ForkRelease? {
            val releases = JSONArray(text)
            return (0 until releases.length()).mapNotNull { index ->
                runCatching {
                    val release = releases.getJSONObject(index)
                    if (release.optBoolean("draft", false)) return@runCatching null
                    val tag = release.getString("tag_name")
                    val match = tagPattern.matchEntire(tag) ?: return@runCatching null
                    val version = match.groupValues[1]
                    val code = match.groupValues[2].toLong()
                    if (code !in (installedCode + 1)..2_100_000_000L) return@runCatching null
                    val name = "hex-remote-$version-arm64.apk"
                    val assets = release.getJSONArray("assets")
                    val candidates = (0 until assets.length()).map { assets.getJSONObject(it) }
                        .filter { it.optString("name") == name && it.optString("state") == "uploaded" }
                    if (candidates.size != 1) return@runCatching null
                    val asset = candidates.single()
                    val url = asset.getString("browser_download_url")
                    val digest = asset.getString("digest")
                    val size = asset.getLong("size")
                    if (!releaseAsset(url, tag, name) || !digest.matches(Regex("sha256:[0-9a-f]{64}")) || size !in 1..MAX_APK)
                        return@runCatching null
                    ForkRelease(version, code, url, size, digest.removePrefix("sha256:"))
                }.getOrNull()
            }.maxByOrNull { it.code }
        }

        fun releaseAsset(address: String, tag: String, name: String): Boolean {
            val url = address.toHttpUrlOrNull() ?: return false
            return url.isHttps && url.host == "github.com" && url.port == 443 &&
                url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null &&
                url.pathSegments == listOf("simbesh", "hex", "releases", "download", tag, name)
        }
    }
}
