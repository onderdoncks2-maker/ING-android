package nl.daglog.recorder

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class RateLimitException(
    message: String,
    val retryAfterSec: Int = 60,
    val quotaType: String = "minute"
) : RuntimeException(message)

object DaglogApiClient {

    private fun inferMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mp3"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "webm" -> "audio/webm"
            else -> "audio/mp4"
        }
    }

    fun transcribeClip(
        serverUrl: String,
        audioFile: File,
        durationSec: Double,
        knownSpeakers: List<SpeakerInfo>,
        languageHint: String
    ): TranscribeResponseResult {
        val bytes = audioFile.readBytes()
        val base64Audio = Base64.encodeToString(bytes, Base64.NO_WRAP)

        val speakersJson = JSONArray()
        for (s in knownSpeakers.take(12)) {
            speakersJson.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("voiceProfile", s.voiceProfile)
                }
            )
        }

        val body = JSONObject().apply {
            put("audioBase64", base64Audio)
            put("mimeType", inferMimeType(audioFile.name))
            put("durationSec", durationSec)
            put("languageHint", languageHint)
            put("diarize", true)
            put("knownSpeakers", speakersJson)
        }

        val endpoint = URL("${serverUrl.trimEnd('/')}/api/transcribe")
        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 180_000
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        try {
            conn.outputStream.use { out ->
                out.write(body.toString().toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            if (code in 300..399) {
                throw RuntimeException("Server vraagt om login (HTTP $code) — gebruik de gepubliceerde Daglog-URL")
            }
            if (code == 404) {
                throw RuntimeException("Server niet live (HTTP 404) — publiceer Daglog eerst en controleer de Server-URL")
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

            if (code !in 200..299) {
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                val errMsg = parsed?.optString("error")?.ifBlank { null } ?: "Serverfout ($code)"
                if (code == 429) {
                    val retrySec = parsed?.optInt("retryAfterSec", 60)?.coerceAtLeast(30) ?: 60
                    val quotaType = parsed?.optString("quotaType", "minute")?.ifBlank { "minute" } ?: "minute"
                    throw RateLimitException(errMsg, retrySec, quotaType)
                }
                throw RuntimeException(errMsg)
            }

            val json = JSONObject(raw)
            val segmentsArr = json.optJSONArray("segments") ?: JSONArray()
            val segments = (0 until segmentsArr.length()).mapNotNull { i ->
                val obj = segmentsArr.getJSONObject(i)
                val text = obj.optString("text", "").trim()
                if (text.isEmpty()) null
                else TranscribedSegmentResult(
                    speakerId = obj.optString("speakerId", "speaker-1"),
                    speakerLabel = obj.optString("speakerLabel", "Spreker 1"),
                    voiceProfile = obj.optString("voiceProfile", ""),
                    startOffsetSec = obj.optDouble("startOffsetSec", 0.0),
                    endOffsetSec = obj.optDouble("endOffsetSec", durationSec),
                    text = text
                )
            }

            val updatesArr = json.optJSONArray("speakerUpdates") ?: JSONArray()
            val speakerUpdates = (0 until updatesArr.length()).mapNotNull { i ->
                val obj = updatesArr.optJSONObject(i) ?: return@mapNotNull null
                val spId = obj.optString("speakerId", "").trim()
                if (spId.isEmpty()) return@mapNotNull null
                val childrenArr = obj.optJSONArray("children") ?: JSONArray()
                val children = (0 until childrenArr.length())
                    .mapNotNull { c -> childrenArr.optString(c, "").trim().ifEmpty { null } }
                val hobbiesArr = obj.optJSONArray("hobbies") ?: JSONArray()
                val hobbies = (0 until hobbiesArr.length())
                    .mapNotNull { h -> hobbiesArr.optString(h, "").trim().ifEmpty { null } }
                SpeakerUpdateResult(
                    speakerId = spId,
                    speakerLabel = obj.optString("speakerLabel", "").trim(),
                    partnerName = obj.optString("partnerName", "").trim(),
                    children = children,
                    address = obj.optString("address", "").trim(),
                    hobbies = hobbies,
                    notes = obj.optString("notes", "").trim()
                )
            }

            return TranscribeResponseResult(
                isSpeechDetected = json.optBoolean("isSpeechDetected", segments.isNotEmpty()),
                topic = json.optString("topic", ""),
                segments = segments,
                speakerUpdates = speakerUpdates
            )
        } finally {
            conn.disconnect()
        }
    }

    fun auditTimelineSpeakers(
        serverUrl: String,
        entries: List<TranscriptEntry>,
        knownSpeakers: List<SpeakerInfo>
    ): SpeakerAuditResult {
        val speakerMap = knownSpeakers.associateBy { it.id }
        val segsJson = JSONArray()
        for (e in entries.take(140)) {
            val spName = speakerMap[e.speakerId]?.name ?: e.speakerId
            segsJson.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("time", e.startTimeIso.substringAfter("T", "").take(5))
                    put("hourKey", LocalArchive.canonicalHourKey(e))
                    put("clipId", e.clipFileName)
                    put("speakerId", e.speakerId)
                    put("speakerName", spName)
                    put("text", e.text)
                }
            )
        }

        val speakersJson = JSONArray()
        for (s in knownSpeakers.take(30)) {
            val cardJson = JSONObject().apply {
                if (s.infoCard.partnerName.isNotBlank()) put("partnerName", s.infoCard.partnerName)
                if (s.infoCard.children.isNotEmpty()) put("children", JSONArray(s.infoCard.children))
                if (s.infoCard.address.isNotBlank()) put("address", s.infoCard.address)
                if (s.infoCard.hobbies.isNotEmpty()) put("hobbies", JSONArray(s.infoCard.hobbies))
                if (s.infoCard.notes.isNotBlank()) put("notes", s.infoCard.notes)
            }
            speakersJson.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("voiceProfile", s.voiceProfile)
                    put("infoCard", cardJson)
                }
            )
        }

        val body = JSONObject().apply {
            put("segments", segsJson)
            put("knownSpeakers", speakersJson)
        }

        val endpoint = URL("${serverUrl.trimEnd('/')}/api/audit-speakers")
        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        try {
            conn.outputStream.use { out ->
                out.write(body.toString().toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            if (code in 300..399) {
                throw RuntimeException("Server vraagt om login (HTTP $code) — gebruik de gepubliceerde Mike Drop-URL")
            }
            if (code == 404) {
                throw RuntimeException("Server nog niet bijgewerkt (HTTP 404) — publiceer eerst de nieuwste versie")
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

            if (code !in 200..299) {
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                val errMsg = parsed?.optString("error")?.ifBlank { null } ?: "Serverfout ($code)"
                throw RuntimeException(errMsg)
            }

            val json = JSONObject(raw)
            val arr = json.optJSONArray("suggestions") ?: JSONArray()
            val suggestions = (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val segId = obj.optString("segmentId", "").trim()
                val sugLabel = obj.optString("suggestedSpeakerLabel", "").trim()
                if (segId.isEmpty() || sugLabel.isEmpty()) return@mapNotNull null
                SpeakerAuditSuggestion(
                    segmentId = segId,
                    currentSpeakerId = obj.optString("currentSpeakerId", ""),
                    currentSpeakerName = obj.optString("currentSpeakerName", ""),
                    suggestedSpeakerId = obj.optString("suggestedSpeakerId", ""),
                    suggestedSpeakerLabel = sugLabel,
                    confidence = obj.optString("confidence", "gemiddeld"),
                    reason = obj.optString("reason", "")
                )
            }

            return SpeakerAuditResult(
                checkedCount = json.optInt("checkedCount", entries.size),
                summary = json.optString("summary", ""),
                suggestions = suggestions
            )
        } finally {
            conn.disconnect()
        }
    }

    fun identifyLiveSpeaker(
        serverUrl: String,
        wavBytes: ByteArray,
        knownSpeakers: List<SpeakerInfo>,
        previousSpeakerId: String = "",
        previousSpeakerLabel: String = ""
    ): LiveSpeakerIdentifyResult {
        val clean = serverUrl.trim().trimEnd('/')
        if (clean.isEmpty() || wavBytes.isEmpty() || knownSpeakers.isEmpty()) {
            return LiveSpeakerIdentifyResult()
        }
        val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val speakersJson = JSONArray()
        for (s in knownSpeakers.take(14)) {
            speakersJson.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("voiceProfile", s.voiceProfile)
                }
            )
        }
        val body = JSONObject().apply {
            put("audioBase64", b64)
            put("mimeType", "audio/wav")
            put("previousSpeakerId", previousSpeakerId)
            put("previousSpeakerLabel", previousSpeakerLabel)
            put("knownSpeakers", speakersJson)
        }
        val endpoint = URL("$clean/api/identify-speaker")
        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 15_000
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { out ->
                out.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code == 429) {
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                return LiveSpeakerIdentifyResult(
                    rateLimited = true,
                    retryAfterSec = parsed?.optInt("retryAfterSec", 35) ?: 35
                )
            }
            if (code !in 200..299) {
                return LiveSpeakerIdentifyResult()
            }
            val json = JSONObject(raw)
            return LiveSpeakerIdentifyResult(
                isSpeechDetected = json.optBoolean("isSpeechDetected", false),
                speakerId = json.optString("speakerId", "").trim(),
                speakerLabel = json.optString("speakerLabel", "").trim(),
                voiceProfile = json.optString("voiceProfile", "").trim(),
                confidence = json.optString("confidence", "gemiddeld").trim(),
                skippedCooldown = json.optBoolean("skippedCooldown", false)
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.optNullableDouble(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }

    private fun parseProviderQuota(obj: JSONObject?, defaultPeriod: String): ApiProviderQuota? {
        if (obj == null) return null
        return ApiProviderQuota(
            configured = obj.optBoolean("configured", false),
            liveVerified = obj.optBoolean("liveVerified", false),
            used = if (obj.has("used") && !obj.isNull("used")) obj.optInt("used", 0) else 0,
            remaining = obj.optNullableDouble("remaining"),
            limit = obj.optNullableDouble("limit"),
            unit = obj.optString("unit", ""),
            displayValue = obj.optString("displayValue", ""),
            statusNote = obj.optString("statusNote", ""),
            exhausted = obj.optBoolean("exhausted", false),
            period = obj.optString("period", defaultPeriod)
        )
    }

    fun fetchServerHealth(serverUrl: String, refresh: Boolean = false): ServerHealthInfo {
        val clean = serverUrl.trim().trimEnd('/')
        if (clean.isEmpty()) {
            return ServerHealthInfo(connected = false, message = "Vul eerst een Server-URL in.")
        }
        return runCatching {
            val endpoint = if (refresh) "$clean/api/health?refresh=1" else "$clean/api/health"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                instanceFollowRedirects = false
            }
            try {
                when (val code = conn.responseCode) {
                    in 200..299 -> {
                        val raw = runCatching {
                            conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        }.getOrNull().orEmpty()
                        val json = runCatching { JSONObject(raw) }.getOrNull()
                        val quotas = json?.optJSONObject("quotas")
                        ServerHealthInfo(
                            connected = true,
                            message = "Verbonden met server.",
                            gemini = parseProviderQuota(quotas?.optJSONObject("gemini"), "dag"),
                            deepgram = parseProviderQuota(quotas?.optJSONObject("deepgram"), "tegoed"),
                            groq = parseProviderQuota(quotas?.optJSONObject("groq"), "dag")
                        )
                    }
                    in 300..399 -> ServerHealthInfo(
                        connected = false,
                        message = "Deze URL vraagt om login (HTTP $code). Gebruik de gepubliceerde app-URL."
                    )
                    404 -> ServerHealthInfo(
                        connected = false,
                        message = "Server nog niet live (HTTP 404). Publiceer eerst je app en vul die URL in."
                    )
                    else -> ServerHealthInfo(
                        connected = false,
                        message = "Server reageert met fout $code."
                    )
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            ServerHealthInfo(
                connected = false,
                message = "Kan server niet bereiken: ${err.message ?: "geen verbinding"}"
            )
        }
    }

    fun checkHealth(serverUrl: String): String {
        return fetchServerHealth(serverUrl).message
    }
}
