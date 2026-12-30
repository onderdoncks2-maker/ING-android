package nl.daglog.recorder

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LocalArchive(context: Context) {
    private val appContext: Context = context.applicationContext
    private val rootDir = File(context.filesDir, "daglog").apply { mkdirs() }
    val audioDir = File(rootDir, "audio").apply { mkdirs() }
    val transcriptsDir = File(rootDir, "transcripts").apply { mkdirs() }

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
            ?.trimEnd('/') ?: BuildConfig.DEFAULT_SERVER_URL
        set(value) {
            prefs.edit().putString("server_url", value.trim().trimEnd('/')).apply()
        }

    var chunkSeconds: Int
        get() = prefs.getInt("chunk_seconds_v2", 900).coerceIn(15, 900)
        set(value) {
            prefs.edit().putInt("chunk_seconds_v2", value.coerceIn(15, 900)).apply()
        }

    var languageHint: String
        get() = prefs.getString("language_hint", "nl") ?: "nl"
        set(value) {
            prefs.edit().putString("language_hint", value).apply()
        }

    var liveSpeakerMode: Boolean
        get() = prefs.getBoolean("live_speaker_mode", false)
        set(value) {
            prefs.edit().putBoolean("live_speaker_mode", value).apply()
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
                SpeakerInfo(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    voiceProfile = obj.optString("voiceProfile", ""),
                    colorHex = obj.optLong("colorHex", speakerPalette[i % speakerPalette.size])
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
                }
            )
        }
        speakersFile.writeText(arr.toString(2))
    }

    @Synchronized
    fun renameSpeaker(speakerId: String, newName: String) {
        val updated = loadSpeakers().map {
            if (it.id == speakerId) it.copy(name = newName.trim().ifEmpty { it.name }) else it
        }
        saveSpeakers(updated)
    }

    @Synchronized
    fun mergeSpeakers(sourceId: String, targetId: String) {
        if (sourceId == targetId) return
        val speakers = loadSpeakers()
        if (speakers.none { it.id == sourceId } || speakers.none { it.id == targetId }) return

        val updatedSegments = loadSegments().map { entry ->
            if (entry.speakerId == sourceId) entry.copy(speakerId = targetId) else entry
        }
        saveSegments(updatedSegments)
        saveSpeakers(speakers.filterNot { it.id == sourceId })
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
        segmentsFile.writeText(arr.toString(2))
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
        val txtFile = getHourlyTranscriptFile(job.hourKey)
        val fileIsNew = !txtFile.exists()
        if (fileIsNew) {
            txtFile.appendText("Daglog Transcript — ${formatHourRange(job.hourKey)} (${job.dateKey})\n\n")
        }

        val lastLocInHour = existingSegments
            .filter { it.hourKey == job.hourKey && it.locationLabel.isNotBlank() }
            .maxByOrNull { it.startTimeIso }
            ?.locationLabel ?: ""
        if (job.locationLabel.isNotBlank() && (fileIsNew || job.locationLabel != lastLocInHour)) {
            txtFile.appendText("Locatie: ${job.locationLabel}\n")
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
            } else if (sp.voiceProfile.isBlank() && seg.voiceProfile.isNotBlank()) {
                val updated = sp.copy(voiceProfile = seg.voiceProfile)
                val pos = speakers.indexOfFirst { it.id == sp!!.id }
                if (pos >= 0) speakers[pos] = updated
                sp = updated
            }

            val startOffset = seg.startOffsetSec.coerceAtLeast(0.0)
            val endOffset = seg.endOffsetSec.coerceAtLeast(startOffset + 1.0)
            val absStartMs = baseTimeMs + (startOffset * 1000).toLong()
            val entry = TranscriptEntry(
                id = "${job.id}-seg-$idx",
                dateKey = job.dateKey,
                hourKey = job.hourKey,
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
            txtFile.appendText("[${clockFmt.format(Date(absStartMs))}] ${sp.name}: ${entry.text}\n")
        }

        saveSpeakers(speakers)
        existingSegments.addAll(added)
        saveSegments(existingSegments.sortedBy { it.startTimeIso })
        SharedArchiveBackup.scheduleSync(appContext, this)
        return added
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
