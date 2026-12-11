package ly.anoma.hex.remote

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ly.anoma.hex.Action
import ly.anoma.hex.Card
import ly.anoma.hex.HexTheme
import ly.anoma.hex.Label
import ly.anoma.hex.R
import java.util.concurrent.Executors

/** The component is the Labs setting, as with SpeechRequests. Default-on is an explicit fork preference. */
internal object SendSelectedText {
    private fun component(context: Context) = ComponentName(context, SendTextActivity::class.java)
    fun enabled(context: Context) = context.packageManager.getComponentEnabledSetting(component(context)) !in
        setOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED)
    fun setEnabled(context: Context, on: Boolean) = context.packageManager.setComponentEnabledSetting(component(context),
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP)

    fun text(action: String?, mime: String?, value: CharSequence?): String? {
        if (action != Intent.ACTION_PROCESS_TEXT || mime != "text/plain" || value == null || value.length > 10_000) return null
        return value.toString().takeIf { it.isNotBlank() && !it.contains('\u0000') }
    }
}

/** One explicit selection, one authenticated upload. No clipboard read, history, payload logging or replay.
 * RESULT_CANCELED is intentional: this action never replaces the caller's selected text. */
class SendTextActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var client: RemoteClient? = null
    @Volatile private var stopped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState != null || !SendSelectedText.enabled(this)) { finish(); return }
        val text = runCatching { SendSelectedText.text(intent.action, intent.type,
            intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)) }.getOrNull()
        intent.removeExtra(Intent.EXTRA_PROCESS_TEXT)
        if (text == null) { complete(R.string.remote_send_text_invalid); return }
        val store = RemoteStore(this)
        if (!store.paired) { complete(R.string.remote_send_text_unpaired); return }
        setContent {
            HexTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), contentAlignment = Alignment.BottomCenter) {
                    Card {
                        Label(stringResource(R.string.remote_send_text_sending))
                        Action(stringResource(android.R.string.cancel), ::finish)
                    }
                }
            }
        }
        worker.execute {
            val result = try {
                val target = store.pairedTarget() ?: throw RemoteFailure(RemoteProblem.NotPaired)
                val sending = RemoteClient(RemoteEndpoint.parse(target.address, target.allowHttp), timeoutSeconds = 5)
                client = sending
                if (stopped || !SendSelectedText.enabled(this) || !store.paired) return@execute
                sending.sendClipboard(target.token, text)
                R.string.remote_send_text_sent
            } catch (_: Exception) { R.string.remote_send_text_failed }
            finally { client = null }
            runOnUiThread { if (!stopped && !isFinishing) complete(result) }
        }
    }

    private fun complete(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        stopped = true
        client?.cancel()
        worker.shutdownNow()
        super.onDestroy()
    }
}
