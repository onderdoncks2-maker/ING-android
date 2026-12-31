package nl.daglog.recorder

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

data class ActiveAudioPlayback(
    val entry: TranscriptEntry,
    val speakerName: String,
    val rangeStartMs: Int,
    val rangeEndMs: Int,
    val clipDurationMs: Int,
    val currentPosMs: Int,
    val isPlaying: Boolean,
    val isLoading: Boolean = false,
    val error: String? = null
)

fun formatPlaybackClock(ms: Int): String {
    val totalSec = (ms.coerceAtLeast(0) / 1000)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return "%d:%02d".format(mins, secs)
}

class AudioPlaybackController(
    val context: Context,
    val scope: CoroutineScope
) {
    var activePlayback by mutableStateOf<ActiveAudioPlayback?>(null)
    var isScrubbingAudio by mutableStateOf(false)
    var scrubTargetPosMs by mutableIntStateOf(0)
    var playbackToken by mutableIntStateOf(0)
    var playbackFileQueue by mutableStateOf<List<File>>(emptyList())
    var playbackQueueIndex by mutableIntStateOf(0)
    var loadingHourKey by mutableStateOf<String?>(null)
    var mediaPlayer: MediaPlayer? = null

    fun stopPlayback() {
        playbackToken++
        isScrubbingAudio = false
        playbackFileQueue = emptyList()
        playbackQueueIndex = 0
        runCatching {
            mediaPlayer?.setOnPreparedListener(null)
            mediaPlayer?.setOnSeekCompleteListener(null)
            mediaPlayer?.setOnCompletionListener(null)
            mediaPlayer?.setOnErrorListener(null)
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.stop()
            }
            mediaPlayer?.release()
        }
        mediaPlayer = null
        activePlayback = null
    }

    fun togglePlaybackPause() {
        val current = activePlayback ?: return
        val mp = mediaPlayer ?: return
        if (current.isLoading) return
        if (current.isPlaying) {
            runCatching {
                if (mp.isPlaying) mp.pause()
            }
            val pos = runCatching { mp.currentPosition }.getOrDefault(current.currentPosMs)
            activePlayback = current.copy(
                isPlaying = false,
                currentPosMs = pos.coerceIn(current.rangeStartMs, current.rangeEndMs)
            )
        } else {
            val curPos = current.currentPosMs
            val resumeTarget = if (curPos >= current.rangeEndMs - 250 || curPos < current.rangeStartMs) {
                current.rangeStartMs
            } else {
                curPos
            }
            val token = playbackToken
            runCatching {
                val playerPos = runCatching { mp.currentPosition }.getOrDefault(resumeTarget)
                if (kotlin.math.abs(playerPos - resumeTarget) > 250) {
                    mp.setOnSeekCompleteListener { player ->
                        if (playbackToken == token) {
                            runCatching { player.start() }
                            activePlayback = activePlayback?.copy(
                                isPlaying = true,
                                currentPosMs = resumeTarget,
                                error = null
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        mp.seekTo(resumeTarget.toLong(), MediaPlayer.SEEK_CLOSEST)
                    } else {
                        mp.seekTo(resumeTarget)
                    }
                } else {
                    mp.start()
                    activePlayback = current.copy(
                        isPlaying = true,
                        currentPosMs = resumeTarget,
                        error = null
                    )
                }
            }.onFailure { err ->
                activePlayback = current.copy(
                    isPlaying = false,
                    error = "Kon weergave niet hervatten: ${err.message ?: "onbekend"}"
                )
            }
        }
    }

    fun seekPlaybackTo(targetAbsMs: Int) {
        val current = activePlayback ?: return
        val mp = mediaPlayer ?: return
        val clamped = targetAbsMs.coerceIn(current.rangeStartMs, current.rangeEndMs)
        val shouldPlay = current.isPlaying
        val token = playbackToken
        activePlayback = current.copy(currentPosMs = clamped, error = null)
        runCatching {
            mp.setOnSeekCompleteListener { player ->
                if (playbackToken == token && shouldPlay && !player.isPlaying) {
                    runCatching { player.start() }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mp.seekTo(clamped.toLong(), MediaPlayer.SEEK_CLOSEST)
            } else {
                mp.seekTo(clamped)
            }
        }
    }

    fun startPlaybackFile(
        file: File,
        entry: TranscriptEntry,
        speakerLabel: String,
        requestedStartMs: Int,
        requestedEndMs: Int,
        fullFile: Boolean,
        queueFiles: List<File> = emptyList(),
        queueIndex: Int = 0
    ) {
        stopPlayback()
        playbackFileQueue = queueFiles
        playbackQueueIndex = queueIndex

        val initialStartMs = if (fullFile) 0 else requestedStartMs.coerceAtLeast(0)
        val initialEndMs = if (!fullFile && requestedEndMs > initialStartMs + 500) {
            requestedEndMs
        } else {
            requestedEndMs.coerceAtLeast(initialStartMs + 5_000)
        }

        val token = ++playbackToken
        activePlayback = ActiveAudioPlayback(
            entry = entry,
            speakerName = speakerLabel,
            rangeStartMs = initialStartMs,
            rangeEndMs = initialEndMs.coerceAtLeast(initialStartMs + 1_000),
            clipDurationMs = initialEndMs.coerceAtLeast(initialStartMs + 1_000),
            currentPosMs = initialStartMs,
            isPlaying = false,
            isLoading = true
        )

        runCatching {
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            FileInputStream(file).use { fis ->
                mp.setDataSource(fis.fd)
            }
            mp.setOnErrorListener { _, what, extra ->
                if (playbackToken == token) {
                    runCatching {
                        mp.reset()
                        mp.release()
                    }
                    mediaPlayer = null
                    activePlayback = activePlayback?.copy(
                        isPlaying = false,
                        isLoading = false,
                        error = "Kon audio niet afspelen (code $what/$extra)"
                    )
                }
                true
            }
            mp.setOnCompletionListener {
                if (playbackToken == token) {
                    val nextIdx = queueIndex + 1
                    if (queueFiles.isNotEmpty() && nextIdx < queueFiles.size) {
                        val nextFile = queueFiles[nextIdx]
                        val updatedEntry = entry.copy(
                            text = "Deel ${nextIdx + 1}/${queueFiles.size} · onbewerkte opname"
                        )
                        startPlaybackFile(
                            file = nextFile,
                            entry = updatedEntry,
                            speakerLabel = speakerLabel,
                            requestedStartMs = 0,
                            requestedEndMs = 0,
                            fullFile = true,
                            queueFiles = queueFiles,
                            queueIndex = nextIdx
                        )
                    } else {
                        val cur = activePlayback
                        if (cur != null) {
                            activePlayback = cur.copy(
                                isPlaying = false,
                                isLoading = false,
                                currentPosMs = cur.rangeStartMs
                            )
                        }
                    }
                }
            }
            mp.setOnPreparedListener { prepared ->
                if (playbackToken != token) {
                    runCatching { prepared.release() }
                    return@setOnPreparedListener
                }
                val rawDur = prepared.duration
                val clipDurMs = if (rawDur > 0) {
                    rawDur
                } else {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull()
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatching { retriever.release() }
                    }?.takeIf { it > 0 } ?: initialEndMs.coerceAtLeast(5_000)
                }
                val safeClipDur = clipDurMs.coerceAtLeast(1_000)
                val safeStart = if (fullFile) {
                    0
                } else {
                    requestedStartMs.coerceIn(0, (safeClipDur - 400).coerceAtLeast(0))
                }
                val safeEnd = if (fullFile) {
                    safeClipDur
                } else if (requestedEndMs > requestedStartMs + 500) {
                    requestedEndMs.coerceIn((safeStart + 1_000).coerceAtMost(safeClipDur), safeClipDur)
                } else {
                    safeClipDur
                }
                activePlayback = activePlayback?.copy(
                    rangeStartMs = safeStart,
                    rangeEndMs = safeEnd,
                    clipDurationMs = safeClipDur,
                    currentPosMs = safeStart,
                    isLoading = false
                )

                if (safeStart > 0) {
                    prepared.setOnSeekCompleteListener { player ->
                        if (playbackToken == token) {
                            runCatching { player.start() }
                            activePlayback = activePlayback?.copy(
                                isPlaying = true,
                                isLoading = false,
                                currentPosMs = safeStart
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        prepared.seekTo(safeStart.toLong(), MediaPlayer.SEEK_CLOSEST)
                    } else {
                        prepared.seekTo(safeStart)
                    }
                } else {
                    runCatching { prepared.start() }
                    activePlayback = activePlayback?.copy(
                        isPlaying = true,
                        isLoading = false,
                        currentPosMs = 0
                    )
                }
            }
            mp.prepareAsync()
        }.onFailure { err ->
            stopPlayback()
            Toast.makeText(
                context,
                "Kon audiofragment niet afspelen: ${err.message ?: "onbekend"}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun playEntry(entry: TranscriptEntry, speakers: List<SpeakerInfo>, archive: LocalArchive) {
        val existing = activePlayback
        if (existing != null && existing.entry.id == entry.id && mediaPlayer != null && existing.error == null) {
            togglePlaybackPause()
            return
        }

        if (!archive.hasPlayableAudio(entry.clipFileName)) {
            Toast.makeText(
                context,
                "Geen audiobestand beschikbaar voor dit fragment.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val file = archive.getAudioFile(entry.clipFileName)
        val speakerLabel = speakers.find { it.id == entry.speakerId }?.name ?: entry.speakerId
        val startMs = (entry.offsetStartSec * 1000).toInt().coerceAtLeast(0)
        val endMs = if (entry.offsetEndSec > entry.offsetStartSec + 0.5) {
            (entry.offsetEndSec * 1000).toInt()
        } else {
            startMs + 5_000
        }
        startPlaybackFile(
            file = file,
            entry = entry,
            speakerLabel = speakerLabel,
            requestedStartMs = startMs,
            requestedEndMs = endMs,
            fullFile = false
        )
    }

    fun playHourGroup(group: RawAudioHourGroup) {
        val syntheticId = "hour-${group.hourKey}"
        val existing = activePlayback
        if (existing != null && existing.entry.id == syntheticId && mediaPlayer != null && existing.error == null) {
            togglePlaybackPause()
            return
        }
        val validFiles = group.files.filter { it.exists() && it.length() > 1_000L }
        if (validFiles.isEmpty()) {
            Toast.makeText(context, "Geen onbewerkte opname gevonden voor dit uur.", Toast.LENGTH_SHORT).show()
            return
        }
        loadingHourKey = group.hourKey
        val title = "Volledig uur · ${group.dateKey} (${LocalArchive.formatHourRange(group.hourKey)})"
        scope.launch {
            val resolved: Pair<File, List<File>> = withContext(Dispatchers.IO) {
                if (validFiles.size == 1) {
                    validFiles.first() to emptyList()
                } else {
                    val cacheDir = File(context.cacheDir, "hour_blocks").apply { mkdirs() }
                    val cached = File(cacheDir, "uur-${group.hourKey.replace(":", "-")}.m4a")
                    val newestSrc = validFiles.maxOf { it.lastModified() }
                    val ready = if (cached.exists() && cached.length() > 1_000L && cached.lastModified() >= newestSrc) {
                        true
                    } else {
                        AudioMerger.mergeFilesToM4a(validFiles, cached)
                    }
                    if (ready && cached.exists() && cached.length() > 1_000L) {
                        cached to emptyList()
                    } else {
                        validFiles.first() to validFiles
                    }
                }
            }
            loadingHourKey = null
            val (firstFile, fallbackQueue) = resolved
            val subtitle = if (fallbackQueue.isNotEmpty()) {
                "Deel 1/${fallbackQueue.size} · onbewerkte opname"
            } else {
                "${validFiles.size} ${if (validFiles.size == 1) "opname" else "opnames"} · onbewerkte audio"
            }
            val syntheticEntry = TranscriptEntry(
                id = syntheticId,
                dateKey = group.dateKey,
                hourKey = group.hourKey,
                clipFileName = firstFile.name,
                speakerId = "hour-block",
                startTimeIso = "${group.hourKey}:00:00",
                offsetStartSec = 0.0,
                offsetEndSec = group.totalDurationSec,
                text = subtitle
            )
            startPlaybackFile(
                file = firstFile,
                entry = syntheticEntry,
                speakerLabel = title,
                requestedStartMs = 0,
                requestedEndMs = (group.totalDurationSec * 1000.0).toInt().coerceAtLeast(5_000),
                fullFile = true,
                queueFiles = fallbackQueue,
                queueIndex = 0
            )
        }
    }
}

@Composable
fun rememberAudioPlaybackController(): AudioPlaybackController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { AudioPlaybackController(context.applicationContext, scope) }

    LaunchedEffect(controller.activePlayback?.entry?.id, controller.activePlayback?.isPlaying) {
        while (true) {
            val cur = controller.activePlayback ?: break
            if (!cur.isPlaying) break
            val mp = controller.mediaPlayer ?: break
            if (!controller.isScrubbingAudio) {
                val pos = runCatching {
                    if (mp.isPlaying) mp.currentPosition else cur.currentPosMs
                }.getOrDefault(cur.currentPosMs)
                if (pos >= cur.rangeEndMs + 150) {
                    runCatching {
                        if (mp.isPlaying) mp.pause()
                    }
                    controller.activePlayback = cur.copy(
                        isPlaying = false,
                        currentPosMs = cur.rangeEndMs
                    )
                    break
                } else {
                    controller.activePlayback = cur.copy(
                        currentPosMs = pos.coerceIn(cur.rangeStartMs, cur.rangeEndMs)
                    )
                }
            }
            kotlinx.coroutines.delay(120L)
        }
    }

    return controller
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlaybackBar(
    playback: ActiveAudioPlayback,
    isScrubbing: Boolean,
    scrubTargetPosMs: Int,
    onTogglePlayPause: () -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onClose: () -> Unit
) {
    val spanMs = (playback.rangeEndMs - playback.rangeStartMs).coerceAtLeast(1_000)
    val activeAbsPos = if (isScrubbing) scrubTargetPosMs else playback.currentPosMs
    val relMs = (activeAbsPos - playback.rangeStartMs).coerceIn(0, spanMs)

    Surface(
        color = Color(0xEC1C1C1E),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    onClick = onTogglePlayPause,
                    shape = CircleShape,
                    color = AccentBlue,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (playback.isPlaying) "Pauzeer audio" else "Speel audio af",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = playback.speakerName,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = InkLight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (playback.isLoading) {
                                "Laden..."
                            } else {
                                "${formatPlaybackClock(relMs)} / ${formatPlaybackClock(spanMs)}"
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                    }
                    if (playback.error != null) {
                        Text(
                            text = playback.error,
                            fontSize = 11.sp,
                            color = RecordRed,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = playback.entry.text,
                            fontSize = 11.sp,
                            color = MutedZinc,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Sluit audiospeler",
                        tint = MutedZinc,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Slider(
                value = (relMs.toFloat() / spanMs.toFloat()).coerceIn(0f, 1f),
                onValueChange = onScrubChange,
                onValueChangeFinished = onScrubFinished,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = AccentBlue,
                    inactiveTrackColor = TrackColor
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
            )
        }
    }
}
