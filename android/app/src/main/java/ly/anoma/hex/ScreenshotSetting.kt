package ly.anoma.hex

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ly.anoma.hex.typing.ForkTypingPreferences

private const val LOCAL_STORAGE = "com.android.externalstorage.documents"

@Composable
internal fun ScreenshotSetting(prefs: ForkTypingPreferences, folder: String?) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    fun failed() = Toast.makeText(context, R.string.save_screenshots_failed, Toast.LENGTH_LONG).show()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Only local storage. Never watch a cloud drive or recursively search a photo library.
        val granted = runCatching {
            require(uri.authority == LOCAL_STORAGE && DocumentsContract.isTreeUri(uri))
            resolver.takePersistableUriPermission(uri, read)
        }.isSuccess
        if (granted) prefs.setScreenshotFolder(uri.toString(), System.currentTimeMillis()) else failed()
    }
    Toggle(stringResource(R.string.save_screenshots), stringResource(R.string.save_screenshots_detail),
        folder != null, noteLines = Int.MAX_VALUE) {
        if (folder == null) {
            val parent = if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) "DCIM" else "Pictures"
            val initial = DocumentsContract.buildDocumentUri(LOCAL_STORAGE, "primary:$parent/Screenshots")
            runCatching { picker.launch(initial) }.onFailure { failed() }
        } else {
            prefs.setScreenshotFolder(null, 0L)
            runCatching { resolver.releasePersistableUriPermission(Uri.parse(folder), read) }
        }
    }
}
