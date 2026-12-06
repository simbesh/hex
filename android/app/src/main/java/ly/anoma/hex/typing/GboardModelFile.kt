package ly.anoma.hex.typing

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.tukaani.xz.XZInputStream

/** A pinned native ABI and its original full English model, imported locally, never bundled. */
internal object GboardModelFile {
    const val VERSION = "18.6.10.1002251336"
    private const val MAX_APK = 256L * 1024 * 1024
    private data class Asset(val entry: String, val name: String, val size: Long, val hash: String)
    private val library = Asset("lib/arm64-v8a/libintegrated_shared_object.so", "decoder.so", 33995120,
        "fd45696e791c9bca92945a9ad6d3af82b6b690c30913549b5324343660af6302")
    private val model = Asset("res/iZX.dict", "english.dict", 9264824,
        "840cb55e692e142e704299a4cc8f51ea70673e1e7d0c187baa32389fa985df97")

    fun available(directory: File) = listOf(library, model).all { File(directory, it.name).length() == it.size }
    fun verified(directory: File) = listOf(library, model).all { asset ->
        val file = File(directory, asset.name)
        file.isFile && file.length() == asset.size && file.inputStream().use { digest(it) } == asset.hash
    }
    private fun digest(input: InputStream): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16384)
        while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
    private fun copy(input: InputStream, destination: File, limit: Long) {
        destination.outputStream().use { out ->
            val buffer = ByteArray(16384); var total = 0L
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                total += n; require(total <= limit) { "Import too large" }; out.write(buffer, 0, n)
            }
        }
    }
    @Synchronized fun install(input: InputStream, directory: File) {
        val parent = requireNotNull(directory.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val apk = File.createTempFile("gboard-", ".apk", parent)
        val staging = java.nio.file.Files.createTempDirectory(parent.toPath(), "gboard-").toFile()
        try {
            copy(input, apk, MAX_APK)
            ZipFile(apk).use { zip ->
                for (asset in listOf(library, model)) {
                    val entry = requireNotNull(zip.getEntry(asset.entry)) { "Unsupported Gboard APK" }
                    zip.getInputStream(entry).use { packed ->
                        if (asset == model) XZInputStream(packed, 96 * 1024).use { copy(it, File(staging, asset.name), asset.size) }
                        else copy(packed, File(staging, asset.name), asset.size)
                    }
                }
            }
            require(verified(staging)) { "Unsupported Gboard version" }
            // Native code is immutable once installed. Never replace a loaded native library in place.
            for (asset in listOf(library, model)) check(File(staging, asset.name).setReadOnly())
            if (directory.exists()) {
                require(verified(directory)) { "Remove the damaged import before importing again" }
                return
            }
            check(staging.renameTo(directory))
        } finally { apk.delete(); staging.deleteRecursively() }
    }
}
