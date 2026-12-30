package nl.daglog.recorder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String,
    val builtAt: String,
    val apkFileName: String = ""
)

object AppUpdater {
    fun resolveFeedUrl(archive: LocalArchive): String {
        val custom = archive.updateFeedUrl.trim()
        if (custom.startsWith("https://")) return custom

        val githubDefault = BuildConfig.DEFAULT_UPDATE_FEED_URL.trim()
        if (githubDefault.startsWith("https://")) return githubDefault

        return "${archive.serverUrl.trimEnd('/')}/api/app-version"
    }

    fun isUsingBuiltInGitHub(archive: LocalArchive): Boolean {
        return archive.updateFeedUrl.trim().isBlank() &&
            BuildConfig.DEFAULT_UPDATE_FEED_URL.trim().startsWith("https://")
    }

    fun checkForUpdate(archive: LocalArchive): AppUpdateInfo? {
        val feedUrl = resolveFeedUrl(archive)
        if (!feedUrl.startsWith("https://") && !feedUrl.startsWith("http://")) return null

        val conn = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "Daglog-Android-Updater")
        }

        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val remoteCode = json.optInt("versionCode", 0)
            val remoteName = json.optString("versionName", "").trim()
            val apkUrl = json.optString("apkUrl", "").trim()
            val apkFileName = json.optString("apkFileName", "").trim()
                .ifBlank { apkUrl.substringAfterLast("/").substringBefore("?") }
            val notes = json.optString("notes", "Nieuwe versie beschikbaar.").trim()
            val builtAt = json.optString("builtAt", "").trim()

            if (remoteCode > BuildConfig.VERSION_CODE && apkUrl.startsWith("https://")) {
                AppUpdateInfo(
                    versionCode = remoteCode,
                    versionName = remoteName.ifEmpty { "2.0.$remoteCode" },
                    apkUrl = apkUrl,
                    notes = notes,
                    builtAt = builtAt,
                    apkFileName = apkFileName
                )
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    fun downloadApk(
        context: Context,
        apkUrl: String,
        fileName: String = "",
        onProgress: (Int) -> Unit
    ): File {
        require(apkUrl.startsWith("https://")) { "Update-URL moet HTTPS gebruiken." }
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeName = fileName.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "daglog-update.apk" }
        // Ruim oude gedownloade APK's in cache op
        updatesDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name.endsWith(".apk", ignoreCase = true)) {
                runCatching { old.delete() }
            }
        }
        val target = File(updatesDir, safeName)

        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Daglog-Android-Updater")
            setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
        }

        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Download mislukt (HTTP ${conn.responseCode}).")
            }
            val total = conn.contentLengthLong
            var readTotal = 0L
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                        readTotal += n
                        if (total > 0L) {
                            onProgress(((readTotal * 100L) / total).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
            onProgress(100)
            return target
        } finally {
            conn.disconnect()
        }
    }

    fun installApk(context: Context, apkFile: File): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(settingsIntent) }
            return "Sta 'Onbekende apps installeren' toe voor Mike Drop en tik opnieuw op 'Update installeren'."
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(installIntent)
            null
        }.getOrElse {
            "Kon installatie niet starten: ${it.message ?: "onbekende fout"}."
        }
    }
}
