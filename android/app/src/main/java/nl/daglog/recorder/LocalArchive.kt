package nl.daglog.recorder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class RawAudioHourGroup(
    val hourKey: String,
    val dateKey: String,
    val files: List<File>,
    val totalDurationSec: Double,
    val totalBytes: Long
)

class LocalArchive(context: Context) {
    private val appContext: Context = context.applicationContext
    private val rootDir = File(context.filesDir, "daglog").apply { mkdirs() }
    val audioDir = File(rootDir, "audio").apply { mkdirs() }
    val transcriptsDir = File(rootDir, "transcripts").apply { mkdirs() }
    val avatarsDir = File(rootDir, "avatars").apply { mkdirs() }

    private val segmentsFile = File(rootDir, "segments.json")
    private val speakersFile = File(rootDir, "speakers.json")
    private val queueFile = File(rootDir, "queue.json")
    private val prefs = context.getSharedPreferences("daglog_prefs", Context.MODE_PRIVATE)

    private val speakerPalette = listOf(
        0xFF0A84FF,
        0xFF30D158,
        0xFF5E5CE6,
        0xFFBF5AF2,
        0xFFFF9F0A,
        0xFFFF375F
    )

    var serverUrl: String
        get() = prefs.getString("server_url", BuildConfig.DEFAULT_SERVER_URL)
            ?.trim()?.trimEnd('/')?.takeUnless { it.isEmpty() } ?: BuildConfig.DEFAULT_SERVER_URL
        set(value) {
            prefs.edit().putString("server_url", value.trim().trimEnd('/')).apply()
        }

    var chunkSeconds: Int
        get() = 900
        set(_) {
            prefs.edit().putInt("chunk_seconds_v2", 900).apply()
        }

    var languageHint: String
        get() = prefs.getString("language_hint", "nl") ?: "nl"
        set(value) {
            prefs.edit().putString("language_hint", value).apply()
        }

    var liveSpeakerMode: Boolean
        get() = false
        set(_) {
            prefs.edit().putBoolean("live_speaker_mode", false).apply()
        }

    var micMode: String
        get() = prefs.getString("mic_mode", "auto") ?: "auto"
        set(value) {
            prefs.edit().putString("mic_mode", value).apply()
        }

    var updateFeedUrl: String
        get() = prefs.getString("update_feed_url", "")?.trim() ?: ""
        set(value) {
            prefs.edit().putString("update_feed_url", value.trim()).apply()
        }

    var askedLocationOnce: Boolean
        get() = prefs.getBoolean("asked_location_once", false)
        set(value) {
            prefs.edit().putBoolean("asked_location_once", value).apply()
        }

    var askedPhoneOnce: Boolean
        get() = prefs.getBoolean("asked_phone_once", false)
        set(value) {
            prefs.edit().putBoolean("asked_phone_once", value).apply()
        }

    fun getAudioFile(fileName: String): File {
        val safeName = File(fileName).name.trim()
        if (safeName.isEmpty()) return File(audioDir, "__missing_audio__")
        return File(audioDir, safeName)
    }

    fun hasPlayableAudio(fileName: String): Boolean {
        val safeName = File(fileName).name.trim()
        if (safeName.isEmpty()) return false
        val file = File(audioDir, safeName)
        return file.exists() && file.isFile && file.length() > 256L
    }

    fun getAvatarFile(fileName: String): File? {
        if (fileName.isBlank()) return null
        val safeName = File(fileName).name
        if (safeName.isBlank()) return null
        return File(avatarsDir, safeName)
    }

    fun getHourlyTranscriptFile(hourKey: String): File {
        val safe = hourKey.replace("T", "-") + "u"
        return File(transcriptsDir, "daglog-$safe.txt")
    }

