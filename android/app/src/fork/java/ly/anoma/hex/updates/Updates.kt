package ly.anoma.hex.updates

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.flow.MutableStateFlow
import ly.anoma.hex.Action
import ly.anoma.hex.Card
import ly.anoma.hex.Entry
import ly.anoma.hex.Label
import ly.anoma.hex.R
import ly.anoma.hex.Rule
import ly.anoma.hex.Toggle
import ly.anoma.hex.keyboard.StripNotice
import java.io.File
import java.util.concurrent.Executors

/** Only the fork APK uses this updater. Play and upstream Preview keep their own implementations. */
internal object Updates {
    private enum class Phase { Idle, Checking, Current, Available, Downloading, Ready, Verifying, Failed }
    private data class View(val phase: Phase = Phase.Idle, val release: ForkRelease? = null,
                            val percent: Int = 0, val installPermission: Boolean = false)
    private val state = MutableStateFlow(View())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Hex fork updates") }
    private val main = Handler(Looper.getMainLooper())
    private var transfer: ForkTransfer? = null
    private var busy = false
    private var pendingInstall = false
    private const val INTERVAL = 6 * 60 * 60 * 1000L
    private fun prefs(c: Context) = c.getSharedPreferences("fork-updates", Context.MODE_PRIVATE)
    private fun installed(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0)
    private fun folder(c: Context) = File(c.cacheDir, "fork-updates")
    private fun apk(c: Context, release: ForkRelease) = File(folder(c), "update-${release.code}.apk")

    fun appOpened(context: Context) {
        val c = context.applicationContext
        if (pendingInstall && !busy && c.packageManager.canRequestPackageInstalls()) {
            pendingInstall = false
            install(c)
            return
        }
        if (!busy && state.value.phase != Phase.Ready && prefs(c).getBoolean("automatic", true) &&
            System.currentTimeMillis() - prefs(c).getLong("checked", 0) >= INTERVAL) check(c)
    }

    // No update I/O on keyboard show or dictation paths.
    @Suppress("UNUSED_PARAMETER")
    fun keyboardShown(context: Context, secure: Boolean, show: (StripNotice?) -> Unit) = Unit

    private fun check(c: Context) {
        if (busy) return
        busy = true; pendingInstall = false
        state.value = View(Phase.Checking)
        val request = ForkTransfer(); transfer = request
        worker.execute {
            val result = runCatching { request.latest(installed(c).longVersionCode) }
            prefs(c).edit().putLong("checked", System.currentTimeMillis()).apply()
            main.post {
                busy = false; transfer = null
                state.value = if (result.isFailure) View(Phase.Failed)
                    else result.getOrNull()?.let { View(Phase.Available, it) } ?: View(Phase.Current)
            }
        }
    }

    private fun download(c: Context, release: ForkRelease) {
        if (busy) return
        busy = true
        state.value = View(Phase.Downloading, release)
        val request = ForkTransfer(); transfer = request
        worker.execute {
            val result = runCatching {
                val file = request.download(release, folder(c)) { percent ->
                    state.value = View(Phase.Downloading, release, percent)
                }
                ForkInstaller.validate(c, release, file)
            }
            if (result.isFailure || request.isCancelled) apk(c, release).delete()
            main.post {
                busy = false; transfer = null
                // A cancellation returns to Available; late progress cannot re-enable install.
                state.value = View(when { request.isCancelled -> Phase.Available; result.isSuccess -> Phase.Ready; else -> Phase.Failed }, release)
            }
        }
    }

    private fun install(c: Context) {
        val release = state.value.release ?: return
        if (busy) return
        busy = true
        state.value = View(Phase.Verifying, release)
        worker.execute {
            val result = runCatching { ForkInstaller.validate(c, release, apk(c, release)) }
            main.post {
                busy = false
                if (result.isFailure) {
                    apk(c, release).delete(); state.value = View(Phase.Failed, release)
                } else {
                    val opened = runCatching { ForkInstaller.open(c, apk(c, release)) }
                    pendingInstall = opened.getOrNull() == false
                    state.value = if (opened.isFailure) View(Phase.Failed, release)
                        else View(Phase.Ready, release, installPermission = pendingInstall)
                }
            }
        }
    }

    @Composable fun HomeCard() {
        val view = state.collectAsState().value
        if (view.phase in setOf(Phase.Available, Phase.Downloading, Phase.Ready, Phase.Verifying) ||
            (view.phase == Phase.Failed && view.release != null)) UpdateCard(view)
    }

    @Composable private fun UpdateCard(view: View) {
        val c = LocalContext.current.applicationContext
        val release = view.release ?: return
        Card {
            Entry(stringResource(R.string.fork_update_available), release.version, value = "")
            when (view.phase) {
                Phase.Downloading -> {
                    Entry(stringResource(R.string.fork_update_downloading, view.percent), value = "")
                    Action(stringResource(R.string.fork_update_cancel)) { transfer?.cancel() }
                }
                Phase.Verifying -> Entry(stringResource(R.string.fork_update_verifying), value = "")
                Phase.Ready -> {
                    if (view.installPermission) Entry(stringResource(R.string.fork_update_permission), value = "", titleLines = 4)
                    Action(stringResource(R.string.fork_update_install)) { install(c) }
                }
                else -> {
                    if (view.phase == Phase.Failed) Entry(stringResource(R.string.fork_update_download_failed), value = "", titleLines = 4)
                    Action(stringResource(R.string.fork_update_download)) { download(c, release) }
                }
            }
            Label(stringResource(R.string.fork_update_install_note), muted = true, size = 13, lines = 4)
        }
    }

    @Composable fun SettingsCard() {
        val c = LocalContext.current.applicationContext
        val view = state.collectAsState().value
        var automatic by remember { mutableStateOf(prefs(c).getBoolean("automatic", true)) }
        val version = remember { installed(c).versionName.orEmpty() }
        Card {
            Toggle(stringResource(R.string.fork_update_auto), stringResource(R.string.fork_update_auto_detail), automatic) {
                automatic = it; prefs(c).edit().putBoolean("automatic", it).apply()
                if (it) appOpened(c)
            }
            Rule()
            Entry(stringResource(R.string.fork_update_check), stringResource(R.string.fork_update_installed, version),
                value = when (view.phase) {
                    Phase.Checking -> stringResource(R.string.fork_update_checking)
                    Phase.Current -> stringResource(R.string.fork_update_current)
                    Phase.Failed -> if (view.release == null) stringResource(R.string.fork_update_check_failed) else ""
                    else -> ""
                }, action = if (view.phase in setOf(Phase.Checking, Phase.Downloading, Phase.Verifying)) null else ({ check(c) }))
        }
    }
}
