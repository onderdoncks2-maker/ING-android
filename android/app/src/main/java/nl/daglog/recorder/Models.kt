package nl.daglog.recorder

data class SpeakerInfo(
    val id: String,
    val name: String,
    val voiceProfile: String = "",
    val colorHex: Long = 0xFFC2410C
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
    val topic: String = ""
)

data class PendingAudioJob(
    val id: String,
    val dateKey: String,
    val hourKey: String,
    val clipFileName: String,
    val startTimeIso: String,
    val durationSec: Double,
    val attempts: Int = 0,
    val lastError: String = ""
)

data class TranscribedSegmentResult(
    val speakerId: String,
    val speakerLabel: String,
    val voiceProfile: String,
    val startOffsetSec: Double,
    val endOffsetSec: Double,
    val text: String
)

data class TranscribeResponseResult(
    val isSpeechDetected: Boolean,
    val topic: String,
    val segments: List<TranscribedSegmentResult>
)