    @Synchronized
    fun loadSpeakers(): List<SpeakerInfo> {
        if (!speakersFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(speakersFile.readText())
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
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
                SpeakerInfo(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    voiceProfile = obj.optString("voiceProfile", ""),
                    colorHex = obj.optLong("colorHex", speakerPalette[i % speakerPalette.size]),
                    avatarFileName = obj.optString("avatarFileName", ""),
                    infoCard = infoCard
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveSpeakers(list: List<SpeakerInfo>) {
        saveSpeakersWithoutBackup(list)
        SharedArchiveBackup.scheduleSync(appContext, this)
    }

    @Synchronized
    fun saveSpeakersWithoutBackup(list: List<SpeakerInfo>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("voiceProfile", s.voiceProfile)
                    put("colorHex", s.colorHex)
                    if (s.avatarFileName.isNotBlank()) put("avatarFileName", s.avatarFileName)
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
        writeFileAtomic(speakersFile, arr.toString(2))
    }

    private fun writeFileAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            runCatching { tmp.delete() }
        }
    }

    @Synchronized
    fun renameSpeaker(speakerId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val speakers = loadSpeakers()
        val updated = speakers.map {
            if (it.id == speakerId) it.copy(name = clean) else it
        }
        saveSpeakersWithoutBackup(updated)
        val affectedHours = loadSegments()
            .filter { it.speakerId == speakerId }
            .map { canonicalHourKey(it) }
            .toSet()
        rebuildHourlyTranscripts(affectedHours, loadSegments(), updated)
        SharedArchiveBackup.scheduleSync(appContext, this)
    }

    /**
     * Wijzigt de naam van een spreker overal (tijdlijn, sprekersprofiel, toekomstige herkenning en .txt-scripten).
     * Als er al een andere spreker met exact dezelfde naam bestaat, worden beide profielen automatisch samengevoegd.
     */
    @Synchronized
    fun renameOrMergeSpeaker(speakerId: String, newName: String): String {
        val clean = newName.trim()
        if (clean.isEmpty()) return "Vul een geldige naam in."
        val speakers = loadSpeakers()
        val current = speakers.find { it.id == speakerId }
            ?: return "Spreker niet gevonden."
        val duplicateTarget = speakers.find {
            it.id != speakerId && it.name.equals(clean, ignoreCase = true)
        }
        return if (duplicateTarget != null) {
            mergeSpeakers(sourceId = speakerId, targetId = duplicateTarget.id)
            "Alle fragmenten van '${current.name}' samengevoegd met '${duplicateTarget.name}'."
        } else {
            renameSpeaker(speakerId, clean)
            "Spreker overal aangepast naar '$clean'."
        }
    }

    /**
     * Wijzigt de spreker van één specifiek tijdlijnfragment.
     * Koppelt aan een bestaande spreker (op ID of naam) of maakt een nieuw sprekersprofiel aan.
     */
    @Synchronized
    fun reassignSegmentSpeaker(
        segmentId: String,
        targetName: String,
        explicitTargetId: String? = null
    ): String {
        val cleanName = targetName.trim()
        val segments = loadSegments()
        val entry = segments.find { it.id == segmentId } ?: return "Fragment niet gevonden."
        val speakers = loadSpeakers().toMutableList()

        val targetSpeaker = explicitTargetId?.let { id -> speakers.find { it.id == id } }
            ?: speakers.find { it.name.equals(cleanName, ignoreCase = true) }
            ?: run {
                if (cleanName.isEmpty()) return "Vul een geldige naam in."
                val slug = cleanName.lowercase(Locale.ROOT)
                    .replace(Regex("[^a-z0-9]+"), "-")
                    .trim('-')
                    .ifEmpty { "speaker-${speakers.size + 1}" }
                val uniqueId = if (speakers.any { it.id == slug }) "$slug-${System.currentTimeMillis() % 10000}" else slug
                val created = SpeakerInfo(
                    id = uniqueId,
                    name = cleanName,
                    voiceProfile = "",
                    colorHex = speakerPalette[speakers.size % speakerPalette.size]
                )
                speakers.add(created)
                created
            }

        if (entry.speakerId == targetSpeaker.id) {
            return "Dit fragment staat al op '${targetSpeaker.name}'."
        }

        val updatedSegments = segments.map {
            if (it.id == segmentId) it.copy(speakerId = targetSpeaker.id) else it
        }
        saveSpeakersWithoutBackup(speakers)
        saveSegmentsWithoutBackup(updatedSegments)
        rebuildHourlyTranscripts(setOf(canonicalHourKey(entry)), updatedSegments, speakers)
        SharedArchiveBackup.scheduleSync(appContext, this)
        return "Fragment aangepast naar '${targetSpeaker.name}'."
    }

    @Synchronized
    fun applySpeakerAuditSuggestions(suggestions: List<SpeakerAuditSuggestion>): Int {
        if (suggestions.isEmpty()) return 0
        val speakers = loadSpeakers().toMutableList()
        val segments = loadSegments().toMutableList()
        val bySegId = suggestions.associateBy { it.segmentId }
        val affectedHours = mutableSetOf<String>()
        var changedCount = 0

        fun resolveOrCreateSpeaker(rawId: String, rawLabel: String): SpeakerInfo {
            val cleanId = rawId.trim()
            val cleanLabel = rawLabel.trim().ifEmpty { cleanId.ifEmpty { "Spreker ${speakers.size + 1}" } }
            val existing = speakers.find { it.name.equals(cleanLabel, ignoreCase = true) }
                ?: speakers.find { cleanId.isNotEmpty() && it.id.equals(cleanId, ignoreCase = true) }
            if (existing != null) return existing

            val baseId = if (cleanId.isNotEmpty()) {
                cleanId
            } else {
                cleanLabel.lowercase(Locale.ROOT)
                    .replace(Regex("[^a-z0-9]+"), "-")
                    .trim('-')
                    .ifEmpty { "speaker-${speakers.size + 1}" }
            }
            val uniqueId = if (speakers.any { it.id.equals(baseId, ignoreCase = true) }) {
                "$baseId-${speakers.size + 1}"
            } else {
                baseId
            }
            val created = SpeakerInfo(
                id = uniqueId,
                name = cleanLabel,
                voiceProfile = "",
                colorHex = speakerPalette[speakers.size % speakerPalette.size]
            )
            speakers.add(created)
            return created
        }

        for (i in segments.indices) {
            val seg = segments[i]
            val sug = bySegId[seg.id] ?: continue
            val target = resolveOrCreateSpeaker(sug.suggestedSpeakerId, sug.suggestedSpeakerLabel)
            if (seg.speakerId != target.id) {
                segments[i] = seg.copy(speakerId = target.id)
                affectedHours.add(canonicalHourKey(seg))
                changedCount++
            }
        }

        if (changedCount > 0) {
            saveSpeakersWithoutBackup(speakers)
            saveSegmentsWithoutBackup(segments.sortedWith(segmentChronologicalComparator))
            rebuildHourlyTranscripts(affectedHours, segments, speakers)
            SharedArchiveBackup.scheduleSync(appContext, this)
        }
        return changedCount
    }

    @Synchronized
    fun replaceClipTranscript(
        clipFileName: String,
        result: TranscribeResponseResult
    ): Int {
        if (clipFileName.isBlank() || !result.isSpeechDetected || result.segments.isEmpty()) return 0

        val speakers = loadSpeakers().toMutableList()
        val allSegments = loadSegments()
        val oldForClip = allSegments
            .filter { it.clipFileName == clipFileName && it.entryType != "call" }
            .sortedWith(segmentChronologicalComparator)
        if (oldForClip.isEmpty()) return 0

        val earliest = oldForClip.first()
        val clipTsFromName = Regex("""clip-(\d+)\.""").find(clipFileName)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val earliestMs = parseIsoMs(earliest.startTimeIso)
        val estimatedBaseMs = earliestMs - (earliest.offsetStartSec.coerceAtLeast(0.0) * 1000.0).toLong()
        val baseTimeMs = if (clipTsFromName != null && kotlin.math.abs(clipTsFromName - estimatedBaseMs) < 3_600_000L) {
            clipTsFromName
        } else {
            estimatedBaseMs
        }
        val locationLabel = oldForClip.firstOrNull { it.locationLabel.isNotBlank() }?.locationLabel.orEmpty()
        val latitude = oldForClip.firstOrNull { it.latitude != null }?.latitude
        val longitude = oldForClip.firstOrNull { it.longitude != null }?.longitude

        val batchPrefix = "recheck-${clipFileName.substringBeforeLast('.')}-${System.currentTimeMillis()}"

        fun isGenericSpeakerName(label: String, id: String): Boolean {
            val clean = label.trim()
            if (clean.isEmpty()) return true
            if (Regex("^(?:spreker|speaker|onbekende spreker)\\s*\\d*$", RegexOption.IGNORE_CASE).matches(clean)) {
                return true
            }
            return clean.equals(id.trim(), ignoreCase = true)
        }

        val affectedHours = oldForClip.map { canonicalHourKey(it) }.toMutableSet()
        val replacementEntries = mutableListOf<TranscriptEntry>()
        var prevStartOffset = 0.0

        result.segments.forEachIndexed { idx, seg ->
            val rawId = seg.speakerId.trim().ifEmpty { "speaker-1" }
            val rawLabel = seg.speakerLabel.trim().ifEmpty { rawId }
            var sp = speakers.find { it.id == rawId }
                ?: speakers.find { it.name.equals(rawLabel, ignoreCase = true) }

            if (sp == null) {
                sp = SpeakerInfo(
                    id = rawId,
                    name = rawLabel,
                    voiceProfile = seg.voiceProfile,
                    colorHex = speakerPalette[speakers.size % speakerPalette.size]
                )
                speakers.add(sp)
            } else {
                val shouldUpgradeName =
                    isGenericSpeakerName(sp.name, sp.id) && !isGenericSpeakerName(rawLabel, rawId)
                val shouldAddVoice = sp.voiceProfile.isBlank() && seg.voiceProfile.isNotBlank()
                if (shouldUpgradeName || shouldAddVoice) {
                    val updated = sp.copy(
                        name = if (shouldUpgradeName) rawLabel else sp.name,
                        voiceProfile = if (shouldAddVoice) seg.voiceProfile else sp.voiceProfile
                    )
                    val pos = speakers.indexOfFirst { it.id == sp!!.id }
                    if (pos >= 0) speakers[pos] = updated
                    sp = updated
                }
            }

            val rawStart = seg.startOffsetSec.coerceAtLeast(0.0)
            val startOffset = if (idx == 0) rawStart else rawStart.coerceAtLeast(prevStartOffset)
            prevStartOffset = startOffset
            val endOffset = seg.endOffsetSec.coerceAtLeast(startOffset + 1.0)
            val absStartMs = baseTimeMs + (startOffset * 1000.0).toLong()
            val entryDateKey = dateKeyFor(absStartMs)
            val entryHourKey = hourKeyFor(absStartMs)
            affectedHours.add(entryHourKey)

            replacementEntries.add(
                TranscriptEntry(
                    id = "$batchPrefix-seg-%04d".format(Locale.US, idx),
                    dateKey = entryDateKey,
                    hourKey = entryHourKey,
                    clipFileName = clipFileName,
                    speakerId = sp.id,
                    startTimeIso = formatUtcIso(absStartMs),
                    offsetStartSec = startOffset,
                    offsetEndSec = endOffset,
                    text = seg.text.trim(),
                    topic = if (idx == 0) result.topic else "",
                    locationLabel = locationLabel,
                    latitude = latitude,
                    longitude = longitude
                )
            )
        }

        for (upd in result.speakerUpdates) {
            val idx = speakers.indexOfFirst {
                it.id == upd.speakerId || (upd.speakerLabel.isNotBlank() && it.name.equals(upd.speakerLabel, ignoreCase = true))
            }
            if (idx >= 0) {
                val cur = speakers[idx]
                val incCard = SpeakerInfoCard(
                    partnerName = upd.partnerName,
                    children = upd.children,
                    address = upd.address,
                    hobbies = upd.hobbies,
                    notes = upd.notes
                )
                speakers[idx] = cur.copy(infoCard = mergeInfoCards(cur.infoCard, incCard))
            }
        }

        val keptSegments = allSegments.filterNot { it.clipFileName == clipFileName && it.entryType != "call" }
        val finalSegments = (keptSegments + replacementEntries).sortedWith(segmentChronologicalComparator)
        saveSpeakersWithoutBackup(speakers)
        saveSegmentsWithoutBackup(finalSegments)
        rebuildHourlyTranscripts(affectedHours, finalSegments, speakers)
        SharedArchiveBackup.scheduleSync(appContext, this)
        return replacementEntries.size
    }

    private fun rebuildHourlyTranscripts(
        hourKeys: Set<String>,
        allSegments: List<TranscriptEntry>,
        allSpeakers: List<SpeakerInfo>
    ) {
        if (hourKeys.isEmpty()) return
        val spMap = allSpeakers.associateBy { it.id }
        val clockFullFmt = SimpleDateFormat("HH:mm:ss", Locale("nl", "NL"))
        val clockShortFmt = SimpleDateFormat("HH:mm", Locale("nl", "NL"))

        for (hourKey in hourKeys) {
            val hourEntries = allSegments
                .filter { canonicalHourKey(it) == hourKey }
                .sortedWith(segmentChronologicalComparator)
            if (hourEntries.isEmpty()) continue
            val dateKey = canonicalDateKey(hourEntries.first()).ifBlank { hourKey.substringBefore("T") }
            val sb = StringBuilder()
            sb.append("Daglog Transcript — ${formatHourRange(hourKey)} ($dateKey)\n\n")
            var lastLoc = ""
            for (e in hourEntries) {
                if (e.entryType == "call") {
                    val startClock = clockShortFmt.format(Date(parseIsoMs(e.startTimeIso)))
                    val endClock = if (e.endTimeIso.isNotBlank()) {
                        clockShortFmt.format(Date(parseIsoMs(e.endTimeIso)))
                    } else {
                        startClock
                    }
                    val locSuffix = if (e.locationLabel.isNotBlank()) " · Locatie: ${e.locationLabel}" else ""
                    sb.append("[$startClock–$endClock] ${e.text}$locSuffix\n")
                } else {
                    if (e.locationLabel.isNotBlank() && e.locationLabel != lastLoc) {
                        sb.append("Locatie: ${e.locationLabel}\n")
                        lastLoc = e.locationLabel
                    }
                    val spName = spMap[e.speakerId]?.name ?: e.speakerId
                    val clock = clockFullFmt.format(Date(parseIsoMs(e.startTimeIso)))
                    sb.append("[$clock] $spName: ${e.text}\n")
                }
            }
            writeFileAtomic(getHourlyTranscriptFile(hourKey), sb.toString())
        }
    }

    @Synchronized
    fun saveSpeakerAvatarFromUri(speakerId: String, uri: Uri): Boolean {
        val resolver = appContext.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: return false

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return false

        var sampleSize = 1
        while (srcW / sampleSize > 512 && srcH / sampleSize > 512) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return false

        val rotationDegrees = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        val oriented = if (rotationDegrees != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDegrees) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated != decoded) decoded.recycle()
            rotated
        } else {
            decoded
        }

