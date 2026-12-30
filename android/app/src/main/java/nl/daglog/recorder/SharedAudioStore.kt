package nl.daglog.recorder

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Calendar
import java.util.Locale

data class ArchivePathInfo(
    val monthFolder: String,
    val dayFolder: String,
    val relativeDir: String,
    val hourPrefix: String,
    val fileName: String
)

data class ExportedAudioResult(
    val displayPath: String,
    val fileName: String
)

object SharedAudioStore {
    private const val PREFS_NAME = "daglog_shared_audio_prefs"
    private const val KEY_EXPORTED_SET = "exported_clip_names"
    private const val KEY_LAST_PATH = "last_exported_path"
    private const val KEY_EXPORTED_COUNT = "exported_count"

    private val dutchMonths = arrayOf(
        "januari",
        "februari",
        "maart",
        "april",
        "mei",
        "juni",
        "juli",
        "augustus",
        "september",
        "oktober",
        "november",
        "december"
    )

    fun requiresRuntimeWritePermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
    }

    fun hasWritePermission(context: Context): Boolean {
        if (!requiresRuntimeWritePermission()) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun buildPathInfo(startTimeMs: Long): ArchivePathInfo {
        val cal = Calendar.getInstance().apply { timeInMillis = startTimeMs }
        val monthIdx = cal.get(Calendar.MONTH).coerceIn(0, 11)
        val monthName = dutchMonths[monthIdx]
        val year2 = "%02d".format(Locale.US, cal.get(Calendar.YEAR) % 100)
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val startHour = cal.get(Calendar.HOUR_OF_DAY)
        val endHour = startHour + 1
        val minute = cal.get(Calendar.MINUTE)

        val monthFolder = "$monthName $year2"
        val dayFolder = "$day-$monthName$year2"
        val hourPrefix = "$startHour-${endHour}U"
        val fileName = "${hourPrefix}_%02du%02d.m4a".format(Locale.US, startHour, minute)
        val relativeDir = "${Environment.DIRECTORY_MUSIC}/Daglog/$monthFolder/$dayFolder"

        return ArchivePathInfo(
            monthFolder = monthFolder,
            dayFolder = dayFolder,
            relativeDir = relativeDir,
            hourPrefix = hourPrefix,
            fileName = fileName
        )
    }

    fun getRootRelativeDir(): String = "${Environment.DIRECTORY_MUSIC}/Daglog"

    fun getDisplayRootPath(): String = "Muziek/Daglog"

    fun getTodayDisplayPath(): String {
        val info = buildPathInfo(System.currentTimeMillis())
        return "Muziek/Daglog/${info.monthFolder}/${info.dayFolder}"
    }

    fun getLastExportedPath(context: Context): String? {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_PATH, null)
    }

    fun getExportedCount(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_EXPORTED_COUNT, 0)
    }

    @Synchronized
    fun isAlreadyExported(context: Context, sourceFileName: String): Boolean {
        val set = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_EXPORTED_SET, emptySet()) ?: emptySet()
        return set.contains(sourceFileName)
    }

    @Synchronized
    private fun markExported(context: Context, sourceFileName: String, displayPath: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nextSet = (prefs.getStringSet(KEY_EXPORTED_SET, emptySet()) ?: emptySet()).toMutableSet()
        nextSet.add(sourceFileName)
        prefs.edit()
            .putStringSet(KEY_EXPORTED_SET, nextSet)
            .putString(KEY_LAST_PATH, displayPath)
            .putInt(KEY_EXPORTED_COUNT, nextSet.size)
            .apply()
    }

    /**
     * Copies a recorded .m4a clip to shared device storage under:
     *   Music/Daglog/<maand yy>/<dag-maandyy>/<start-eind>U_<HH>u<MM>.m4a
     * Returns null when storage permission is missing (API 26-28) or the file is invalid.
     */
    fun exportClip(
        context: Context,
        sourceFile: File,
        startTimeMs: Long
    ): ExportedAudioResult? {
        if (!sourceFile.exists() || sourceFile.length() <= 1_000L) return null
        if (!hasWritePermission(context)) return null
        if (isAlreadyExported(context, sourceFile.name)) return null

        val info = buildPathInfo(startTimeMs)
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportViaMediaStore(context.contentResolver, sourceFile, startTimeMs, info)
        } else {
            exportLegacy(context, sourceFile, info)
        }

        if (result != null) {
            markExported(context, sourceFile.name, result.displayPath)
        }
        return result
    }

    /**
     * Syncs all previously recorded internal audio clips that have not yet been copied
     * to the shared Daglog folder. Returns the number of newly exported files.
     */
    fun syncExistingClips(context: Context, archive: LocalArchive): Int {
        if (!hasWritePermission(context)) return 0
        val files = archive.audioDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".m4a") && it.length() > 1_000L }
            ?.sortedBy { it.name }
            ?: return 0

        var exported = 0
        for (file in files) {
            if (isAlreadyExported(context, file.name)) continue
            val ts = file.name
                .removePrefix("clip-")
                .removeSuffix(".m4a")
                .toLongOrNull()
                ?: file.lastModified()
            runCatching {
                if (exportClip(context, file, ts) != null) exported++
            }
        }
        return exported
    }

    fun exportHourBlock(
        context: Context,
        hourKey: String,
        sourceFile: File
    ): ExportedAudioResult? {
        if (!sourceFile.exists() || sourceFile.length() <= 1_000L) return null
        if (!hasWritePermission(context)) return null
        val ms = LocalArchive.parseLegacyLocalIsoMsOrZero("${hourKey}:00:00.000")
            .takeIf { it > 0L } ?: System.currentTimeMillis()
        val baseInfo = buildPathInfo(ms)
        val hourFileName = "${baseInfo.hourPrefix}_volledig.m4a"
        val info = baseInfo.copy(fileName = hourFileName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportViaMediaStore(context.contentResolver, sourceFile, ms, info)
        } else {
            exportLegacy(context, sourceFile, info)
        }
    }

    private fun exportViaMediaStore(
        resolver: ContentResolver,
        sourceFile: File,
        startTimeMs: Long,
        info: ArchivePathInfo
    ): ExportedAudioResult? {
        val relPathWithSlash = "${info.relativeDir}/"
        val targetName = uniqueMediaStoreName(resolver, relPathWithSlash, info.fileName)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, targetName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, relPathWithSlash)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
            put(MediaStore.Audio.Media.DATE_TAKEN, startTimeMs)
        }

        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val out = resolver.openOutputStream(uri)
            if (out == null) {
                resolver.delete(uri, null, null)
                return null
            }
            out.use { stream ->
                sourceFile.inputStream().use { input -> input.copyTo(stream) }
            }
            val doneValues = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
            ExportedAudioResult(
                displayPath = "Muziek/Daglog/${info.monthFolder}/${info.dayFolder}/$targetName",
                fileName = targetName
            )
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun uniqueMediaStoreName(
        resolver: ContentResolver,
        relPathWithSlash: String,
        desiredName: String
    ): String {
        fun exists(name: String): Boolean {
            return resolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.DISPLAY_NAME} = ?",
                arrayOf(relPathWithSlash, name),
                null
            )?.use { it.moveToFirst() } == true
        }

        if (!exists(desiredName)) return desiredName
        val base = desiredName.removeSuffix(".m4a")
        for (n in 2..99) {
            val candidate = "${base}_$n.m4a"
            if (!exists(candidate)) return candidate
        }
        return "${base}_${System.currentTimeMillis()}.m4a"
    }

    @Suppress("DEPRECATION")
    private fun exportLegacy(
        context: Context,
        sourceFile: File,
        info: ArchivePathInfo
    ): ExportedAudioResult? {
        val musicRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val targetDir = File(musicRoot, "Daglog/${info.monthFolder}/${info.dayFolder}").apply {
            if (!exists()) mkdirs()
        }
        var outFile = File(targetDir, info.fileName)
        if (outFile.exists()) {
            val base = info.fileName.removeSuffix(".m4a")
            var idx = 2
            while (outFile.exists() && idx <= 99) {
                outFile = File(targetDir, "${base}_$idx.m4a")
                idx++
            }
        }
        return runCatching {
            sourceFile.copyTo(outFile, overwrite = false)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf("audio/mp4"),
                null
            )
            ExportedAudioResult(
                displayPath = "Muziek/Daglog/${info.monthFolder}/${info.dayFolder}/${outFile.name}",
                fileName = outFile.name
            )
        }.getOrNull()
    }

    /**
     * Attempts to open the Daglog folder directly in Android's Files app.
     * Returns null on success or a Dutch status message if no direct folder handler is available.
     */
    fun openArchiveFolder(context: Context): String? {
        val today = buildPathInfo(System.currentTimeMillis())
        val candidates = listOf(
            today.relativeDir,
            "${Environment.DIRECTORY_MUSIC}/Daglog",
            Environment.DIRECTORY_MUSIC
        )
        for (rel in candidates) {
            val docId = "primary:$rel"
            val docUri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                docId
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(docUri, "vnd.android.document/directory")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val started = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return null
        }

        val fallbackStarted = runCatching {
            val fallback = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    putExtra(
                        DocumentsContract.EXTRA_INITIAL_URI,
                        Uri.parse("content://com.android.externalstorage.documents/document/primary%3AMusic%2FDaglog")
                    )
                }
            }
            context.startActivity(fallback)
            true
        }.getOrDefault(false)

        return if (fallbackStarted) {
            "Kies de map Muziek/Daglog in de Bestanden-app."
        } else {
            "Open de Bestanden-app en ga naar Muziek/Daglog/${today.monthFolder}/${today.dayFolder}."
        }
    }
}
