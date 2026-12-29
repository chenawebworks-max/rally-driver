package net.akadventure.bendcast.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import net.akadventure.bendcast.core.update.UpdateLogic
import net.akadventure.bendcast.core.update.UpdateManifest
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

class UpdateInstaller(private val context: Context) {
    fun fetchManifest(): UpdateManifest {
        val body = httpsGet(UpdateLogic.MANIFEST_URL)
        return UpdateLogic.parse(body)
    }

    fun downloadAndVerify(manifest: UpdateManifest): File {
        require(UpdateLogic.isHttps(manifest.apkUrl)) { "Update URL must be HTTPS" }
        val bytes = httpsGetBytes(manifest.apkUrl)
        if (!UpdateLogic.sha256Matches(bytes, manifest.sha256)) {
            throw IllegalStateException("Update checksum did not match")
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "bendcast-update.apk")
        apk.writeBytes(bytes)
        val archive = context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
        if (!UpdateLogic.isSameApp(archive?.packageName)) {
            apk.delete()
            throw IllegalStateException("Downloaded file is not Rally Driver")
        }
        return apk
    }

    fun canInstall(): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun unknownSourcesIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
    }

    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun httpsGet(url: String): String = httpsGetBytes(url).decodeToString()

    private fun httpsGetBytes(url: String): ByteArray {
        require(UpdateLogic.isHttps(url)) { "Only HTTPS updates are allowed" }
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RallyDriver/1.1.2 (Android; net.akadventure.bendcast)")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("Update server HTTP $code")
            val finalUrl = conn.url.toString()
            if (!UpdateLogic.isHttps(finalUrl)) throw IllegalStateException("Update redirected off HTTPS")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}
