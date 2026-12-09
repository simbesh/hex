package ly.anoma.hex.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Shared by the app and keyboard. The token is encrypted with an Android Keystore key; Android
 * backup and device transfer are disabled for the entire app. No audio, codes or transcripts are saved. */
internal class RemoteStore(context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) { prefs.edit().putBoolean("enabled", value).apply() }
    var clipboardSync: Boolean
        get() = prefs.getBoolean("clipboardSync", false)
        set(value) { prefs.edit().putBoolean("clipboardSync", value).apply() }
    var fallback: Boolean
        get() = prefs.getBoolean("fallback", true)
        set(value) { prefs.edit().putBoolean("fallback", value).apply() }
    val paired: Boolean get() = prefs.contains("paired")

    /** Metadata is safe to show even when Android has invalidated the encryption key. */
    fun metadata(): Pair<String, String>? = record()?.let { it.optString("name") to it.optString("address") }

    fun selection(): RemoteTarget? {
        if (!enabled) return null
        return pairedTarget()
    }

    fun clipboardSelection(): RemoteTarget? = if (clipboardSync) pairedTarget() else null

    fun pairedTarget(): RemoteTarget? {
        val saved = record() ?: return null
        val token = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, decode(saved.getString("iv"))))
            cipher.doFinal(decode(saved.getString("token"))).toString(Charsets.UTF_8)
        }.getOrDefault("")
        // A lost key is an explicit remote failure, not silent local inference with fallback disabled.
        return RemoteTarget(saved.optString("address"), saved.optString("machineId"), saved.optString("name"),
            token, saved.optBoolean("allowHttp"), fallback)
    }

    fun save(endpoint: RemoteEndpoint, paired: PairingResult) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.doFinal(paired.token.toByteArray(Charsets.UTF_8))
            val json = JSONObject().put("address", endpoint.url.toString()).put("machineId", paired.machineId)
                .put("name", paired.name).put("allowHttp", endpoint.allowHttp)
                .put("iv", encode(cipher.iv)).put("token", encode(encrypted))
            if (!prefs.edit().putString("paired", json.toString()).putBoolean("clipboardSync", false).commit()) throw RemoteFailure(RemoteProblem.Storage)
        } catch (_: Exception) { throw RemoteFailure(RemoteProblem.Storage) }
    }

    fun forget() { prefs.edit().remove("paired").putBoolean("enabled", false).putBoolean("clipboardSync", false).apply() }
    private fun record() = runCatching { prefs.getString("paired", null)?.let(::JSONObject) }.getOrNull()
    private fun key(): SecretKey = synchronized(KEY_LOCK) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }

    companion object {
        const val FILE = "remote"
        private const val KEY = "hex.remote.token.v1"
        private val KEY_LOCK = Any()
        private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
        private fun decode(text: String) = Base64.decode(text, Base64.NO_WRAP)
    }
}
