package nl.daglog.recorder

data class SpeakerInfoCard(
    val partnerName: String = "",
    val children: List<String> = emptyList(),
    val address: String = "",
    val hobbies: List<String> = emptyList(),
    val notes: String = ""
)

data class SpeakerInfo(
    val id: String,
    val name: String,
    val voiceProfile: String = "",
    val colorHex: Long = 0xFF0A84FF,
    val avatarFileName: String = "",
    val infoCard: SpeakerInfoCard = SpeakerInfoCard()
)

data class TranscriptEntry(
    val id: String,
    val dateKey: String,     // YYYY-MM-DD
    val hourKey: String,     // YYYY-MM-DDTHH
    val clipFileName: String,
    val speakerId: String,
    val startTimeIso: String,
    val offsetStartSec: Double,
    val offsetEndSec: Double,
    val text: String,
    val topic: String = "",
    val locationLabel: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val entryType: String = "transcript", // "transcript" of "call"
    val callDirection: String = "",       // "incoming", "outgoing", "missed", ""
    val phoneNumber: String = "",
    val endTimeIso: String = "",
    val source: String = "mic",           // "mic" or "upload"
    val notes: String = "",               // Custom notes for phone calls / entries
    val isBlurred: Boolean = false        // Privacy blur flag
)

data class PendingAudioJob(
    val id: String,
    val dateKey: String,
    val hourKey: String,
    val clipFileName: String,
    val startTimeIso: String,
    val durationSec: Double,
    val attempts: Int = 0,
    val lastError: String = "",
    val locationLabel: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null
)

data class TranscribedSegmentResult(
    val speakerId: String,
    val speakerLabel: String,
    val voiceProfile: String,
    val startOffsetSec: Double,
    val endOffsetSec: Double,
    val text: String
)

data class SpeakerUpdateResult(
    val speakerId: String,
    val speakerLabel: String = "",
    val partnerName: String = "",
    val children: List<String> = emptyList(),
    val address: String = "",
    val hobbies: List<String> = emptyList(),
    val notes: String = ""
)

data class TranscribeResponseResult(
    val isSpeechDetected: Boolean,
    val topic: String,
    val segments: List<TranscribedSegmentResult>,
    val speakerUpdates: List<SpeakerUpdateResult> = emptyList()
)

data class SpeakerAuditSuggestion(
    val segmentId: String,
    val currentSpeakerId: String,
    val currentSpeakerName: String,
    val suggestedSpeakerId: String,
    val suggestedSpeakerLabel: String,
    val confidence: String = "gemiddeld",
    val reason: String = ""
)

data class SpeakerAuditResult(
    val checkedCount: Int,
    val summary: String,
    val suggestions: List<SpeakerAuditSuggestion>
)

data class ApiProviderQuota(
    val configured: Boolean = false,
    val liveVerified: Boolean = false,
    val used: Int = 0,
    val remaining: Double? = null,
    val limit: Double? = null,
    val unit: String = "",
    val displayValue: String = "",
    val statusNote: String = "",
    val exhausted: Boolean = false,
    val period: String = "dag"
)

data class ServerHealthInfo(
    val connected: Boolean,
    val message: String,
    val gemini: ApiProviderQuota? = null,
    val deepgram: ApiProviderQuota? = null,
    val groq: ApiProviderQuota? = null
)

data class LiveSpeakerIdentifyResult(
    val isSpeechDetected: Boolean = false,
    val speakerId: String = "",
    val speakerLabel: String = "",
    val voiceProfile: String = "",
    val confidence: String = "gemiddeld",
    val skippedCooldown: Boolean = false,
    val rateLimited: Boolean = false,
    val retryAfterSec: Int = 0
)
