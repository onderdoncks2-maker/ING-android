package nl.daglog.recorder

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

data class BackupRestoreSummary(
    val restoredSegments: Int,
    val restoredSpeakers: Int,
    val restoredScripts: Int,
    val backupFound: Boolean,
    val message: String
)

object SharedArchiveBackup {
    private const val PREFS_NAME = "daglog_prefs"
    private const val KEY_TREE_URI = "backup_tree_uri"
    private const val KEY_TREE_LABEL = "backup_tree_label"
    private const val KEY_LAST_SYNC_MS = "backup_last_sync_ms"
    private const val KEY_LAST_SYNC_MODE = "backup_last_sync_mode"

    private const val BACKUP_JSON_NAME = "daglog-backup.json"
    private const val DOCUMENTS_SUBDIR = "Daglog"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val syncLock = Any()

    @Volatile
    private var pendingSyncRunnable: Runnable? = null

    @Volatile
    private var lastSyncedTranscriptHashes = mutableMapOf<String, String>()

    fun getLinkedTreeUri(context: Context): Uri? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TREE_URI, null)?.takeIf { it.isNotBlank() } ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val stillPermitted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        return if (stillPermitted) uri else null
    }

    fun getLinkedFolderLabel(context: Context): String {
        val uri = getLinkedTreeUri(context) ?: return ""
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_TREE_LABEL, "")?.takeIf { it.isNotBlank() }
            ?: formatTreeUriLabel(uri)
    }

    fun getLastSyncTimeMs(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_LAST_SYNC_MS, 0L)
    }

    fun getLastSyncLabel(context: Context): String {
        val ms = getLastSyncTimeMs(context)
        if (ms <= 0L) return ""
        val fmt = SimpleDateFormat("dd-MM HH:mm", Locale("nl", "NL"))
        return fmt.format(Date(ms))
    }

    fun getLastSyncMode(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LAST_SYNC_MODE, "") ?: ""
    }

    fun buildInitialDocumentsHintUri(): Uri? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments%2FDaglog")
            } else null
        }.getOrNull()
    }

    fun persistLinkedTreeUri(context: Context, uri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
        val label = formatTreeUriLabel(uri)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TREE_URI, uri.toString())
            .putString(KEY_TREE_LABEL, label)
            .apply()
        lastSyncedTranscriptHashes.clear()
        return label
    }

    private fun formatTreeUriLabel(uri: Uri): String {
        val raw = runCatching {
            DocumentsContract.getTreeDocumentId(uri)
        }.getOrNull().orEmpty()
        return when {
            raw.startsWith("primary:") -> raw.removePrefix("primary:").replace("Documents/", "Documenten/")
            raw.contains(":") -> raw.substringAfter(":").replace("Documents/", "Documenten/")
            else -> "Gekoppelde map"
        }
    }

    /**
     * Debounced background sync triggered automatically whenever segments, speakers,
     * calls, or hourly .txt scripts are updated.
     */
    fun scheduleSync(context: Context, archive: LocalArchive) {
        val appCtx = context.applicationContext
        synchronized(syncLock) {
            pendingSyncRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
                ioExecutor.execute {
                    runCatching { syncAll(appCtx, archive, forceScripts = false) }
                }
            }
            pendingSyncRunnable = r
            mainHandler.postDelayed(r, 700L)
        }
    }

    /**
     * Immediately writes the full timeline/speakers backup JSON and hourly .txt scripts
     * to the linked persistent SAF folder (if set) AND mirrors to Documenten/Daglog.
     */
    fun syncAll(context: Context, archive: LocalArchive, forceScripts: Boolean = false): Boolean {
        val appCtx = context.applicationContext
        val backupJson = buildBackupJson(archive)
        val txtFiles = archive.transcriptsDir.listFiles { f ->
            f.isFile && f.name.endsWith(".txt", ignoreCase = true)
        }?.sortedBy { it.name } ?: emptyList()

        var wroteToSaf = false
        var wroteToDocuments = false

        val treeUri = getLinkedTreeUri(appCtx)
        if (treeUri != null) {
            wroteToSaf = syncToSafTree(appCtx, treeUri, backupJson, txtFiles, forceScripts)
        }

        // Always mirror to Documenten/Daglog too so scripts & JSON survive even without manual linking
        wroteToDocuments = syncToDocumentsFolder(appCtx, backupJson, txtFiles, forceScripts)

        if (wroteToSaf || wroteToDocuments) {
            val mode = when {
                wroteToSaf -> "saf"
                else -> "documents"
            }
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                .putString(KEY_LAST_SYNC_MODE, mode)
                .apply()
        }
        return wroteToSaf || wroteToDocuments
    }

    /**
     * Restores missing speakers, timeline entries (including calls & locations),
     * and hourly .txt scripts from the linked backup folder (or Documents/Daglog when readable).
     * Never deletes existing local data.
     */
    fun restoreIntoArchive(context: Context, archive: LocalArchive): BackupRestoreSummary {
        val appCtx = context.applicationContext
        var backupFound = false
        var jsonText: String? = null
        val externalScripts = mutableMapOf<String, String>()

        val treeUri = getLinkedTreeUri(appCtx)
        if (treeUri != null) {
            val safData = readFromSafTree(appCtx, treeUri)
            if (safData.jsonText != null) {
                jsonText = safData.jsonText
                backupFound = true
            }
            if (safData.scripts.isNotEmpty()) {
                externalScripts.putAll(safData.scripts)
                backupFound = true
            }
        }

        // Fallback: legacy Documents/Daglog (API 26-28 or readable MediaStore rows)
        if (jsonText == null || externalScripts.isEmpty()) {
            val docData = readFromDocumentsFolder(appCtx)
            if (jsonText == null && docData.jsonText != null) {
                jsonText = docData.jsonText
                backupFound = true
            }
            for ((name, content) in docData.scripts) {
                if (!externalScripts.containsKey(name)) {
                    externalScripts[name] = content
                    backupFound = true
                }
            }
        }

        if (!backupFound) {
            return BackupRestoreSummary(
                restoredSegments = 0,
                restoredSpeakers = 0,
                restoredScripts = 0,
                backupFound = false,
                message = "Geen eerdere back-up gevonden in deze map."
            )
        }

        var addedSpeakers = 0
        var addedSegments = 0
        var addedScripts = 0

        if (!jsonText.isNullOrBlank()) {
            runCatching {
                val root = JSONObject(jsonText)
                val backupSpeakersArr = root.optJSONArray("speakers")
                val backupSpeakers = parseSpeakers(backupSpeakersArr, archive)
                val backupSegments = parseSegments(root.optJSONArray("segments"))

                val localSpeakers = archive.loadSpeakers().toMutableList()
                val localSpeakerIds = localSpeakers.map { it.id }.toMutableSet()
                var speakersDirty = false
                for (sp in backupSpeakers) {
                    if (localSpeakerIds.add(sp.id)) {
                        localSpeakers.add(sp)
                        addedSpeakers++
                        speakersDirty = true
                    } else {
                        val idx = localSpeakers.indexOfFirst { it.id == sp.id }
                        if (idx >= 0) {
                            val cur = localSpeakers[idx]
                            val mergedAvatar = cur.avatarFileName.ifBlank { sp.avatarFileName }
                            val cCur = cur.infoCard
                            val cBak = sp.infoCard
                            val mergedChildren = (cCur.children + cBak.children)
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .distinctBy { it.lowercase(Locale.ROOT) }
                            val mergedHobbies = (cCur.hobbies + cBak.hobbies)
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .distinctBy { it.lowercase(Locale.ROOT) }
                            val mergedCard = SpeakerInfoCard(
                                partnerName = cCur.partnerName.ifBlank { cBak.partnerName },
                                children = mergedChildren,
                                address = cCur.address.ifBlank { cBak.address },
                                hobbies = mergedHobbies,
                                notes = cCur.notes.ifBlank { cBak.notes }
                            )
                            if (mergedAvatar != cur.avatarFileName || mergedCard != cur.infoCard) {
                                localSpeakers[idx] = cur.copy(
                                    avatarFileName = mergedAvatar,
                                    infoCard = mergedCard
                                )
                                speakersDirty = true
                            }
                        }
                    }
                }
                if (speakersDirty) {
                    archive.saveSpeakersWithoutBackup(localSpeakers)
                }

                val localSegments = archive.loadSegments().toMutableList()
                val localSegmentIds = localSegments.map { it.id }.toMutableSet()
                for (seg in backupSegments) {
                    if (localSegmentIds.add(seg.id)) {
                        localSegments.add(seg)
                        addedSegments++
                    }
                }
                if (addedSegments > 0) {
                    archive.saveSegmentsWithoutBackup(localSegments.sortedBy { it.startTimeIso })
                }
            }
        }

        for ((fileName, text) in externalScripts) {
            if (text.isBlank()) continue
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val target = File(archive.transcriptsDir, safeName)
            if (!target.exists() || text.toByteArray(Charsets.UTF_8).size > target.length()) {
                runCatching {
                    target.writeText(text)
                    addedScripts++
                }
            }
        }

        val summary = if (addedSegments > 0 || addedSpeakers > 0 || addedScripts > 0) {
            "Hersteld: $addedSegments fragmenten, $addedSpeakers sprekers en $addedScripts scripten."
        } else {
            "Alle gegevens uit de back-up staan al in de app."
        }
        return BackupRestoreSummary(
            restoredSegments = addedSegments,
            restoredSpeakers = addedSpeakers,
            restoredScripts = addedScripts,
            backupFound = true,
            message = summary
        )
    }

    private data class ReadResult(
        val jsonText: String?,
        val scripts: Map<String, String>
    )

    private fun buildBackupJson(archive: LocalArchive): String {
        val speakers = archive.loadSpeakers()
        val segments = archive.loadSegments()
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)

        val root = JSONObject().apply {
            put("version", 1)
            put("updatedAt", isoFmt.format(Date()))
            put("speakers", JSONArray().apply {
                for (s in speakers) {
                    put(
                        JSONObject().apply {
                            put("id", s.id)
                            put("name", s.name)
                            put("voiceProfile", s.voiceProfile)
                            put("colorHex", s.colorHex)
                            if (s.avatarFileName.isNotBlank()) {
                                put("avatarFileName", s.avatarFileName)
                                val avFile = archive.getAvatarFile(s.avatarFileName)
                                if (avFile != null && avFile.exists() && avFile.length() <= 512 * 1024L) {
                                    runCatching {
                                        val b64 = Base64.encodeToString(avFile.readBytes(), Base64.NO_WRAP)
                                        put("avatarBase64", b64)
                                    }
                                }
                            }
                            val c = s.infoCard
                            if (c.partnerName.isNotBlank() || c.children.isNotEmpty() || c.address.isNotBlank() || c.hobbies.isNotEmpty() || c.notes.isNotBlank()) {
                                put("infoCard", JSONObject().apply {
                                    if (c.partnerName.isNotBlank()) put("partnerName", c.partnerName)
                                    if (c.children.isNotEmpty()) put("children", JSONArray(c.children))
                                    if (c.address.isNotBlank()) put("address", c.address)
                                    if (c.hobbies.isNotEmpty()) put("hobbies", JSONArray(c.hobbies))
                                    if (c.notes.isNotBlank()) put("notes", c.notes)
                                })
                            }
                        }
                    )
                }
            })
            put("segments", JSONArray().apply {
                for (e in segments) {
                    put(
                        JSONObject().apply {
                            put("id", e.id)
                            put("dateKey", e.dateKey)
                            put("hourKey", e.hourKey)
                            put("clipFileName", e.clipFileName)
                            put("speakerId", e.speakerId)
                            put("startTimeIso", e.startTimeIso)
                            put("offsetStartSec", e.offsetStartSec)
                            put("offsetEndSec", e.offsetEndSec)
                            put("text", e.text)
                            put("topic", e.topic)
                            put("locationLabel", e.locationLabel)
                            if (e.latitude != null) put("latitude", e.latitude)
                            if (e.longitude != null) put("longitude", e.longitude)
                            if (e.entryType != "transcript") put("entryType", e.entryType)
                            if (e.callDirection.isNotBlank()) put("callDirection", e.callDirection)
                            if (e.phoneNumber.isNotBlank()) put("phoneNumber", e.phoneNumber)
                            if (e.endTimeIso.isNotBlank()) put("endTimeIso", e.endTimeIso)
                        }
                    )
                }
            })
        }
        return root.toString(2)
    }

    private fun parseSpeakers(arr: JSONArray?, archive: LocalArchive? = null): List<SpeakerInfo> {
        if (arr == null) return emptyList()
        val out = mutableListOf<SpeakerInfo>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            var avatarName = obj.optString("avatarFileName", "").let { File(it).name }
            val avatarB64 = obj.optString("avatarBase64", "")
            if (archive != null && avatarB64.isNotBlank()) {
                val safeTargetName = avatarName.ifBlank {
                    val safeId = id.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "speaker" }
                    "${safeId}_restored.jpg"
                }
                val targetFile = File(archive.avatarsDir, safeTargetName)
                if (!targetFile.exists()) {
                    runCatching {
                        val bytes = Base64.decode(avatarB64, Base64.DEFAULT)
                        if (bytes.isNotEmpty()) {
                            targetFile.writeBytes(bytes)
                            avatarName = safeTargetName
                        }
                    }
                } else {
                    avatarName = safeTargetName
                }
            }
            val cardObj = obj.optJSONObject("infoCard")
            val infoCard = if (cardObj != null) {
                val chArr = cardObj.optJSONArray("children") ?: JSONArray()
                val hbArr = cardObj.optJSONArray("hobbies") ?: JSONArray()
                SpeakerInfoCard(
                    partnerName = cardObj.optString("partnerName", ""),
                    children = (0 until chArr.length()).mapNotNull { c ->
                        chArr.optString(c, "").trim().ifEmpty { null }
                    },
                    address = cardObj.optString("address", ""),
                    hobbies = (0 until hbArr.length()).mapNotNull { h ->
                        hbArr.optString(h, "").trim().ifEmpty { null }
                    },
                    notes = cardObj.optString("notes", "")
                )
            } else {
                SpeakerInfoCard()
            }
            out.add(
                SpeakerInfo(
                    id = id,
                    name = obj.optString("name", id),
                    voiceProfile = obj.optString("voiceProfile", ""),
                    colorHex = obj.optLong("colorHex", 0xFF0A84FF),
                    avatarFileName = avatarName,
                    infoCard = infoCard
                )
            )
        }
        return out
    }

    private fun parseSegments(arr: JSONArray?): List<TranscriptEntry> {
        if (arr == null) return emptyList()
        val out = mutableListOf<TranscriptEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            out.add(
                TranscriptEntry(
                    id = id,
                    dateKey = obj.optString("dateKey", ""),
                    hourKey = obj.optString("hourKey", ""),
                    clipFileName = obj.optString("clipFileName", ""),
                    speakerId = obj.optString("speakerId", "speaker-1"),
                    startTimeIso = obj.optString("startTimeIso", ""),
                    offsetStartSec = obj.optDouble("offsetStartSec", 0.0),
                    offsetEndSec = obj.optDouble("offsetEndSec", 0.0),
                    text = obj.optString("text", ""),
                    topic = obj.optString("topic", ""),
                    locationLabel = obj.optString("locationLabel", ""),
                    latitude = if (obj.has("latitude") && !obj.isNull("latitude")) obj.optDouble("latitude") else null,
                    longitude = if (obj.has("longitude") && !obj.isNull("longitude")) obj.optDouble("longitude") else null,
                    entryType = obj.optString("entryType", "transcript"),
                    callDirection = obj.optString("callDirection", ""),
                    phoneNumber = obj.optString("phoneNumber", ""),
                    endTimeIso = obj.optString("endTimeIso", "")
                )
            )
        }
        return out
    }

    private fun listSafChildren(context: Context, treeUri: Uri): Map<String, Uri> {
        val result = mutableMapOf<String, Uri>()
        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return result
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (idIdx < 0 || nameIdx < 0) continue
                    val docId = cursor.getString(idIdx) ?: continue
                    val name = cursor.getString(nameIdx) ?: continue
                    result[name] = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                }
            }
        }
        return result
    }

    private fun writeSafTextFile(
        context: Context,
        treeUri: Uri,
        existingChildren: MutableMap<String, Uri>,
        displayName: String,
        mimeType: String,
        content: String
    ): Boolean {
        val resolver = context.contentResolver
        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return false
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

        var targetUri = existingChildren[displayName]
        if (targetUri == null) {
            targetUri = runCatching {
                DocumentsContract.createDocument(resolver, parentDocUri, mimeType, displayName)
            }.getOrNull() ?: return false
            existingChildren[displayName] = targetUri
        }

        val written = runCatching {
            resolver.openOutputStream(targetUri, "rwt")?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } != null
        }.getOrDefault(false)

        if (written) return true

        // Retry with "w" if provider rejects "rwt"
        return runCatching {
            resolver.openOutputStream(targetUri, "w")?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } != null
        }.getOrDefault(false)
    }

    private fun syncToSafTree(
        context: Context,
        treeUri: Uri,
        backupJson: String,
        txtFiles: List<File>,
        forceScripts: Boolean
    ): Boolean {
        val children = listSafChildren(context, treeUri).toMutableMap()
        var ok = writeSafTextFile(
            context = context,
            treeUri = treeUri,
            existingChildren = children,
            displayName = BACKUP_JSON_NAME,
            mimeType = "application/json",
            content = backupJson
        )
        for (file in txtFiles) {
            val stamp = "saf:${file.length()}:${file.lastModified()}"
            if (!forceScripts && lastSyncedTranscriptHashes[file.name] == stamp && children.containsKey(file.name)) {
                continue
            }
            val text = runCatching { file.readText() }.getOrNull() ?: continue
            val wrote = writeSafTextFile(
                context = context,
                treeUri = treeUri,
                existingChildren = children,
                displayName = file.name,
                mimeType = "text/plain",
                content = text
            )
            if (wrote) {
                lastSyncedTranscriptHashes[file.name] = stamp
                ok = true
            }
        }
        return ok
    }

    private fun readFromSafTree(context: Context, treeUri: Uri): ReadResult {
        val children = listSafChildren(context, treeUri)
        val resolver = context.contentResolver
        var jsonText: String? = null
        val scripts = mutableMapOf<String, String>()

        val jsonUri = children[BACKUP_JSON_NAME]
        if (jsonUri != null) {
            jsonText = runCatching {
                resolver.openInputStream(jsonUri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
        }

        for ((name, uri) in children) {
            if (name.startsWith("daglog-") && name.endsWith(".txt", ignoreCase = true)) {
                val txt = runCatching {
                    resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
                if (!txt.isNullOrBlank()) {
                    scripts[name] = txt
                }
            }
        }
        return ReadResult(jsonText, scripts)
    }

    private fun syncToDocumentsFolder(
        context: Context,
        backupJson: String,
        txtFiles: List<File>,
        forceScripts: Boolean
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var ok = writeMediaStoreDocument(context, BACKUP_JSON_NAME, "application/json", backupJson)
            for (file in txtFiles) {
                val stamp = "doc:${file.length()}:${file.lastModified()}"
                if (!forceScripts && lastSyncedTranscriptHashes["doc_${file.name}"] == stamp) continue
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                if (writeMediaStoreDocument(context, file.name, "text/plain", text)) {
                    lastSyncedTranscriptHashes["doc_${file.name}"] = stamp
                    ok = true
                }
            }
            ok
        } else {
            runCatching {
                val docsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val targetDir = File(docsRoot, DOCUMENTS_SUBDIR).apply { mkdirs() }
                File(targetDir, BACKUP_JSON_NAME).writeText(backupJson)
                for (file in txtFiles) {
                    val out = File(targetDir, file.name)
                    if (forceScripts || !out.exists() || out.length() != file.length()) {
                        file.copyTo(out, overwrite = true)
                    }
                }
                true
            }.getOrDefault(false)
        }
    }

    private fun writeMediaStoreDocument(
        context: Context,
        displayName: String,
        mimeType: String,
        content: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val resolver = context.contentResolver
        val relPath = "${Environment.DIRECTORY_DOCUMENTS}/$DOCUMENTS_SUBDIR/"
        val collection = MediaStore.Files.getContentUri("external")

        // Try updating an existing row owned by this app UID first
        val existingUri = runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(relPath, displayName),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    Uri.withAppendedPath(collection, id.toString())
                } else null
            }
        }.getOrNull()

        if (existingUri != null) {
            val updated = runCatching {
                resolver.openOutputStream(existingUri, "rwt")?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                    out.flush()
                } != null
            }.getOrDefault(false)
            if (updated) return true
            // Existing row belongs to a previous install UID; do not crash
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val newUri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return false
        val ok = runCatching {
            resolver.openOutputStream(newUri, "w")?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } != null
        }.getOrDefault(false)
        if (!ok) {
            runCatching { resolver.delete(newUri, null, null) }
            return false
        }
        val publish = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        runCatching { resolver.update(newUri, publish, null, null) }
        return true
    }

    private fun readFromDocumentsFolder(context: Context): ReadResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return runCatching {
                val docsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val targetDir = File(docsRoot, DOCUMENTS_SUBDIR)
                if (!targetDir.exists()) return ReadResult(null, emptyMap())
                val jsonFile = File(targetDir, BACKUP_JSON_NAME)
                val jsonText = if (jsonFile.exists()) jsonFile.readText() else null
                val scripts = mutableMapOf<String, String>()
                targetDir.listFiles { f ->
                    f.isFile && f.name.startsWith("daglog-") && f.name.endsWith(".txt", ignoreCase = true)
                }?.forEach { f ->
                    runCatching { scripts[f.name] = f.readText() }
                }
                ReadResult(jsonText, scripts)
            }.getOrDefault(ReadResult(null, emptyMap()))
        }

        // On Android 10+, only rows owned by this UID are readable without SAF
        val resolver = context.contentResolver
        val relPath = "${Environment.DIRECTORY_DOCUMENTS}/$DOCUMENTS_SUBDIR/"
        val collection = MediaStore.Files.getContentUri("external")
        var jsonText: String? = null
        val scripts = mutableMapOf<String, String>()

        runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(relPath),
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (idIdx < 0 || nameIdx < 0) continue
                    val id = cursor.getLong(idIdx)
                    val name = cursor.getString(nameIdx) ?: continue
                    val uri = Uri.withAppendedPath(collection, id.toString())
                    if (name == BACKUP_JSON_NAME) {
                        jsonText = runCatching {
                            resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        }.getOrNull()
                    } else if (name.startsWith("daglog-") && name.endsWith(".txt", ignoreCase = true)) {
                        val txt = runCatching {
                            resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        }.getOrNull()
                        if (!txt.isNullOrBlank()) scripts[name] = txt
                    }
                }
            }
        }
        return ReadResult(jsonText, scripts)
    }
}