        val side = minOf(oriented.width, oriented.height).coerceAtLeast(1)
        val x = (oriented.width - side) / 2
        val y = (oriented.height - side) / 2
        val squared = Bitmap.createBitmap(oriented, x, y, side, side)
        if (squared != oriented) oriented.recycle()

        val finalBmp = Bitmap.createScaledBitmap(squared, 256, 256, true)
        if (finalBmp != squared) squared.recycle()

        val safeId = speakerId.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "speaker" }
        val newFileName = "${safeId}_${System.currentTimeMillis()}.jpg"
        val outFile = File(avatarsDir, newFileName)
        FileOutputStream(outFile).use { fos ->
            finalBmp.compress(Bitmap.CompressFormat.JPEG, 86, fos)
        }
        finalBmp.recycle()

        val existingSpeakers = loadSpeakers()
        val oldFileName = existingSpeakers.find { it.id == speakerId }?.avatarFileName.orEmpty()
        if (oldFileName.isNotBlank() && oldFileName != newFileName) {
            runCatching { getAvatarFile(oldFileName)?.delete() }
        }
        val updated = existingSpeakers.map {
            if (it.id == speakerId) it.copy(avatarFileName = newFileName) else it
        }
        saveSpeakers(updated)
        return true
    }

    @Synchronized
    fun removeSpeakerAvatar(speakerId: String) {
        val existingSpeakers = loadSpeakers()
        val oldFileName = existingSpeakers.find { it.id == speakerId }?.avatarFileName.orEmpty()
        if (oldFileName.isNotBlank()) {
            runCatching { getAvatarFile(oldFileName)?.delete() }
        }
        val updated = existingSpeakers.map {
            if (it.id == speakerId) it.copy(avatarFileName = "") else it
        }
        saveSpeakers(updated)
    }

    private fun mergeInfoCards(base: SpeakerInfoCard, inc: SpeakerInfoCard): SpeakerInfoCard {
        fun unionList(a: List<String>, b: List<String>): List<String> {
            val seen = a.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toMutableSet()
            val out = a.toMutableList()
            for (item in b) {
                val clean = item.trim()
                if (clean.isNotEmpty() && seen.add(clean.lowercase(Locale.ROOT))) {
                    out.add(clean)
                }
            }
            return out
        }
        val mergedNotes = when {
            base.notes.isBlank() -> inc.notes.trim()
            inc.notes.isBlank() -> base.notes
            base.notes.contains(inc.notes.trim(), ignoreCase = true) -> base.notes
            else -> "${base.notes.trim()}\n${inc.notes.trim()}".take(600)
        }
        return SpeakerInfoCard(
            partnerName = base.partnerName.ifBlank { inc.partnerName.trim() },
            children = unionList(base.children, inc.children),
            address = base.address.ifBlank { inc.address.trim() },
            hobbies = unionList(base.hobbies, inc.hobbies),
            notes = mergedNotes
        )
    }

    @Synchronized
    fun updateSpeakerInfoCard(speakerId: String, card: SpeakerInfoCard) {
        val updated = loadSpeakers().map { sp ->
            if (sp.id == speakerId) sp.copy(infoCard = card) else sp
        }
        saveSpeakers(updated)
    }

    @Synchronized
    fun mergeSpeakers(sourceId: String, targetId: String) {
        if (sourceId == targetId) return
        val speakers = loadSpeakers()
        val source = speakers.find { it.id == sourceId } ?: return
        val target = speakers.find { it.id == targetId } ?: return

        val currentSegments = loadSegments()
        val affectedHours = currentSegments
            .filter { it.speakerId == sourceId }
            .map { canonicalHourKey(it) }
            .toSet()

        val updatedSegments = currentSegments.map { entry ->
            if (entry.speakerId == sourceId) entry.copy(speakerId = targetId) else entry
        }
        saveSegmentsWithoutBackup(updatedSegments)

        val updatedSpeakers = speakers
            .filterNot { it.id == sourceId }
            .map { sp ->
                if (sp.id == targetId) {
                    sp.copy(
                        avatarFileName = target.avatarFileName.ifBlank { source.avatarFileName },
                        voiceProfile = target.voiceProfile.ifBlank { source.voiceProfile },
                        infoCard = mergeInfoCards(target.infoCard, source.infoCard)
                    )
                } else {
                    sp
                }
            }
        saveSpeakersWithoutBackup(updatedSpeakers)
        rebuildHourlyTranscripts(affectedHours, updatedSegments, updatedSpeakers)
        SharedArchiveBackup.scheduleSync(appContext, this)
    }

    @Synchronized
    fun loadSegments(): List<TranscriptEntry> {
        if (!segmentsFile.exists()) return emptyList()
        val needsUtcMigration = !prefs.getBoolean("migrated_utc_timestamps_v1", false)
        return runCatching {
            val arr = JSONArray(segmentsFile.readText())
            var migratedAny = false
            val rawList = (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val rawId = obj.getString("id")
                val clipName = obj.getString("clipFileName")
                val defaultSource = if (rawId.startsWith("upload") || clipName.startsWith("upload")) "upload" else "mic"
                val rawEntry = TranscriptEntry(
                    id = rawId,
                    dateKey = obj.getString("dateKey"),
                    hourKey = obj.getString("hourKey"),
                    clipFileName = clipName,
                    speakerId = obj.getString("speakerId"),
                    startTimeIso = obj.getString("startTimeIso"),
                    offsetStartSec = obj.optDouble("offsetStartSec", 0.0),
                    offsetEndSec = obj.optDouble("offsetEndSec", 0.0),
                    text = obj.getString("text"),
                    topic = obj.optString("topic", ""),
                    locationLabel = obj.optString("locationLabel", ""),
                    latitude = if (obj.has("latitude") && !obj.isNull("latitude")) obj.optDouble("latitude") else null,
                    longitude = if (obj.has("longitude") && !obj.isNull("longitude")) obj.optDouble("longitude") else null,
                    entryType = obj.optString("entryType", "transcript"),
                    callDirection = obj.optString("callDirection", ""),
                    phoneNumber = obj.optString("phoneNumber", ""),
                    endTimeIso = obj.optString("endTimeIso", ""),
                    source = obj.optString("source", defaultSource),
                    notes = obj.optString("notes", ""),
                    isBlurred = obj.optBoolean("isBlurred", false)
                )

                val normalized = if (needsUtcMigration) {
                    val clipMs = Regex("""^clip-(\d+)\.""").find(rawEntry.clipFileName)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    val callMs = if (rawEntry.entryType == "call") {
                        Regex("""^call-(\d+)-""").find(rawEntry.id)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    } else null

                    val fixedStartMs = when {
                        clipMs != null && clipMs > 1_000_000_000_000L ->
                            clipMs + (rawEntry.offsetStartSec.coerceAtLeast(0.0) * 1000.0).toLong()
                        callMs != null && callMs > 1_000_000_000_000L -> callMs
                        else -> parseLegacyLocalIsoMsOrZero(rawEntry.startTimeIso)
                    }

                    if (fixedStartMs > 0L) {
                        val fixedIso = formatUtcIso(fixedStartMs)
                        val fixedEndIso = if (rawEntry.endTimeIso.isNotBlank()) {
                            val endMs = if (callMs != null && callMs > 1_000_000_000_000L) {
                                callMs + (rawEntry.offsetEndSec.coerceAtLeast(0.0) * 1000.0).toLong()
                            } else {
                                parseLegacyLocalIsoMsOrZero(rawEntry.endTimeIso)
                            }
                            if (endMs > 0L) formatUtcIso(endMs) else rawEntry.endTimeIso
                        } else {
                            ""
                        }
                        val fixedDate = dateKeyFor(fixedStartMs)
                        val fixedHour = hourKeyFor(fixedStartMs)
                        if (fixedIso != rawEntry.startTimeIso || fixedDate != rawEntry.dateKey || fixedHour != rawEntry.hourKey || fixedEndIso != rawEntry.endTimeIso) {
                            migratedAny = true
                        }
                        rawEntry.copy(
                            dateKey = fixedDate,
                            hourKey = fixedHour,
                            startTimeIso = fixedIso,
                            endTimeIso = fixedEndIso
                        )
                    } else {
                        rawEntry
                    }
                } else {
                    val fixedHour = canonicalHourKey(rawEntry)
                    val fixedDate = canonicalDateKey(rawEntry)
                    if (fixedHour != rawEntry.hourKey || fixedDate != rawEntry.dateKey) {
                        rawEntry.copy(dateKey = fixedDate, hourKey = fixedHour)
                    } else {
                        rawEntry
                    }
                }
                normalized
            }.sortedWith(segmentChronologicalComparator)

            // Deduplicate segments by ID or signature
            val seenIds = mutableSetOf<String>()
            val seenSignatures = mutableSetOf<String>()
            val deduped = mutableListOf<TranscriptEntry>()
            for (seg in rawList) {
                val chunkKey = seg.id.trim()
                val sig = "${seg.startTimeIso}|${seg.text.trim().lowercase()}"
                if (chunkKey.isNotEmpty() && seenIds.contains(chunkKey)) continue
                if (seenSignatures.contains(sig)) continue
                if (chunkKey.isNotEmpty()) seenIds.add(chunkKey)
                seenSignatures.add(sig)
                deduped.add(seg)
            }

            val list = deduped.sortedWith(segmentChronologicalComparator)
            val sizeChanged = list.size != rawList.size

            if (needsUtcMigration || sizeChanged) {
                if (needsUtcMigration) {
                    prefs.edit().putBoolean("migrated_utc_timestamps_v1", true).apply()
                }
                saveSegmentsWithoutBackup(list)
                rebuildHourlyTranscripts(
                    list.map { canonicalHourKey(it) }.toSet(),
                    list,
                    loadSpeakers()
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveSegments(list: List<TranscriptEntry>) {
        saveSegmentsWithoutBackup(list)
        SharedArchiveBackup.scheduleSync(appContext, this)
    }

    @Synchronized
    fun saveSegmentsWithoutBackup(list: List<TranscriptEntry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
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
                    if (e.source != "mic") put("source", e.source)
                    if (e.notes.isNotBlank()) put("notes", e.notes)
                    if (e.isBlurred) put("isBlurred", true)
                }
            )
        }
        writeFileAtomic(segmentsFile, arr.toString(2))
    }

    @Synchronized
    fun updateSegmentNotes(segmentId: String, notes: String) {
        val segments = loadSegments()
        val updated = segments.map {
            if (it.id == segmentId) it.copy(notes = notes.trim()) else it
        }
        saveSegments(updated)
    }

    @Synchronized
    fun updateSegmentBlur(segmentId: String, isBlurred: Boolean) {
        val segments = loadSegments()
        val updated = segments.map {
            if (it.id == segmentId) it.copy(isBlurred = isBlurred) else it
        }
        saveSegments(updated)
    }

    @Synchronized
    fun appendTranscribedResult(
        job: PendingAudioJob,
        result: TranscribeResponseResult
    ): List<TranscriptEntry> {
        if (!result.isSpeechDetected || result.segments.isEmpty()) return emptyList()

        val speakers = loadSpeakers().toMutableList()
        val existingSegments = loadSegments().toMutableList()
        val baseTimeMs = parseIsoMs(job.startTimeIso)
        val clockFmt = SimpleDateFormat("HH:mm:ss", Locale("nl", "NL"))

        val added = mutableListOf<TranscriptEntry>()
        val pendingTxtLines = mutableListOf<Triple<String, String, String>>() // hourKey, dateKey, line

        fun isGenericSpeakerName(label: String, id: String): Boolean {
            val clean = label.trim()
            if (clean.isEmpty()) return true
            if (Regex("^(?:spreker|speaker|onbekende spreker)\\s*\\d*$", RegexOption.IGNORE_CASE).matches(clean)) {
                return true
            }
            return clean.equals(id.trim(), ignoreCase = true)
        }

        var prevStartOffset = 0.0
        result.segments.forEachIndexed { idx, seg ->
            val rawId = seg.speakerId.trim().ifEmpty { "speaker-1" }
            val rawLabel = seg.speakerLabel.trim().ifEmpty { rawId }
            var sp = speakers.find { it.id == rawId }
                ?: speakers.find { it.name.equals(rawLabel, ignoreCase = true) }

            if (sp == null) {
                sp = SpeakerInfo(
                    id = rawId,
                    name = rawLabel,
                    voiceProfile = seg.voiceProfile,
                    colorHex = speakerPalette[speakers.size % speakerPalette.size]
                )
                speakers.add(sp)
            } else {
                val shouldUpgradeName =
                    isGenericSpeakerName(sp.name, sp.id) && !isGenericSpeakerName(rawLabel, rawId)
                val shouldAddVoice = sp.voiceProfile.isBlank() && seg.voiceProfile.isNotBlank()
                if (shouldUpgradeName || shouldAddVoice) {
                    val updated = sp.copy(
                        name = if (shouldUpgradeName) rawLabel else sp.name,
                        voiceProfile = if (shouldAddVoice) seg.voiceProfile else sp.voiceProfile
                    )
                    val pos = speakers.indexOfFirst { it.id == sp!!.id }
                    if (pos >= 0) speakers[pos] = updated
                    sp = updated
                }
            }

            val rawStart = seg.startOffsetSec.coerceAtLeast(0.0)
            val startOffset = if (idx == 0) rawStart else rawStart.coerceAtLeast(prevStartOffset)
            prevStartOffset = startOffset
            val endOffset = seg.endOffsetSec.coerceAtLeast(startOffset + 1.0)
            val absStartMs = baseTimeMs + (startOffset * 1000.0).toLong()
            val entryDateKey = dateKeyFor(absStartMs)
            val entryHourKey = hourKeyFor(absStartMs)
            val entry = TranscriptEntry(
                id = "${job.id}-seg-%04d".format(Locale.US, idx),
                dateKey = entryDateKey,
                hourKey = entryHourKey,
                clipFileName = job.clipFileName,
                speakerId = sp.id,
                startTimeIso = formatUtcIso(absStartMs),
                offsetStartSec = startOffset,
                offsetEndSec = endOffset,
                text = seg.text.trim(),
                topic = if (idx == 0) result.topic else "",
                locationLabel = job.locationLabel,
                latitude = job.latitude,
                longitude = job.longitude,
                source = if (job.id.startsWith("upload") || job.clipFileName.startsWith("upload")) "upload" else "mic"
            )
            added.add(entry)
            pendingTxtLines.add(
                Triple(entryHourKey, entryDateKey, "[${clockFmt.format(Date(absStartMs))}] ${sp.name}: ${entry.text}\n")
            )
        }

        for (upd in result.speakerUpdates) {
            val idx = speakers.indexOfFirst {
                it.id == upd.speakerId || (upd.speakerLabel.isNotBlank() && it.name.equals(upd.speakerLabel, ignoreCase = true))
            }
            if (idx >= 0) {
                val cur = speakers[idx]
                val incCard = SpeakerInfoCard(
                    partnerName = upd.partnerName,
                    children = upd.children,
                    address = upd.address,
                    hobbies = upd.hobbies,
                    notes = upd.notes
                )
                speakers[idx] = cur.copy(infoCard = mergeInfoCards(cur.infoCard, incCard))
            }
        }

        // Sla eerst speakers.json en segments.json atomisch op zodat .txt nooit vooruit kan lopen op de tijdlijn
        saveSpeakers(speakers)
        existingSegments.removeAll { it.clipFileName == job.clipFileName && it.entryType != "call" }
        existingSegments.addAll(added)
        saveSegments(existingSegments.sortedWith(segmentChronologicalComparator))

        // Schrijf daarna elke regel naar het bijhorende echte uurbestand
        val initializedHours = mutableSetOf<String>()
        for ((hourKey, dateKey, line) in pendingTxtLines) {
            val txtFile = getHourlyTranscriptFile(hourKey)
            val fileIsNew = !txtFile.exists()
            if (fileIsNew) {
                txtFile.appendText("Daglog Transcript — ${formatHourRange(hourKey)} ($dateKey)\n\n")
            }
            if (initializedHours.add(hourKey) && job.locationLabel.isNotBlank()) {
                val lastLocInHour = existingSegments
                    .filter { it.hourKey == hourKey && it.locationLabel.isNotBlank() && it.id !in added.map { a -> a.id }.toSet() }
                    .maxByOrNull { it.startTimeIso }
                    ?.locationLabel ?: ""
                if (fileIsNew || job.locationLabel != lastLocInHour) {
                    txtFile.appendText("Locatie: ${job.locationLabel}\n")
                }
            }
            txtFile.appendText(line)
        }

        SharedArchiveBackup.scheduleSync(appContext, this)
        return added
    }

    /**
     * Herstelt eventuele ontbrekende regels uit de uurlijkse .txt-scripten terug in segments.json
     * (bijv. wanneer een eerdere versie wel naar .txt schreef maar niet op tijd naar segments.json).
     */
    @Synchronized
    fun repairSegmentsFromTranscripts(): Int {
        val txtFiles = transcriptsDir.listFiles { f ->
            f.isFile && f.name.startsWith("daglog-") && f.name.endsWith(".txt", ignoreCase = true)
        }?.sortedBy { it.name } ?: return 0
        if (txtFiles.isEmpty()) return 0

        val existingSegments = loadSegments().toMutableList()
        val speakers = loadSpeakers().toMutableList()
        val existingKeys = existingSegments.map { seg ->
            val hhmm = seg.startTimeIso.substringAfter("T", "").take(5)
            "${seg.hourKey}|$hhmm|${seg.text.trim().lowercase(Locale.ROOT)}"
        }.toMutableSet()

        val nameRegex = Regex("""^daglog-(\d{4}-\d{2}-\d{2})-(\d{2})u\.txt$""", RegexOption.IGNORE_CASE)
        val lineRegex = Regex("""^\[(\d{2}):(\d{2}):(\d{2})]\s+([^:]+):\s+(.+)$""")
        val locRegex = Regex("""^Locatie:\s*(.+)$""")

        var addedCount = 0
        var speakersChanged = false

        for (file in txtFiles) {
            val nm = nameRegex.matchEntire(file.name) ?: continue
            val dateKey = nm.groupValues[1]
            val hourStr = nm.groupValues[2]
            val hourKey = "${dateKey}T$hourStr"
            var activeLocation = ""
            val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())

            lines.forEachIndexed { lineIdx, rawLine ->
                val line = rawLine.trim()
                val locMatch = locRegex.matchEntire(line)
                if (locMatch != null) {
                    activeLocation = locMatch.groupValues[1].trim()
                    return@forEachIndexed
                }
                val lm = lineRegex.matchEntire(line) ?: return@forEachIndexed
                val hh = lm.groupValues[1]
                val mm = lm.groupValues[2]
                val ss = lm.groupValues[3]
                val spName = lm.groupValues[4].trim()
                val text = lm.groupValues[5].trim()
                if (text.isEmpty()) return@forEachIndexed

                val dedupeKey = "$hourKey|$hh:$mm|${text.lowercase(Locale.ROOT)}"
                if (!existingKeys.add(dedupeKey)) return@forEachIndexed

                var sp = speakers.find { it.name.equals(spName, ignoreCase = true) }
                if (sp == null) {
                    val slug = spName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "speaker-${speakers.size + 1}" }
                    sp = SpeakerInfo(
                        id = if (speakers.any { it.id == slug }) "$slug-${speakers.size + 1}" else slug,
                        name = spName,
                        voiceProfile = "",
                        colorHex = speakerPalette[speakers.size % speakerPalette.size]
                    )
                    speakers.add(sp)
                    speakersChanged = true
                }

                val localStartMs = parseLegacyLocalIsoMsOrZero("${dateKey}T$hh:$mm:$ss.000")
                val utcStartIso = if (localStartMs > 0L) formatUtcIso(localStartMs) else "${dateKey}T$hh:$mm:$ss.000Z"

                existingSegments.add(
                    TranscriptEntry(
                        id = "recovered-$hourKey-$hh$mm$ss-%04d".format(Locale.US, lineIdx),
                        dateKey = dateKey,
                        hourKey = hourKey,
                        clipFileName = "",
                        speakerId = sp.id,
                        startTimeIso = utcStartIso,
                        offsetStartSec = 0.0,
                        offsetEndSec = 5.0,
                        text = text,
                        topic = "",
                        locationLabel = activeLocation
                    )
                )
                addedCount++
            }
        }

        if (speakersChanged) {
            saveSpeakersWithoutBackup(speakers)
        }
        if (addedCount > 0) {
            saveSegmentsWithoutBackup(existingSegments.sortedWith(segmentChronologicalComparator))
            SharedArchiveBackup.scheduleSync(appContext, this)
        }
        return addedCount
    }

    @Synchronized
    fun appendPhoneCallEntry(
        direction: String,
        phoneNumber: String,
        startMs: Long,
        endMs: Long,
        location: CapturedLocation
    ): TranscriptEntry {
        val safeStartMs = startMs.coerceAtMost(endMs)
        val safeEndMs = endMs.coerceAtLeast(safeStartMs)
        val dateKey = dateKeyFor(safeStartMs)
        val hourKey = hourKeyFor(safeStartMs)
        val clockFmt = SimpleDateFormat("HH:mm", Locale("nl", "NL"))
        val startClock = clockFmt.format(Date(safeStartMs))
        val endClock = clockFmt.format(Date(safeEndMs))
        val numberDisplay = phoneNumber.trim().ifBlank { "onbekend nummer" }
        val durationSec = ((safeEndMs - safeStartMs) / 1000.0).coerceAtLeast(0.0)

        val summaryText = when (direction) {
            "incoming" -> "Inkomend telefoongesprek van $numberDisplay (start $startClock · stop $endClock)"
            "outgoing" -> "Uitgaand telefoongesprek naar $numberDisplay (start $startClock · stop $endClock)"
            "missed" -> "Gemist inkomend telefoongesprek van $numberDisplay ($startClock)"
            else -> "Telefoongesprek ($numberDisplay · start $startClock · stop $endClock)"
        }

        val entry = TranscriptEntry(
            id = "call-$safeStartMs-${System.nanoTime()}",
            dateKey = dateKey,
            hourKey = hourKey,
            clipFileName = "",
            speakerId = "system-call",
            startTimeIso = formatUtcIso(safeStartMs),
            endTimeIso = formatUtcIso(safeEndMs),
            offsetStartSec = 0.0,
            offsetEndSec = durationSec,
            text = summaryText,
            topic = "Telefoongesprek",
            locationLabel = location.label,
            latitude = location.latitude,
            longitude = location.longitude,
            entryType = "call",
            callDirection = direction,
            phoneNumber = numberDisplay
        )

        val existing = loadSegments().toMutableList()
        existing.add(entry)
        saveSegments(existing.sortedWith(segmentChronologicalComparator))

        val txtFile = getHourlyTranscriptFile(hourKey)
        if (!txtFile.exists()) {
            txtFile.appendText("Daglog Transcript — ${formatHourRange(hourKey)} ($dateKey)\n\n")
        }
        val locSuffix = if (location.label.isNotBlank()) " · Locatie: ${location.label}" else ""
        txtFile.appendText("[$startClock–$endClock] $summaryText$locSuffix\n")
        SharedArchiveBackup.scheduleSync(appContext, this)
        return entry
    }

    @Synchronized
    fun loadQueue(): List<PendingAudioJob> {
        if (!queueFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(queueFile.readText())
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                PendingAudioJob(
                    id = obj.getString("id"),
                    dateKey = obj.getString("dateKey"),
                    hourKey = obj.getString("hourKey"),
                    clipFileName = obj.getString("clipFileName"),
                    startTimeIso = obj.getString("startTimeIso"),
                    durationSec = obj.optDouble("durationSec", 60.0),
                    attempts = obj.optInt("attempts", 0),
                    lastError = obj.optString("lastError", ""),
                    locationLabel = obj.optString("locationLabel", ""),
                    latitude = if (obj.has("latitude") && !obj.isNull("latitude")) obj.optDouble("latitude") else null,
                    longitude = if (obj.has("longitude") && !obj.isNull("longitude")) obj.optDouble("longitude") else null
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveQueue(list: List<PendingAudioJob>) {
        val arr = JSONArray()
        for (j in list) {
            arr.put(
                JSONObject().apply {
                    put("id", j.id)
                    put("dateKey", j.dateKey)
                    put("hourKey", j.hourKey)
                    put("clipFileName", j.clipFileName)
                    put("startTimeIso", j.startTimeIso)
                    put("durationSec", j.durationSec)
                    put("attempts", j.attempts)
                    put("lastError", j.lastError)
                    put("locationLabel", j.locationLabel)
                    if (j.latitude != null) put("latitude", j.latitude)
                    if (j.longitude != null) put("longitude", j.longitude)
                }
            )
        }
        queueFile.writeText(arr.toString(2))
    }

    @Synchronized
    fun enqueueJob(job: PendingAudioJob) {
        val list = loadQueue().toMutableList()
        list.add(job)
        saveQueue(list)
    }

    @Synchronized
    fun removeJob(jobId: String) {
        saveQueue(loadQueue().filterNot { it.id == jobId })
    }

    fun getTotalAudioBytes(): Long {
        return audioDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    fun clearAudioOnly() {
        audioDir.listFiles()?.forEach { it.delete() }
    }

    fun listRawAudioHours(): List<RawAudioHourGroup> {
        val allFiles = audioDir.listFiles { f ->
            f.isFile &&
                f.length() > 1_000L &&
                !f.name.startsWith("hour-play-") &&
                !f.name.startsWith("merged-") &&
                f.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("m4a", "mp4", "mp3", "wav", "ogg", "aac", "flac", "webm")
        }?.toList() ?: return emptyList()

        val clipRegex = Regex("""^(?:clip|import|upload)-(\d+)(?:\.|-)""")
        val segsByClip = loadSegments()
            .filter { it.clipFileName.isNotBlank() }
            .groupBy { it.clipFileName }

        data class RawClipItem(val file: File, val startMs: Long, val durationSec: Double)

        val items = allFiles.map { file ->
            val nameTs = clipRegex.find(file.name)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?.takeIf { it > 1_000_000_000_000L }
            val segAnchorMs = segsByClip[file.name]?.minByOrNull { parseIsoMsOrZero(it.startTimeIso) }?.let { seg ->
                val ms = parseIsoMsOrZero(seg.startTimeIso)
                if (ms > 0L) ms - (seg.offsetStartSec.coerceAtLeast(0.0) * 1000.0).toLong() else null
            }
            val startMs = nameTs ?: segAnchorMs ?: file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
            val retriever = android.media.MediaMetadataRetriever()
            val durSec = try {
                retriever.setDataSource(file.absolutePath)
                val ms = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                (ms / 1000.0).coerceAtLeast(1.0)
            } catch (_: Exception) {
                (file.length() / 8_000.0).coerceAtLeast(1.0)
            } finally {
                runCatching { retriever.release() }
            }
            RawClipItem(file, startMs, durSec)
        }.sortedBy { it.startMs }

        return items
            .groupBy { hourKeyFor(it.startMs) }
            .entries
            .sortedByDescending { it.key }
            .map { (hk, group) ->
                RawAudioHourGroup(
                    hourKey = hk,
                    dateKey = hk.substringBefore("T"),
                    files = group.map { it.file },
                    totalDurationSec = group.sumOf { it.durationSec },
                    totalBytes = group.sumOf { it.file.length() }
                )
            }
    }

    companion object {
        private val isoPrefixRegex = Regex("""^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?""")
        private val tzSuffixRegex = Regex("""(Z|[+-]\d{2}:?\d{2})$""", RegexOption.IGNORE_CASE)
        private val trailingSegIndexRegex = Regex("""(?:-seg-|-)(\d+)$""")

        fun formatUtcIso(ms: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            return fmt.format(Date(ms))
        }

        fun formatClockHm(iso: String): String {
            val ms = parseIsoMsOrZero(iso)
            if (ms > 0L) {
                return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
            }
            return iso.substringAfter("T", "").take(5)
        }

        fun extractTrailingSequenceIndex(id: String): Int {
            val m = trailingSegIndexRegex.find(id.trim()) ?: return Int.MAX_VALUE
            return m.groupValues[1].toIntOrNull() ?: Int.MAX_VALUE
        }

        val segmentChronologicalComparator = compareBy<TranscriptEntry>(
            { parseIsoMsOrZero(it.startTimeIso) },
            { it.offsetStartSec },
            { extractTrailingSequenceIndex(it.id) },
            { it.startTimeIso },
            { it.id }
        )

        fun dateKeyFor(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

        fun hourKeyFor(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(Date(ms))

        fun formatHourRange(hourKey: String): String {
            val hh = hourKey.substringAfter("T", "00").toIntOrNull() ?: 0
            val next = (hh + 1) % 24
            return "%02d:00 – %02d:00".format(hh, next)
        }

        fun canonicalHourKey(entry: TranscriptEntry): String {
            val ms = parseIsoMsOrZero(entry.startTimeIso)
            if (ms > 0L) return hourKeyFor(ms)
            if (entry.hourKey.isNotBlank()) return entry.hourKey
            if (entry.dateKey.isNotBlank()) return "${entry.dateKey}T00"
            return "0000-00-00T00"
        }

        fun canonicalDateKey(entry: TranscriptEntry): String {
            val ms = parseIsoMsOrZero(entry.startTimeIso)
            if (ms > 0L) return dateKeyFor(ms)
            return entry.dateKey
        }

        fun parseLegacyLocalIsoMsOrZero(iso: String): Long {
            val trimmed = iso.trim()
            if (trimmed.isEmpty()) return 0L
            val m = isoPrefixRegex.find(trimmed) ?: return parseIsoMsOrZero(trimmed)
            val year = m.groupValues[1].toIntOrNull() ?: return 0L
            val month = m.groupValues[2].toIntOrNull() ?: return 0L
            val day = m.groupValues[3].toIntOrNull() ?: return 0L
            val hour = m.groupValues[4].toIntOrNull() ?: return 0L
            val minute = m.groupValues[5].toIntOrNull() ?: return 0L
            val second = m.groupValues[6].toIntOrNull() ?: return 0L
            val fracRaw = m.groupValues[7]
            val millis = if (fracRaw.isNotEmpty()) fracRaw.padEnd(3, '0').take(3).toIntOrNull() ?: 0 else 0
            val cal = java.util.Calendar.getInstance()
            cal.set(java.util.Calendar.YEAR, year)
            cal.set(java.util.Calendar.MONTH, (month - 1).coerceIn(0, 11))
            cal.set(java.util.Calendar.DAY_OF_MONTH, day.coerceIn(1, 31))
            cal.set(java.util.Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            cal.set(java.util.Calendar.MINUTE, minute.coerceIn(0, 59))
            cal.set(java.util.Calendar.SECOND, second.coerceIn(0, 59))
            cal.set(java.util.Calendar.MILLISECOND, millis.coerceIn(0, 999))
            return cal.timeInMillis
        }

        fun parseIsoMsOrZero(iso: String): Long {
            val trimmed = iso.trim()
            if (trimmed.isEmpty()) return 0L
            val m = isoPrefixRegex.find(trimmed)
            if (m != null) {
                val year = m.groupValues[1].toIntOrNull()
                val month = m.groupValues[2].toIntOrNull()
                val day = m.groupValues[3].toIntOrNull()
                val hour = m.groupValues[4].toIntOrNull()
                val minute = m.groupValues[5].toIntOrNull()
                val second = m.groupValues[6].toIntOrNull()
                val fracRaw = m.groupValues[7]
                val millis = if (fracRaw.isNotEmpty()) {
                    fracRaw.padEnd(3, '0').take(3).toIntOrNull() ?: 0
                } else {
                    0
                }
                if (year != null && month != null && day != null && hour != null && minute != null && second != null) {
                    val tzMatch = tzSuffixRegex.find(trimmed)
                    val tz = when {
                        tzMatch == null -> TimeZone.getDefault()
                        tzMatch.value.equals("Z", ignoreCase = true) -> TimeZone.getTimeZone("UTC")
                        else -> TimeZone.getTimeZone("GMT${tzMatch.value}")
                    }
                    val cal = java.util.Calendar.getInstance(tz)
                    cal.set(java.util.Calendar.YEAR, year)
                    cal.set(java.util.Calendar.MONTH, (month - 1).coerceIn(0, 11))
                    cal.set(java.util.Calendar.DAY_OF_MONTH, day.coerceIn(1, 31))
                    cal.set(java.util.Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                    cal.set(java.util.Calendar.MINUTE, minute.coerceIn(0, 59))
                    cal.set(java.util.Calendar.SECOND, second.coerceIn(0, 59))
                    cal.set(java.util.Calendar.MILLISECOND, millis.coerceIn(0, 999))
                    return cal.timeInMillis
                }
            }
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSS",
                "yyyy-MM-dd'T'HH:mm:ss"
            )
            for (pattern in patterns) {
                val parsed = runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply {
                        if (pattern.endsWith("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                    }.parse(trimmed)?.time
                }.getOrNull()
                if (parsed != null) return parsed
            }
            return 0L
        }

        fun parseIsoMs(iso: String): Long {
            val ms = parseIsoMsOrZero(iso)
            return if (ms > 0L) ms else System.currentTimeMillis()
        }
    }
}
