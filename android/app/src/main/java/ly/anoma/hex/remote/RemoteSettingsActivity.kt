package ly.anoma.hex.remote

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ly.anoma.hex.*
import ly.anoma.hex.R

/** Mirrors the iOS paired-computer flow using Android's existing settings components. A QR/link
 * only pre-fills address and code. Pair is the sole action that contacts a new server. */
class RemoteSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val link = intent.takeIf { it.action == Intent.ACTION_VIEW }?.dataString
        setContent { HexTheme { RemoteSettings(RemoteStore(this), link, ::finish) } }
    }
}

@Composable
private fun RemoteSettings(store: RemoteStore, link: String?, back: () -> Unit) {
    val context = LocalContext.current
    var deviceName by remember { mutableStateOf(RemoteDeviceName.current(context)) }
    var metadata by remember { mutableStateOf(store.metadata()) }
    var enabled by remember { mutableStateOf(store.enabled) }
    var sendSelected by remember { mutableStateOf(SendSelectedText.enabled(context)) }
    var clipboardSync by remember { mutableStateOf(store.clipboardSync) }
    var fallback by remember { mutableStateOf(store.fallback) }
    val initial = remember(link) { link?.let(RemoteEndpoint::pairingLink) }
    var showPairing by remember { mutableStateOf(metadata == null || initial != null) }
    var address by remember { mutableStateOf(initial?.first.orEmpty()) }
    // Codes never enter savedInstanceState or persistent preferences.
    var code by remember { mutableStateOf(initial?.second.orEmpty()) }
    var allowHttp by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<RemoteProblem?>(null) }
    var scanFailed by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<RemoteClient?>(null) }
    var info by remember { mutableStateOf<RemoteServiceInfo?>(null) }
    var infoError by remember { mutableStateOf<RemoteProblem?>(null) }
    var infoBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val refreshInfo: () -> Unit = {
        scope.launch {
            infoBusy = true; infoError = null; info = null
            try {
                val target = store.pairedTarget() ?: throw RemoteFailure(RemoteProblem.NotPaired)
                val client = RemoteClient(RemoteEndpoint.parse(target.address, target.allowHttp))
                operation = client
                info = withContext(Dispatchers.IO) { client.serviceInfo(target.token) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: RemoteFailure) { infoError = error.problem }
            finally { operation = null; infoBusy = false }
        }
    }
    LaunchedEffect(metadata) { if (metadata != null) refreshInfo() }

    DisposableEffect(Unit) { onDispose { operation?.cancel() } }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { contents ->
            val paired = RemoteEndpoint.pairingLink(contents)
            scanFailed = paired == null
            if (paired != null) { address = paired.first; code = paired.second; problem = null }
        }
    }
    val prompt = stringResource(R.string.remote_scan_prompt)
    Column(Modifier.fillMaxSize().background(colorResource(R.color.page)).safeDrawingPadding()
        .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Action(stringResource(R.string.back), back)
        Label(stringResource(R.string.remote_title), size = 26, weight = FontWeight.SemiBold, lines = 3)
        Label(stringResource(R.string.remote_intro), muted = true, lines = Int.MAX_VALUE)
        Card {
            Toggle(stringResource(R.string.remote_enable), stringResource(R.string.remote_enable_detail), enabled,
                noteLines = Int.MAX_VALUE) { enabled = it; store.enabled = it }
        }
        if (metadata != null && !showPairing) {
            Card {
                Entry(metadata!!.first, metadata!!.second, value = "", noteLines = 3)
                Rule()
                Entry(stringResource(R.string.remote_server_controls), value = "", titleLines = 3)
                Rule()
                Action(stringResource(R.string.remote_forget)) {
                    store.forget(); clipboardSync = false; metadata = null; enabled = false; address = ""; code = ""; showPairing = true
                }
            }
            Card {
                Toggle(stringResource(R.string.remote_clipboard), stringResource(R.string.remote_clipboard_detail), clipboardSync,
                    noteLines = Int.MAX_VALUE) { clipboardSync = it; store.clipboardSync = it }
                Rule()
                Toggle(stringResource(R.string.remote_send_text_setting), stringResource(R.string.remote_send_text_detail), sendSelected,
                    noteLines = Int.MAX_VALUE) { sendSelected = it; SendSelectedText.setEnabled(context, it) }
                info?.let { service ->
                    if (!service.clipboardSupported) Label(stringResource(R.string.remote_clipboard_unsupported), muted = true, lines = Int.MAX_VALUE)
                    else if (!service.clipboardEnabled) Label(stringResource(R.string.remote_clipboard_enable_desktop), muted = true, lines = Int.MAX_VALUE)
                }
            }
            Card {
                Entry(stringResource(R.string.remote_service_details), value = "", titleLines = 2)
                if (infoBusy) Label(stringResource(R.string.remote_loading), muted = true)
                info?.let { service ->
                    Entry(stringResource(R.string.remote_model), service.model, value = "", noteLines = 3)
                    Entry(stringResource(R.string.remote_model_state), stringResource(if (service.modelLoaded) R.string.remote_loaded else R.string.remote_not_loaded), value = "", noteLines = 3)
                    if (service.backend.isNotBlank()) Entry(stringResource(R.string.remote_compute),
                        listOf(service.backend, service.computeDevice).filter { it.isNotBlank() }.joinToString(" · "), value = "", noteLines = 4)
                    Entry(stringResource(R.string.remote_language), service.language, value = "")
                    Entry(stringResource(R.string.remote_mode), service.mode, value = "", noteLines = 3)
                    Entry(stringResource(R.string.remote_cleanup), stringResource(if (service.cleanup) R.string.remote_on else R.string.remote_off), value = "")
                    Entry(stringResource(R.string.remote_transforms), service.transformations.toString(), value = "")
                    Entry(stringResource(R.string.remote_version), service.version + service.fork.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), value = "", noteLines = 3)
                }
                infoError?.let { Label(stringResource(messageFor(it)), lines = Int.MAX_VALUE) }
                if (!infoBusy) Action(stringResource(R.string.remote_refresh), refreshInfo)
                Label(stringResource(R.string.remote_read_only), muted = true, lines = Int.MAX_VALUE)
            }
        } else {
            Label(stringResource(R.string.remote_pair_instructions), muted = true, lines = Int.MAX_VALUE)
            if (initial == null) Action(stringResource(R.string.remote_scan)) {
                scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(prompt).setBeepEnabled(false).setOrientationLocked(false))
            }
            if (scanFailed) Label(stringResource(R.string.remote_invalid_qr), lines = 3)
            Card {
                RemoteField(stringResource(R.string.remote_address), address, !busy, KeyboardType.Uri) {
                    // Pasting Carl's link into this field is also supported, e.g. from an existing phone camera.
                    val pair = RemoteEndpoint.pairingLink(it)
                    if (pair != null) { address = pair.first; code = pair.second } else address = it
                    problem = null
                }
                Rule()
                RemoteField(stringResource(R.string.remote_code), code, !busy, KeyboardType.Ascii) { code = it; problem = null }
                Rule()
                RemoteField(stringResource(R.string.remote_device_name), deviceName, !busy, KeyboardType.Text) { deviceName = it.take(64) }
            }
            Card {
                Toggle(stringResource(R.string.remote_http), stringResource(R.string.remote_http_detail), allowHttp,
                    enabled = !busy, noteLines = Int.MAX_VALUE) { allowHttp = it }
            }
            if (problem != null) Label(stringResource(messageFor(problem!!)), lines = Int.MAX_VALUE)
            if (busy) {
                Label(stringResource(R.string.remote_pairing), muted = true)
                Action(stringResource(R.string.home_cancel)) { operation?.cancel() }
            } else {
                val ready = enabled && address.isNotBlank() && code.isNotBlank() && deviceName.isNotBlank()
                Box(Modifier.fillMaxWidth().background(colorResource(if (ready) R.color.ink else R.color.modifier),
                    androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                    .clickable(enabled = ready, role = Role.Button) {
                        busy = true; problem = null
                        scope.launch {
                            try {
                                val endpoint = RemoteEndpoint.parse(address, allowHttp)
                                val client = RemoteClient(endpoint)
                                operation = client
                                val paired = withContext(Dispatchers.IO) { client.pair(code, deviceName.trim()) }
                                ensureActive()
                                withContext(Dispatchers.IO) { store.save(endpoint, paired) }
                                metadata = store.metadata(); clipboardSync = store.clipboardSync; code = ""; showPairing = false
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: RemoteFailure) { if (error.problem != RemoteProblem.Cancelled) problem = error.problem }
                            finally { operation = null; busy = false }
                        }
                    }.padding(16.dp)) {
                    Label(stringResource(R.string.remote_pair), inverted = ready, weight = FontWeight.SemiBold)
                }
                if (!enabled) Label(stringResource(R.string.remote_enable_first), muted = true, lines = 3)
            }
        }
        Card {
            Toggle(stringResource(R.string.remote_fallback), stringResource(R.string.remote_fallback_detail), fallback,
                noteLines = Int.MAX_VALUE) { fallback = it; store.fallback = it }
        }
        Label(stringResource(R.string.remote_network), muted = true, size = 13, lines = Int.MAX_VALUE)
    }
}

@Composable
private fun RemoteField(label: String, value: String, enabled: Boolean, type: KeyboardType, change: (String) -> Unit) {
    val ink = colorResource(R.color.ink)
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(label, size = 13, muted = true)
        BasicTextField(value, { change(it.take(2048)) }, enabled = enabled, singleLine = true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp).semantics { contentDescription = label },
            textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp), cursorBrush = SolidColor(ink),
            keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false))
    }
}

internal fun messageFor(problem: RemoteProblem) = when (problem) {
    RemoteProblem.Unsupported -> R.string.remote_details_unsupported
    RemoteProblem.Address -> R.string.remote_error_address
    RemoteProblem.PairingCode -> R.string.remote_error_code
    RemoteProblem.NotPaired -> R.string.remote_error_revoked
    RemoteProblem.Timeout -> R.string.remote_error_timeout
    RemoteProblem.Busy -> R.string.remote_error_busy
    RemoteProblem.Model -> R.string.remote_error_model
    RemoteProblem.Response -> R.string.remote_error_response
    RemoteProblem.Storage -> R.string.remote_error_storage
    RemoteProblem.Cancelled -> R.string.home_cancel
    RemoteProblem.Unreachable -> R.string.remote_error_connection
}
