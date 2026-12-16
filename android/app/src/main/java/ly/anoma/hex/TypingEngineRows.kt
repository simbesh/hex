package ly.anoma.hex

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlin.concurrent.thread
import ly.anoma.hex.typing.GboardClient
import ly.anoma.hex.typing.GboardModelFile
import ly.anoma.hex.typing.GboardService
import ly.anoma.hex.typing.TypingPreferences

/** Labs experiment: import first, then explicitly select the English typing engine. */
@Composable
internal fun TypingEngineRows(typing: TypingPreferences, revision: Int) {
    val context = LocalContext.current
    val app = context.applicationContext
    val resources = context.resources
    val selected = remember(revision) { typing.fork.gboardTyping }
    var available by remember { mutableStateOf(GboardModelFile.available(GboardService.directory(app))) }
    var choosing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var clearStatus by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    val supportedAbi = remember { android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a") }
    val installed = remember {
        try { app.packageManager.getApplicationInfo("com.google.android.inputmethod.latin", 0).sourceDir }
        catch (_: android.content.pm.PackageManager.NameNotFoundException) { null }
    }
    fun importModel(source: () -> java.io.InputStream?) {
        if (busy) return
        busy = true
        thread(name = "hex-gboard-import") {
            val success = try {
                supportedAbi && source()?.use { GboardModelFile.install(it, GboardService.directory(app)); true } == true
            } catch (_: Exception) { false }
            Handler(Looper.getMainLooper()).post {
                busy = false
                available = GboardModelFile.available(GboardService.directory(app))
                status = resources.getString(if (success) R.string.prediction_imported else R.string.prediction_import_failed)
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel { app.contentResolver.openInputStream(uri) }
    }
    Entry(stringResource(R.string.prediction_model), stringResource(R.string.prediction_model_detail),
        value = stringResource(if (selected) R.string.prediction_gboard else R.string.prediction_hex),
        action = { choosing = true })
    Rule()
    Entry(stringResource(R.string.prediction_import), status ?: stringResource(R.string.prediction_import_detail),
        value = if (busy) "…" else "›", action = { if (!busy) importing = true })
    if (available) {
        Rule()
        Entry(stringResource(R.string.prediction_clear_learning), clearStatus ?: stringResource(R.string.prediction_learning_detail),
            value = if (busy) "…" else "›", action = { if (!busy) clearing = true })
    }
    if (clearing) AlertDialog(onDismissRequest = { clearing = false },
        title = { Text(stringResource(R.string.prediction_clear_learning)) },
        text = { Text(stringResource(R.string.prediction_clear_learning_detail)) },
        confirmButton = { TextButton(onClick = {
            clearing = false; busy = true
            val client = GboardClient(app)
            thread(name = "hex-gboard-clear") {
                val success = try { client.clearHistory() } finally { client.close() }
                Handler(Looper.getMainLooper()).post {
                    busy = false
                    clearStatus = resources.getString(if (success) R.string.prediction_learning_cleared else R.string.prediction_learning_clear_failed)
                }
            }
        }) { Text(stringResource(R.string.prediction_clear_learning)) } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text(stringResource(R.string.learn_fixes_cancel)) } })
    if (choosing) {
        AlertDialog(onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.prediction_model)) },
            text = {
                Column {
                    Entry(stringResource(R.string.prediction_hex), value = if (!selected) "✓" else "",
                        action = { typing.fork.gboardTyping = false; choosing = false })
                    Entry(stringResource(R.string.prediction_gboard),
                        if (available) stringResource(R.string.prediction_model_detail) else stringResource(R.string.prediction_import_detail),
                        value = if (selected) "✓" else "",
                        action = { if (available && supportedAbi) { typing.fork.gboardTyping = true; choosing = false } })
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.learn_fixes_cancel)) } })
    }
    if (importing) AlertDialog(onDismissRequest = { importing = false },
        title = { Text(stringResource(R.string.prediction_import)) },
        text = { Column {
            if (installed != null) Entry(stringResource(R.string.prediction_installed), action = {
                importing = false; importModel { java.io.File(installed).inputStream() }
            })
            Entry(stringResource(R.string.prediction_choose_apk), action = {
                importing = false; open.launch(arrayOf("*/*"))
            })
        } },
        confirmButton = { TextButton(onClick = { importing = false }) { Text(stringResource(R.string.learn_fixes_cancel)) } })

}
