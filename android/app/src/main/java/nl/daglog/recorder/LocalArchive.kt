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

    fun getAudioFile(fileName: String): File = File(audioDir, fileName)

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
        val updated = loadSpeakers().map {
            if (it.id == speakerId) it.copy(name = newName.trim().ifEmpty { it.name }) else it
        }
        saveSpeakers(updated)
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

        val updatedSegments = loadSegments().map { entry ->
            if (entry.speakerId == sourceId) entry.copy(speakerId = targetId) else entry
        }
        saveSegments(updatedSegments)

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
        saveSpeakers(updatedSpeakers)
    }

    @Synchronized
    fun loadSegments(): List<TranscriptEntry> {
        if (!segmentsFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(segmentsFile.readText())
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                TranscriptEntry(
                    id = obj.getString("id"),
                    dateKey = obj.getString("dateKey"),
                    hourKey = obj.getString("hourKey"),
                    clipFileName = obj.getString("clipFileName"),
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
                    endTimeIso = obj.optString("endTimeIso", "")
                )
            }.sortedBy { it.startTimeIso }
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
                }
            )
        }
        writeFileAtomic(segmentsFile, arr.toString(2))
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
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)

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

            val startOffset = seg.startOffsetSec.coerceAtLeast(0.0)
            val endOffset = seg.endOffsetSec.coerceAtLeast(startOffset + 1.0)
            val absStartMs = baseTimeMs + (startOffset * 1000).toLong()
            val entryDateKey = dateKeyFor(absStartMs)
            val entryHourKey = hourKeyFor(absStartMs)
            val entry = TranscriptEntry(
                id = "${job.id}-seg-$idx",
                dateKey = entryDateKey,
                hourKey = entryHourKey,
                clipFileName = job.clipFileName,
                speakerId = sp.id,
                startTimeIso = isoFmt.format(Date(absStartMs)),
                offsetStartSec = startOffset,
                offsetEndSec = endOffset,
                text = seg.text.trim(),
                topic = if (idx == 0) result.topic else "",
                locationLabel = job.locationLabel,
                latitude = job.latitude,
                longitude = job.longitude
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
        existingSegments.addAll(added)
        saveSegments(existingSegments.sortedBy { it.startTimeIso })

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

                existingSegments.add(
                    TranscriptEntry(
                        id = "recovered-$hourKey-$hh$mm$ss-$lineIdx",
                        dateKey = dateKey,
                        hourKey = hourKey,
                        clipFileName = "",
                        speakerId = sp.id,
                        startTimeIso = "${dateKey}T$hh:$mm:$ss.000Z",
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
            saveSegmentsWithoutBackup(existingSegments.sortedBy { it.startTimeIso })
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
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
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
            startTimeIso = isoFmt.format(Date(safeStartMs)),
            endTimeIso = isoFmt.format(Date(safeEndMs)),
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
        saveSegments(existing.sortedBy { it.startTimeIso })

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

    companion object {
        fun dateKeyFor(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

        fun hourKeyFor(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(Date(ms))

        fun formatHourRange(hourKey: String): String {
            val hh = hourKey.substringAfter("T", "00").toIntOrNull() ?: 0
            val next = (hh + 1) % 24
            return "%02d:00 – %02d:00".format(hh, next)
        }

        fun parseIsoMs(iso: String): Long {
            return runCatching {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).parse(iso)?.time
            }.getOrNull() ?: System.currentTimeMillis()
        }
    }
}
