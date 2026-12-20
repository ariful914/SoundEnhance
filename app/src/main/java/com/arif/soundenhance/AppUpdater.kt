package com.arif.soundenhance

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal class AppUpdater(private val activity: AppCompatActivity) {
    private class MissingReleaseAsset : Exception()

    private data class Release(val code: Long, val name: String, val hash: String)

    val button = MaterialButton(activity)
    private var release: Release? = null
    private val permission = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (activity.packageManager.canRequestPackageInstalls()) {
            release?.let { download(it) }
        } else {
            notifyUser("Allow installs from PureWave to update.")
        }
    }

    init {
        button.setOnClickListener {
            val update = release
            when {
                update == null -> check(true)
                activity.packageManager.canRequestPackageInstalls() -> download(update)
                else -> try {
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", activity.packageName, null)))
                } catch (_: RuntimeException) {
                    notifyUser("Open Settings and allow installs from PureWave.")
                }
            }
        }
        check(false)
    }

    private fun check(manual: Boolean) = activity.lifecycleScope.launch {
        button.isEnabled = false
        button.text = "Checking for updates…"
        try {
            release = withContext(Dispatchers.IO) {
                val json = fetch("latest/download/version.json") {
                    JSONObject(it.bufferedReader().readText())
                }
                val code = json.getLong("versionCode")
                val current = activity.packageManager.getPackageInfo(activity.packageName, 0)
                if (code > current.longVersionCode) {
                    Release(code, json.getString("versionName"), json.getString("sha256"))
                } else null
            }
            if (manual && release == null) notifyUser("PureWave is up to date.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: MissingReleaseAsset) {
            if (manual) notifyUser("Update information is unavailable on GitHub.")
        } catch (_: Exception) {
            if (manual) notifyUser("Couldn’t check for updates. Try again later.")
        } finally {
            resetButton()
        }
    }

    private fun download(update: Release) = activity.lifecycleScope.launch {
        button.isEnabled = false
        button.text = "Downloading update…"
        try {
            val apk = withContext(Dispatchers.IO) { verifiedApk(update) }
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".updates", apk)
            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notifyUser("Couldn’t download, verify or open the update.")
        } finally {
            resetButton()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifiedApk(update: Release): File {
        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        val temp = File.createTempFile("download", ".apk", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            fetch("download/build-${update.code}/PureWave.apk") { input ->
                java.security.DigestInputStream(input, digest).use { stream ->
                    temp.outputStream().use { stream.copyTo(it) }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            require(hash.equals(update.hash, ignoreCase = true))
            val pm = activity.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val installed = pm.getPackageInfo(activity.packageName, flags)
            val candidate = requireNotNull(pm.getPackageArchiveInfo(temp.path, flags))
            require(candidate.packageName == installed.packageName)
            require(candidate.longVersionCode == update.code && update.code > installed.longVersionCode)
            val signers = requireNotNull(installed.signingInfo).apkContentsSigners.toSet()
            require(signers.isNotEmpty() && signers == requireNotNull(candidate.signingInfo).apkContentsSigners.toSet())
            val apk = File(dir, "PureWave.apk")
            require(temp.renameTo(apk))
            return apk
        } finally {
            temp.delete()
        }
    }

    private fun <T> fetch(path: String, read: (InputStream) -> T): T {
        val base = "https://github.com/ariful914/SoundEnhance/releases/"
        val connection = URL(base + path).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 10000
            connection.readTimeout = 30000
            connection.useCaches = false
            when (val status = connection.responseCode) {
                200 -> return connection.inputStream.use(read)
                404 -> throw MissingReleaseAsset()
                else -> error("GitHub returned HTTP $status")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun resetButton() {
        button.text = release?.let { "Update Now · ${it.name}" } ?: "Check for updates"
        button.isEnabled = true
    }

    private fun notifyUser(message: String) =
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
}
