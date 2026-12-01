package ly.anoma.hex.updates

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest

class ForkUpdaterTest {
    private fun asset(code: Int = 11, base: String = "0.2.3"): JSONObject {
        val version = "$base+simbesh.$code"
        return JSONObject().put("name", "hex-remote-$version-arm64.apk").put("state", "uploaded")
            .put("size", 100).put("digest", "sha256:" + "a".repeat(64))
            .put("browser_download_url", "https://github.com/simbesh/hex/releases/download/android-v${version.replace("+", "%2B")}/hex-remote-${version.replace("+", "%2B")}-arm64.apk")
    }
    private fun release(code: Int = 11, base: String = "0.2.3") = JSONObject()
        .put("tag_name", "android-v$base+simbesh.$code").put("draft", false).put("prerelease", true)
        .put("assets", JSONArray().put(asset(code, base)))
    private fun latest(vararg values: JSONObject, installed: Long = 10) =
        ForkRelease.latest(JSONArray(values.toList()).toString(), installed)

    @Test fun `fork prereleases are ordered by build code not publication order or upstream version`() {
        assertEquals(13L, latest(release(11, "9.0.0"), release(13), release(12))!!.code)
        assertEquals("0.2.3+simbesh.13", latest(release(13))!!.version)
    }
    @Test fun `current older drafts and unrelated releases are ignored`() {
        assertNull(latest(release(9), release(10), release(11).put("draft", true), release(12).put("tag_name", "v9.0.0")))
    }
    @Test fun `wrong repository asset tag name and checksum cannot become updates`() {
        for (change in listOf<(JSONObject) -> Unit>(
            { it.put("browser_download_url", it.getString("browser_download_url").replace("simbesh", "someone")) },
            { it.put("browser_download_url", it.getString("browser_download_url") + "?token=anything") },
            { it.put("digest", "sha256:bad") }, { it.put("size", ForkRelease.MAX_APK + 1) },
            { it.put("state", "new") }, { it.put("name", "other.apk") },
            { it.put("browser_download_url", it.getString("browser_download_url").replace("android-v0.2.3", "android-v0.2.4")) }
        )) {
            val candidate = release(); change(candidate.getJSONArray("assets").getJSONObject(0))
            assertNull(latest(candidate))
        }
    }
    @Test fun `duplicate APK assets are rejected`() {
        assertNull(latest(release().put("assets", JSONArray().put(asset()).put(asset()))))
    }
    @Test fun `redirect destinations must remain HTTPS on known GitHub hosts`() {
        assertTrue(ForkTransfer.allowed("https://release-assets.githubusercontent.com/example?signature=x"))
        for (url in listOf("http://github.com/file", "https://github.com.evil.test/file", "https://user:pass@github.com/file",
            "https://github.com:8443/file", "https://127.0.0.1/file", "file:///tmp/update.apk")) assertFalse(ForkTransfer.allowed(url))
    }
    private val bytes = "signed apk fixture bytes".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun copy(data: ByteArray = bytes, size: Long = bytes.size.toLong(), digest: String = hash,
                     cancelled: () -> Boolean = { false }): ByteArray {
        val out = ByteArrayOutputStream()
        ForkTransfer.copyVerified(ByteArrayInputStream(data), out, size, digest, cancelled)
        return out.toByteArray()
    }
    @Test fun `complete downloads verify and preserve all bytes`() { assertArrayEquals(bytes, copy()) }
    @Test fun `truncation oversize tampering and cancellation are rejected`() {
        for (attempt in listOf<() -> Unit>(
            { copy(bytes.copyOf(bytes.size - 1)) }, { copy(bytes + 1) },
            { copy(digest = "b".repeat(64)) }, { copy(cancelled = { true }) }
        )) assertThrows(IOException::class.java) { attempt() }
    }
    private fun identity(packageName: String = "ly.anoma.hex.remote", code: Long = 11,
                         version: String = "0.2.3+simbesh.11", signers: Set<String> = setOf("original"), minSdk: Int = 31) {
        ForkInstaller.checkIdentity("ly.anoma.hex.remote", 10, setOf("original"), packageName, code, version, signers,
            minSdk, 36, latest(release())!!)
    }
    @Test fun `only newer matching package version and signer can be installed`() {
        identity()
        for (attempt in listOf<() -> Unit>(
            { identity(packageName = "ly.anoma.hex") }, { identity(code = 10) }, { identity(code = 12) },
            { identity(version = "wrong") }, { identity(signers = setOf("other")) },
            { identity(signers = emptySet()) }, { identity(minSdk = 37) }
        )) assertThrows(IOException::class.java) { attempt() }
    }
}
