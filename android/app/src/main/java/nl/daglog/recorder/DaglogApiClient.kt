package nl.daglog.recorder

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object DaglogApiClient {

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
            put("mimeType", "audio/mp4")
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

            if (code !in 200..299) {
                val errMsg = runCatching { JSONObject(raw).optString("error") }
                    .getOrNull()?.ifBlank { null } ?: "Serverfout ($code)"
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

            return TranscribeResponseResult(
                isSpeechDetected = json.optBoolean("isSpeechDetected", segments.isNotEmpty()),
                topic = json.optString("topic", ""),
                segments = segments
            )
        } finally {
            conn.disconnect()
        }
    }
}
