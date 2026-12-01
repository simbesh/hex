package ly.anoma.hex.updates

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream

class ForkUpdateProvider : FileProvider()

internal object ForkInstaller {
    fun validate(context: Context, release: ForkRelease, file: File) {
        file.inputStream().use { input ->
            ForkTransfer.copyVerified(input, object : OutputStream() {
                override fun write(b: Int) = Unit
                override fun write(b: ByteArray, off: Int, len: Int) = Unit
            }, release.size, release.sha256)
        }
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val current = pm.getPackageInfo(context.packageName, flags)
        val candidate = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("Invalid APK")
        val currentSigners = current.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        val candidateSigners = candidate.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        checkIdentity(context.packageName, current.longVersionCode, currentSigners,
            candidate.packageName, candidate.longVersionCode, candidate.versionName.orEmpty(), candidateSigners,
            candidate.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE, Build.VERSION.SDK_INT, release)
    }

    fun checkIdentity(installedPackage: String, installedCode: Long, installedSigners: Set<String>,
                      packageName: String, code: Long, version: String, signers: Set<String>, minSdk: Int,
                      sdk: Int, release: ForkRelease) {
        if (packageName != installedPackage || code <= installedCode || code != release.code ||
            version != release.version || installedSigners.isEmpty() || signers != installedSigners || minSdk > sdk)
            throw IOException("APK identity, compatibility or signature mismatch")
    }

    /** False means the user must allow this source and return before installation. */
    fun open(context: Context, file: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .apply { clipData = ClipData.newRawUri("Hex Remote update", uri) }
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
