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

internal class AppUpdater(
    private val activity: AppCompatActivity,
    private val accent: Int,
    private val chip: Int,
    private val background: Int,
) {
    private class MissingReleaseAsset : Exception()
    private class SigningKeyMismatch : Exception()

    private data class Release(val code: Long, val name: String, val hash: String)

    private val size = (24 * activity.resources.displayMetrics.density).toInt()
    private val action = MaterialButton(activity).apply {
        insetTop = 0
        insetBottom = 0
        setPadding(0, 0, 0, 0)
        cornerRadius = size
        iconSize = size
        iconPadding = 0
        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
    }
    private val progress = android.widget.ProgressBar(activity).apply {
        indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
    }
    val button = android.widget.FrameLayout(activity).apply {
        addView(action, -1, -1)
        addView(progress, android.widget.FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER))
    }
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
        action.setOnClickListener {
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
        renderButton("Checking for updates…")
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
            renderButton()
        }
    }

    private fun download(update: Release) = activity.lifecycleScope.launch {
        renderButton("Downloading update…")
        try {
            val apk = withContext(Dispatchers.IO) { verifiedApk(update) }
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".updates", apk)
            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (_: SigningKeyMismatch) {
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("Incompatible update")
                .setMessage("This installation and the GitHub release use different signing keys. " +
                    "Android requires the same key to update. Uninstalling PureWave clears its settings.")
                .setPositiveButton(android.R.string.ok, null)
                .show()
        } catch (e: Exception) {
            android.util.Log.e("AppUpdater", "Failed to install update", e)
            notifyUser("Couldn’t download, verify or open the update.")
        } finally {
            renderButton()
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
            val updateSigners = requireNotNull(candidate.signingInfo).apkContentsSigners.toSet()
            if (signers.isEmpty() || signers != updateSigners) throw SigningKeyMismatch()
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

    private fun renderButton(status: String? = null) {
        val available = release != null && status == null
        val description = status ?: release?.let { "Update now · ${it.name}" } ?: "Check for updates"
        action.isEnabled = status == null
        action.contentDescription = description
        action.tooltipText = description
        action.setBackgroundColor(if (available) accent else chip)
        action.iconTint = android.content.res.ColorStateList.valueOf(if (available) background else accent)
        action.setIconResource(if (status == null) R.drawable.ic_update else 0)
        progress.visibility = if (status == null) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun notifyUser(message: String) =
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
}
