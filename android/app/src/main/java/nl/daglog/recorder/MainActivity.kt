package nl.daglog.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

private val BgCanvas = Color(0xFF000000)
private val SurfaceCard = Color(0xB81C1C1E)
private val DialogSurface = Color(0xF01C1C1E)
private val SurfaceInset = Color(0x14FFFFFF)
private val GlassBorder = Color(0x21FFFFFF)
private val TrackColor = Color(0x26FFFFFF)
private val GlassStroke = BorderStroke(1.dp, GlassBorder)
private val InkLight = Color(0xFFF5F5F7)
private val AccentBlue = Color(0xFF0A84FF)
private val RecordRed = Color(0xFFFF3B30)
private val MutedZinc = Color(0x99EBEBF5)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            @Suppress("DEPRECATION")
            window.statusBarColor = android.graphics.Color.BLACK
            @Suppress("DEPRECATION")
            window.navigationBarColor = android.graphics.Color.BLACK
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
        val archive = LocalArchive(this)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AccentBlue,
                    secondary = AccentBlue,
                    background = BgCanvas,
                    surface = SurfaceCard,
                    onBackground = InkLight,
                    onSurface = InkLight,
                    outline = GlassBorder
                )
            ) {
                DaglogScreen(archive = archive)
            }
        }
    }

    @Deprecated("Fallback for devices/activities requiring 16-bit request codes")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || data == null) return
        when (requestCode) {
            REQ_PICK_BACKUP_TREE -> {
                data.data?.let { uri ->
                    folderPickerResults.value = System.nanoTime() to uri
                }
            }
            REQ_PICK_AUDIO_FILES -> {
                val picked = mutableListOf<Uri>()
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i).uri?.let { picked.add(it) }
                    }
                } else {
                    data.data?.let { picked.add(it) }
                }
                if (picked.isNotEmpty()) {
                    audioPickerResults.value = System.nanoTime() to picked
                }
            }
        }
    }

    companion object {
        const val REQ_PICK_BACKUP_TREE = 4101
        const val REQ_PICK_AUDIO_FILES = 4102
        val folderPickerResults = MutableStateFlow<Pair<Long, Uri>?>(null)
        val audioPickerResults = MutableStateFlow<Pair<Long, List<Uri>>?>(null)
    }
}

private data class ActiveAudioPlayback(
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

@Composable
private fun DaglogScreen(archive: LocalArchive) {
    val context = LocalContext.current
    val snapshot by RecordingForegroundService.snapshot.collectAsState()
    val lastEvent by RecordingForegroundService.events.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var segments by remember { mutableStateOf(archive.loadSegments()) }
    var speakers by remember { mutableStateOf(archive.loadSpeakers()) }
    var searchQuery by remember { mutableStateOf("") }
    var activePlayback by remember { mutableStateOf<ActiveAudioPlayback?>(null) }
    var isScrubbingAudio by remember { mutableStateOf(false) }
    var scrubTargetPosMs by remember { mutableIntStateOf(0) }
    var playbackToken by remember { mutableIntStateOf(0) }
    var playbackFileQueue by remember { mutableStateOf<List<File>>(emptyList()) }
    var playbackQueueIndex by remember { mutableIntStateOf(0) }
    var loadingHourKey by remember { mutableStateOf<String?>(null) }
    var pinEnabled by remember { mutableStateOf(PinStore.hasPin(context)) }
    var isLocked by remember { mutableStateOf(PinStore.hasPin(context)) }
    var isDecoyMode by remember { mutableStateOf(false) }
    var pinModalMode by remember { mutableStateOf<PinMode?>(null) }
    val biometricSupported = remember { BiometricHelper.canAuthenticate(context) }
    var biometricEnabled by remember { mutableStateOf(PinStore.isBiometricEnabled(context)) }
    val appScope = rememberCoroutineScope()
    var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var latestUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var dismissedUpdateCode by remember { mutableIntStateOf(-1) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var updateDialogError by remember { mutableStateOf<String?>(null) }
    var showMicPermissionDialog by remember { mutableStateOf(false) }
    var currentLocationLabel by remember { mutableStateOf("") }
    var loadingLocation by remember { mutableStateOf(false) }
    var linkedBackupFolder by remember { mutableStateOf(SharedArchiveBackup.getLinkedFolderLabel(context)) }
    var lastBackupLabel by remember { mutableStateOf(SharedArchiveBackup.getLastSyncLabel(context)) }
    var backupFeedback by remember { mutableStateOf<String?>(null) }
    var syncingBackup by remember { mutableStateOf(false) }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    fun refreshHeaderLocation() {
        if (!LocationHelper.hasLocationPermission(context)) return
        loadingLocation = true
        appScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                runCatching { LocationHelper.resolveCurrentLocationLabel(context) }.getOrDefault("")
            }
            if (resolved.isNotBlank()) currentLocationLabel = resolved
            loadingLocation = false
        }
    }

    fun runBackupSyncAndRestore(showFeedback: Boolean) {
        if (syncingBackup) return
        syncingBackup = true
        appScope.launch {
            val summary = withContext(Dispatchers.IO) {
                val restored = runCatching {
                    SharedArchiveBackup.restoreIntoArchive(context, archive)
                }.getOrNull()
                runCatching {
                    archive.repairSegmentsFromTranscripts()
                }
                runCatching {
                    SharedArchiveBackup.syncAll(context, archive, forceScripts = false)
                }
                restored
            }
            segments = archive.loadSegments()
            speakers = archive.loadSpeakers()
            linkedBackupFolder = SharedArchiveBackup.getLinkedFolderLabel(context)
            lastBackupLabel = SharedArchiveBackup.getLastSyncLabel(context)
            if (showFeedback && summary != null) {
                backupFeedback = summary.message
            } else if (summary != null && (summary.restoredSegments > 0 || summary.restoredScripts > 0)) {
                backupFeedback = summary.message
            }
            syncingBackup = false
        }
    }

    fun handlePickedBackupTreeUri(uri: Uri?) {
        if (uri == null) return
        linkedBackupFolder = SharedArchiveBackup.persistLinkedTreeUri(context, uri)
        backupFeedback = "Back-upmap gekoppeld. Gegevens controleren..."
        runBackupSyncAndRestore(showFeedback = true)
    }

    val linkBackupFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        handlePickedBackupTreeUri(uri)
    }

    val legacyFolderResult by MainActivity.folderPickerResults.collectAsState()
    LaunchedEffect(legacyFolderResult) {
        legacyFolderResult?.let { (_, uri) ->
            MainActivity.folderPickerResults.value = null
            handlePickedBackupTreeUri(uri)
        }
    }

    fun openBackupFolderPicker() {
        runCatching {
            // Launch met null zodat Android op elk toestel (ook zonder bestaande Documents/Daglog-map) de mapkiezer opent
            linkBackupFolderLauncher.launch(null)
        }.onFailure { firstErr ->
            runCatching {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    )
                }
                val activity = context as? Activity
                    ?: throw IllegalStateException("Geen actieve Activity")
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, MainActivity.REQ_PICK_BACKUP_TREE)
            }.onFailure { err ->
                val detail = (err.message ?: firstErr.message ?: err.javaClass.simpleName).take(80)
                backupFeedback = "Kon mapkiezer niet openen ($detail)."
                Toast.makeText(context, backupFeedback, Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshHeaderLocation()
        if (archive.loadQueue().size >= 2) {
            withContext(Dispatchers.IO) {
                runCatching { AudioMerger.compactQueue(archive) }
            }
        }
        runBackupSyncAndRestore(showFeedback = false)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val found = withContext(Dispatchers.IO) {
                AppUpdater.checkForUpdate(archive)
            }
            latestUpdate = found
            if (found != null && found.versionCode != dismissedUpdateCode) {
                availableUpdate = found
            } else if (found == null) {
                availableUpdate = null
            }
            kotlinx.coroutines.delay(60_000L)
        }
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab != 0) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(60_000L)
            if (LocationHelper.hasLocationPermission(context)) {
                refreshHeaderLocation()
            }
        }
    }

    LaunchedEffect(lastEvent) {
        segments = archive.loadSegments()
        speakers = archive.loadSpeakers()
        lastBackupLabel = SharedArchiveBackup.getLastSyncLabel(context)
    }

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

    fun playEntry(entry: TranscriptEntry) {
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
        appScope.launch {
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

    LaunchedEffect(activePlayback?.entry?.id, activePlayback?.isPlaying) {
        while (true) {
            val cur = activePlayback ?: break
            if (!cur.isPlaying) break
            val mp = mediaPlayer ?: break
            if (!isScrubbingAudio) {
                val pos = runCatching {
                    if (mp.isPlaying) mp.currentPosition else cur.currentPosMs
                }.getOrDefault(cur.currentPosMs)
                if (pos >= cur.rangeEndMs + 150) {
                    runCatching {
                        if (mp.isPlaying) mp.pause()
                    }
                    activePlayback = cur.copy(
                        isPlaying = false,
                        currentPosMs = cur.rangeEndMs
                    )
                    break
                } else {
                    activePlayback = cur.copy(
                        currentPosMs = pos.coerceIn(cur.rangeStartMs, cur.rangeEndMs)
                    )
                }
            }
            delay(90L)
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopPlayback() }
    }

    fun startRecordingServiceSafely() {
        RecordingForegroundService.setStatus("Opname starten...")
        runCatching {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }.onFailure { err ->
            val msg = "Kon opname niet starten: ${(err.javaClass.simpleName + ": " + (err.message ?: "Android-limiet")).take(90)}"
            RecordingForegroundService.setStatus(msg)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val hasMic = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            refreshHeaderLocation()
            startRecordingServiceSafely()
        } else {
            RecordingForegroundService.setStatus("Microfoontoestemming is geweigerd. Sta deze toe in Instellingen.")
            showMicPermissionDialog = true
        }
    }

    fun requestStart() {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val hasLocation = LocationHelper.hasLocationPermission(context)
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        val hasCallLog = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG
        ) == PackageManager.PERMISSION_GRANTED
        val needsPhonePrompt = (!hasPhoneState || !hasCallLog) && !archive.askedPhoneOnce

        if (hasMic && (hasLocation || archive.askedLocationOnce) && !needsPhonePrompt) {
            startRecordingServiceSafely()
            return
        }

        val perms = mutableListOf<String>()
        if (!hasMic) perms.add(Manifest.permission.RECORD_AUDIO)
        if (!hasLocation && !archive.askedLocationOnce) {
            perms.add(Manifest.permission.ACCESS_COARSE_LOCATION)
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (needsPhonePrompt) {
            if (!hasPhoneState) perms.add(Manifest.permission.READ_PHONE_STATE)
            if (!hasCallLog) perms.add(Manifest.permission.READ_CALL_LOG)
        }
        if (!hasMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startRecordingServiceSafely()
        } else {
            if (!hasLocation) archive.askedLocationOnce = true
            if (needsPhonePrompt) archive.askedPhoneOnce = true
            RecordingForegroundService.setStatus(
                when {
                    !hasMic -> "Microfoontoestemming vragen..."
                    !hasLocation && !archive.askedLocationOnce -> "Locatietoestemming vragen..."
                    needsPhonePrompt -> "Telefoontoestemming vragen..."
                    else -> "Locatietoestemming vragen..."
                }
            )
            val launched = runCatching {
                permissionLauncher.launch(missing.toTypedArray())
                true
            }.getOrDefault(false)
            if (!launched) {
                if (hasMic) {
                    startRecordingServiceSafely()
                } else {
                    showMicPermissionDialog = true
                }
            }
        }
    }

    fun sendServiceAction(action: String) {
        runCatching {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }
    }

    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = AccentBlue,
        selectedTextColor = AccentBlue,
        indicatorColor = AccentBlue.copy(alpha = 0.22f),
        unselectedIconColor = MutedZinc,
        unselectedTextColor = MutedZinc
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgCanvas)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x2E0A84FF), Color.Transparent),
                        center = Offset(220f, 180f),
                        radius = 780f
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x1C5E5CE6), Color.Transparent),
                        center = Offset(920f, 1700f),
                        radius = 860f
                    )
                )
        )
    if (isDecoyMode && !isLocked) {
        DecoyScreen(
            onLock = {
                isLocked = true
                isDecoyMode = false
            }
        )
    } else {
    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                activePlayback?.let { pb ->
                    AudioPlaybackBar(
                        playback = pb,
                        isScrubbing = isScrubbingAudio,
                        scrubTargetPosMs = scrubTargetPosMs,
                        onTogglePlayPause = { togglePlaybackPause() },
                        onScrubChange = { relMs ->
                            isScrubbingAudio = true
                            scrubTargetPosMs = (pb.rangeStartMs + relMs.toInt()).coerceIn(pb.rangeStartMs, pb.rangeEndMs)
                        },
                        onScrubFinished = {
                            val target = scrubTargetPosMs
                            isScrubbingAudio = false
                            seekPlaybackTo(target)
                        },
                        onClose = { stopPlayback() }
                    )
                }
                Surface(
                    color = Color(0xD81C1C1E),
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    border = BorderStroke(1.dp, GlassBorder)
                ) {
                    NavigationBar(containerColor = Color.Transparent) {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            colors = navColors,
                            icon = { Icon(Icons.Default.Mic, contentDescription = "Opnemen") },
                            label = { Text("Opnemen") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = {
                                segments = archive.loadSegments()
                                speakers = archive.loadSpeakers()
                                selectedTab = 1
                            },
                            colors = navColors,
                            icon = { Icon(Icons.Default.FormatListBulleted, contentDescription = "Tijdlijn") },
                            label = { Text("Tijdlijn") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = {
                                segments = archive.loadSegments()
                                speakers = archive.loadSpeakers()
                                selectedTab = 2
                            },
                            colors = navColors,
                            icon = { Icon(Icons.Default.People, contentDescription = "Sprekers") },
                            label = { Text("Sprekers") }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectedTab == 0) {
                    val headerLoc = snapshot.activeLocationLabel.ifBlank { currentLocationLabel }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { refreshHeaderLocation() }
                            .padding(vertical = 4.dp, horizontal = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = "Huidige locatie",
                            tint = AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = headerLoc.ifBlank {
                                if (loadingLocation) "Locatie ophalen..." else "Locatie onbekend"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkLight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_daglog_logo),
                            contentDescription = "Mike Drop logo",
                            modifier = Modifier.size(36.dp)
                        )
                        Column {
                            Text(
                                text = "Mike Drop",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkLight
                            )
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = MutedZinc
                            )
                        }
                    }
                }
                IconButton(onClick = {
                    if (pinEnabled) {
                        isLocked = true
                        isDecoyMode = false
                    } else {
                        pinModalMode = PinMode.SETUP
                    }
                }) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = if (pinEnabled) "Vergrendel app" else "Stel pincode in (6 cijfers)",
                        tint = MutedZinc
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))

            when (selectedTab) {
                0 -> RecordTab(
                    archive = archive,
                    snapshot = snapshot,
                    knownSpeakerCount = speakers.size,
                    onStart = { requestStart() },
                    onPause = { sendServiceAction(RecordingForegroundService.ACTION_PAUSE) },
                    onResume = { sendServiceAction(RecordingForegroundService.ACTION_RESUME) },
                    onStop = { sendServiceAction(RecordingForegroundService.ACTION_STOP) },
                    onFlushQueue = { sendServiceAction(RecordingForegroundService.ACTION_RETRY_FAILED) },
                    onCompactQueue = { sendServiceAction(RecordingForegroundService.ACTION_COMPACT_QUEUE) },
                    onTriggerQueue = { sendServiceAction(RecordingForegroundService.ACTION_FLUSH_QUEUE) },
                    onOpenFilesTab = { selectedTab = 3 }
                )

                1 -> TimelineTab(
                    segments = segments,
                    speakers = speakers,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    activePlaybackEntryId = activePlayback?.entry?.id,
                    isPlaybackPlaying = activePlayback?.isPlaying == true,
                    archive = archive,
                    linkedBackupFolder = linkedBackupFolder,
                    onLinkBackupFolder = { openBackupFolderPicker() },
                    onPlayEntry = { playEntry(it) },
                    loadingHourKey = loadingHourKey,
                    onPlayHourGroup = { playHourGroup(it) },
                    onRenameOrMergeSpeaker = { speakerId, newName ->
                        val msg = archive.renameOrMergeSpeaker(speakerId, newName)
                        speakers = archive.loadSpeakers()
                        segments = archive.loadSegments()
                        activePlayback?.let { pb ->
                            val updatedEntry = segments.find { it.id == pb.entry.id }
                            val updatedName = speakers.find { it.id == (updatedEntry?.speakerId ?: pb.entry.speakerId) }?.name
                            if (updatedName != null) {
                                activePlayback = pb.copy(
                                    entry = updatedEntry ?: pb.entry,
                                    speakerName = updatedName
                                )
                            }
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    },
                    onReassignSegmentSpeaker = { segmentId, targetName, explicitTargetId ->
                        val msg = archive.reassignSegmentSpeaker(segmentId, targetName, explicitTargetId)
                        speakers = archive.loadSpeakers()
                        segments = archive.loadSegments()
                        activePlayback?.let { pb ->
                            if (pb.entry.id == segmentId) {
                                val updatedEntry = segments.find { it.id == segmentId }
                                val updatedName = speakers.find { it.id == (updatedEntry?.speakerId ?: pb.entry.speakerId) }?.name
                                if (updatedName != null) {
                                    activePlayback = pb.copy(
                                        entry = updatedEntry ?: pb.entry,
                                        speakerName = updatedName
                                    )
                                }
                            }
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    },
                    onArchiveUpdated = {
                        speakers = archive.loadSpeakers()
                        segments = archive.loadSegments()
                    }
                )

                2 -> SpeakersTab(
                    archive = archive,
                    speakers = speakers,
                    segments = segments,
                    onRename = { id, newName ->
                        archive.renameOrMergeSpeaker(id, newName)
                        speakers = archive.loadSpeakers()
                        segments = archive.loadSegments()
                    },
                    onMerge = { sourceId, targetId ->
                        archive.mergeSpeakers(sourceId, targetId)
                        speakers = archive.loadSpeakers()
                        segments = archive.loadSegments()
                    },
                    onPickAvatar = { id, uri ->
                        appScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { archive.saveSpeakerAvatarFromUri(id, uri) }.getOrDefault(false)
                            }
                            if (ok) {
                                speakers = archive.loadSpeakers()
                                Toast.makeText(context, "Profielfoto opgeslagen", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Kon afbeelding niet opslaan", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onRemoveAvatar = { id ->
                        archive.removeSpeakerAvatar(id)
                        speakers = archive.loadSpeakers()
                    },
                    onUpdateInfoCard = { id, card ->
                        archive.updateSpeakerInfoCard(id, card)
                        speakers = archive.loadSpeakers()
                    }
                )

                3 -> FilesAndSettingsTab(
                    archive = archive,
                    lastExportedAudioPath = snapshot.lastExportedAudioPath,
                    queueCount = maxOf(snapshot.queueCount, archive.loadQueue().size),
                    onRetryFailedQueue = { sendServiceAction(RecordingForegroundService.ACTION_RETRY_FAILED) },
                    onCompactQueue = { sendServiceAction(RecordingForegroundService.ACTION_COMPACT_QUEUE) },
                    onClearQueue = { sendServiceAction(RecordingForegroundService.ACTION_CLEAR_QUEUE) },
                    onTriggerQueue = { sendServiceAction(RecordingForegroundService.ACTION_FLUSH_QUEUE) },
                    pinEnabled = pinEnabled,
                    biometricSupported = biometricSupported,
                    biometricEnabled = biometricEnabled,
                    onToggleBiometric = { enabled ->
                        biometricEnabled = enabled
                        PinStore.setBiometricEnabled(context, enabled)
                    },
                    onSetupPin = { pinModalMode = PinMode.SETUP },
                    onChangePin = { pinModalMode = PinMode.CHANGE },
                    onLockNow = {
                        isLocked = true
                        isDecoyMode = false
                    },
                    onRemovePin = {
                        PinStore.clearPin(context)
                        pinEnabled = false
                        biometricEnabled = true
                        isLocked = false
                        isDecoyMode = false
                    },
                    linkedBackupFolder = linkedBackupFolder,
                    lastBackupLabel = lastBackupLabel,
                    backupFeedback = backupFeedback,
                    syncingBackup = syncingBackup,
                    onLinkBackupFolder = { openBackupFolderPicker() },
                    onSyncBackupNow = {
                        backupFeedback = "Back-up synchroniseren..."
                        runBackupSyncAndRestore(showFeedback = true)
                    },
                    latestUpdate = latestUpdate,
                    onUpdateChanged = { info ->
                        latestUpdate = info
                        if (info == null) {
                            availableUpdate = null
                        }
                    },
                    loadingHourKey = loadingHourKey,
                    onPlayHourGroup = { playHourGroup(it) },
                    onBackToRecord = { selectedTab = 0 }
                )
            }
        }
    }
    }
    }

    if (isLocked && pinEnabled) {
        val activity = context as? FragmentActivity
        val canUseFingerprint = biometricSupported && biometricEnabled && activity != null
        PinLockScreen(
            mode = PinMode.UNLOCK,
            isRecordingActive = snapshot.runState == RecorderRunState.RECORDING,
            biometricAvailable = canUseFingerprint,
            onRequestBiometric = if (canUseFingerprint && activity != null) {
                {
                    BiometricHelper.promptUnlock(
                        activity = activity,
                        onSuccess = {
                            isLocked = false
                            isDecoyMode = false
                        },
                        onError = { /* gebruiker kan alsnog pincode invoeren */ }
                    )
                }
            } else null,
            onVerifyPin = { PinStore.verifyPin(context, it) },
            onSavePin = { PinStore.savePin(context, it) },
            onUnlocked = {
                isLocked = false
                isDecoyMode = false
            },
            onDecoyUnlocked = {
                isLocked = false
                isDecoyMode = true
            }
        )
    }

    pinModalMode?.let { mode ->
        PinLockScreen(
            mode = mode,
            isRecordingActive = snapshot.runState == RecorderRunState.RECORDING,
            onVerifyPin = { PinStore.verifyPin(context, it) },
            onSavePin = { PinStore.savePin(context, it) },
            onUnlocked = {
                pinEnabled = true
                pinModalMode = null
            },
            onCancel = { pinModalMode = null }
        )
    }

    availableUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = {
                if (!downloadingUpdate) {
                    dismissedUpdateCode = update.versionCode
                    availableUpdate = null
                }
            },
            containerColor = DialogSurface,
            shape = RoundedCornerShape(28.dp),
            title = {
                Text(
                    text = "Nieuwe update beschikbaar",
                    fontWeight = FontWeight.SemiBold,
                    color = InkLight
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (update.apkFileName.isNotBlank()) {
                            "${update.apkFileName} staat klaar om te downloaden van GitHub. Je gebruikt nu ${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})."
                        } else {
                            "Mike Drop ${update.versionName} (build #${update.versionCode}) staat klaar. Je gebruikt nu ${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})."
                        },
                        fontSize = 13.sp,
                        color = InkLight
                    )
                    if (update.notes.isNotBlank()) {
                        Text(update.notes, fontSize = 12.sp, color = MutedZinc)
                    }
                    if (downloadingUpdate) {
                        LinearProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = AccentBlue,
                            trackColor = TrackColor
                        )
                        Text(
                            text = "Downloaden... $downloadProgress%",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                    }
                    updateDialogError?.let { err ->
                        Text(err, fontSize = 12.sp, color = RecordRed)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !downloadingUpdate,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    onClick = {
                        downloadingUpdate = true
                        downloadProgress = 0
                        updateDialogError = null
                        appScope.launch {
                            try {
                                val apkFile = withContext(Dispatchers.IO) {
                                    AppUpdater.downloadApk(context, update.apkUrl, update.apkFileName) { pct ->
                                        mainHandler.post { downloadProgress = pct }
                                    }
                                }
                                downloadingUpdate = false
                                val err = AppUpdater.installApk(context, apkFile)
                                if (err != null) {
                                    updateDialogError = err
                                } else {
                                    availableUpdate = null
                                }
                            } catch (e: Exception) {
                                downloadingUpdate = false
                                updateDialogError = e.message ?: "Download mislukt."
                            }
                        }
                    }
                ) {
                    Text(if (downloadingUpdate) "Bezig..." else "Update installeren")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !downloadingUpdate,
                    onClick = {
                        dismissedUpdateCode = update.versionCode
                        availableUpdate = null
                    }
                ) {
                    Text("Later", color = MutedZinc)
                }
            }
        )
    }

    if (showMicPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showMicPermissionDialog = false },
            containerColor = DialogSurface,
            shape = RoundedCornerShape(28.dp),
            title = {
                Text(
                    text = "Microfoontoestemming nodig",
                    fontWeight = FontWeight.SemiBold,
                    color = InkLight
                )
            },
            text = {
                Text(
                    text = "Android blokkeert de microfoon voor Mike Drop. Tik op 'Open instellingen' en zet Microfoon op 'Toestaan bij gebruik van app'.",
                    fontSize = 13.sp,
                    color = MutedZinc
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    onClick = {
                        showMicPermissionDialog = false
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${context.packageName}")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(intent) }
                    }
                ) {
                    Text("Open instellingen")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMicPermissionDialog = false }) {
                    Text("Sluit", color = MutedZinc)
                }
            }
        )
    }
}

@SuppressLint("BatteryLife")
@Composable
private fun RecordTab(
    archive: LocalArchive,
    snapshot: ServiceSnapshot,
    knownSpeakerCount: Int,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onFlushQueue: () -> Unit,
    onCompactQueue: () -> Unit,
    onTriggerQueue: () -> Unit,
    onOpenFilesTab: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val pm = remember { context.getSystemService(PowerManager::class.java) }
    val ignoringBattery = remember(snapshot.runState) {
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    var chunkSeconds by remember { mutableIntStateOf(archive.chunkSeconds) }
    var micMode by remember { mutableStateOf(archive.micMode) }
    var languageHint by remember { mutableStateOf(archive.languageHint) }
    var liveSpeakerMode by remember { mutableStateOf(archive.liveSpeakerMode) }
    var showQuickSettings by remember { mutableStateOf(false) }
    var importingAudio by remember { mutableStateOf(false) }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    fun handlePickedAudioUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        importingAudio = true
        importFeedback = "Audio importeren..."
        scope.launch {
            var okCount = 0
            var errMsg: String? = null
            runCatching {
                withContext(Dispatchers.IO) {
                    for (uri in uris) {
                        val res = AudioMerger.importExternalAudioUri(context, archive, uri)
                        if (res.isSuccess) okCount++
                        else errMsg = res.exceptionOrNull()?.message
                    }
                }
            }.onFailure { err ->
                errMsg = err.message ?: "Importeren mislukt."
            }
            importingAudio = false
            if (okCount > 0) {
                importFeedback = "$okCount ${if (okCount == 1) "opname" else "opnames"} toegevoegd aan wachtrij."
                onTriggerQueue()
            } else if (errMsg != null) {
                importFeedback = errMsg
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        handlePickedAudioUris(uris)
    }

    val legacyAudioResult by MainActivity.audioPickerResults.collectAsState()
    LaunchedEffect(legacyAudioResult) {
        legacyAudioResult?.let { (_, uris) ->
            MainActivity.audioPickerResults.value = null
            handlePickedAudioUris(uris)
        }
    }

    fun launchAudioPicker() {
        runCatching {
            importLauncher.launch(arrayOf("audio/*"))
        }.onFailure { firstErr ->
            val activity = context as? Activity
            val openedDoc = runCatching {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                (activity ?: throw IllegalStateException("Geen Activity")).startActivityForResult(
                    intent,
                    MainActivity.REQ_PICK_AUDIO_FILES
                )
                true
            }.getOrDefault(false)
            if (!openedDoc) {
                runCatching {
                    val getContent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "audio/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    @Suppress("DEPRECATION")
                    (activity ?: throw IllegalStateException("Geen Activity")).startActivityForResult(
                        Intent.createChooser(getContent, "Kies audiobestand"),
                        MainActivity.REQ_PICK_AUDIO_FILES
                    )
                }.onFailure { err ->
                    val detail = (err.message ?: firstErr.message ?: err.javaClass.simpleName).take(80)
                    importFeedback = "Kon bestandskiezer niet openen ($detail)."
                    Toast.makeText(context, importFeedback, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = GlassStroke,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val statusIsError = snapshot.lastStatus.let {
                it.startsWith("Kon ") || it.startsWith("Geef ") || it.startsWith("Opnameservice fout") ||
                    it.contains("geweigerd", ignoreCase = true) || it.contains("geblokkeerd", ignoreCase = true)
            }
            if (statusIsError) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = RecordRed.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, RecordRed.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = snapshot.lastStatus,
                        fontSize = 12.sp,
                        color = InkLight,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            } else {
                Text(
                    text = snapshot.lastStatus,
                    fontSize = 13.sp,
                    color = MutedZinc
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = RecordingForegroundService.formatTimer(snapshot.elapsedSeconds),
                fontSize = 48.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = InkLight
            )
            if (snapshot.runState == RecorderRunState.IDLE) {
                Spacer(modifier = Modifier.height(6.dp))
                val chunkLabel = if (chunkSeconds >= 60) "${chunkSeconds / 60} min" else "${chunkSeconds}s"
                Text(
                    text = "Automatische blokken van $chunkLabel · per uur gebundeld",
                    fontSize = 12.sp,
                    color = MutedZinc
                )
            } else {
                Spacer(modifier = Modifier.height(6.dp))
                val remMin = snapshot.nextChunkRemainingSec / 60L
                val remSec = snapshot.nextChunkRemainingSec % 60L
                Text(
                    text = "Volgend blok over %02d:%02d".format(remMin, remSec),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = AccentBlue
                )
            }
            if (snapshot.currentHourKey.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Uurblok ${LocalArchive.formatHourRange(snapshot.currentHourKey)}",
                    fontSize = 12.sp,
                    color = MutedZinc
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = if (snapshot.activeMicIsHeadset) Icons.Default.Headset else Icons.Default.Mic,
                    contentDescription = null,
                    tint = if (snapshot.activeMicIsHeadset) Color(0xFF30D158) else MutedZinc,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (snapshot.activeMicIsHeadset) {
                        "Oortjes / headset: ${snapshot.activeMicLabel}"
                    } else {
                        "Microfoon: ${snapshot.activeMicLabel}"
                    },
                    fontSize = 11.sp,
                    color = MutedZinc
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
            AudioLevelWaveform(
                isRecording = snapshot.runState == RecorderRunState.RECORDING,
                level = snapshot.currentLevel,
                currentDb = snapshot.currentDb,
                peakDb = snapshot.peakDb,
                bars = snapshot.waveformBars
            )
            if (snapshot.runState == RecorderRunState.RECORDING) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceInset,
                    border = GlassStroke,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when {
                            knownSpeakerCount == 0 -> {
                                Text(
                                    text = "Live sprekerherkenning start zodra er sprekers in je lijst staan.",
                                    fontSize = 12.sp,
                                    color = MutedZinc
                                )
                            }
                            snapshot.activeSpeakerName.isNotBlank() -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(snapshot.activeSpeakerColorHex))
                                        )
                                        Text(
                                            text = "Aan het woord: ${snapshot.activeSpeakerName}",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = InkLight,
                                            maxLines = 1
                                        )
                                    }
                                    val badgeText = when {
                                        snapshot.isActiveSpeakerUnknown -> "Andere stem"
                                        snapshot.activeSpeakerConfidence.isNotBlank() -> "Live · ${snapshot.activeSpeakerConfidence}"
                                        else -> "Live"
                                    }
                                    Text(
                                        text = badgeText,
                                        fontSize = 11.sp,
                                        color = MutedZinc
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = "Luisteren naar bekende sprekers (wisselt live)...",
                                    fontSize = 12.sp,
                                    color = MutedZinc
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (snapshot.runState == RecorderRunState.IDLE) {
                    Surface(
                        onClick = onStart,
                        shape = CircleShape,
                        color = RecordRed,
                        border = BorderStroke(3.dp, RecordRed.copy(alpha = 0.28f)),
                        modifier = Modifier.size(88.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Start opname",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(SurfaceInset)
                            .border(1.dp, GlassBorder, CircleShape)
                            .clickable {
                                if (snapshot.runState == RecorderRunState.RECORDING) onPause() else onResume()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (snapshot.runState == RecorderRunState.RECORDING) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Pauzeer of hervat",
                            tint = InkLight
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .clip(CircleShape)
                            .border(3.dp, InkLight.copy(alpha = 0.22f), CircleShape)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(InkLight)
                            .clickable { onStop() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Stop opname",
                            tint = BgCanvas,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
            }

            if (snapshot.queueCount > 0) {
                val queuedJobs = remember(snapshot.queueCount, snapshot.lastStatus) { archive.loadQueue() }
                val hasFailed = queuedJobs.any { it.attempts > 0 || it.lastError.isNotBlank() }
                val actionLabel = if (hasFailed) {
                    "Mislukte opnieuw proberen (${snapshot.queueCount})"
                } else {
                    "Wachtrij verwerken (${snapshot.queueCount})"
                }
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onFlushQueue,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                ) {
                    Text(actionLabel)
                }
            }
        }
    }

    // Rij met Upload audio + Instellingen knoppen
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            onClick = {
                if (!importingAudio) {
                    launchAudioPicker()
                }
            },
            shape = RoundedCornerShape(18.dp),
            color = SurfaceCard,
            border = GlassStroke,
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.UploadFile,
                    contentDescription = "Upload audio",
                    tint = InkLight,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (importingAudio) "Importeren..." else "Upload audio",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkLight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Surface(
            onClick = { showQuickSettings = !showQuickSettings },
            shape = RoundedCornerShape(18.dp),
            color = if (showQuickSettings) AccentBlue.copy(alpha = 0.22f) else SurfaceCard,
            border = if (showQuickSettings) BorderStroke(1.dp, AccentBlue.copy(alpha = 0.55f)) else GlassStroke,
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = "Instellingen",
                    tint = if (showQuickSettings) AccentBlue else InkLight,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Instellingen",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (showQuickSettings) AccentBlue else InkLight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = if (showQuickSettings) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = if (showQuickSettings) AccentBlue else MutedZinc,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    importFeedback?.let { feedback ->
        Text(
            text = feedback,
            fontSize = 12.sp,
            color = MutedZinc,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }

    if (showQuickSettings) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
            border = GlassStroke,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Button(
                    onClick = {
                        showQuickSettings = false
                        onOpenFilesTab()
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Bestanden, back-up & instellingen", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Bloklengte per transcriptie",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = InkLight
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceInset,
                        border = GlassStroke,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = AccentBlue,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Vast ingesteld op 15 minuten · wachtrij bundelt automatisch",
                                fontSize = 12.sp,
                                color = MutedZinc
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Microfoon & oortjes",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = InkLight
                    )
                    Text(
                        text = "Auto kiest de beste mic. Combi (experimenteel) probeert telefoon + headset tegelijk te mixen en valt automatisch terug op 1 mic als Android dit blokkeert.",
                        fontSize = 11.sp,
                        color = MutedZinc
                    )
                    val micOptions = listOf("auto", "headset", "builtin", "dual")
                    val normalizedMicMode = if (micMode == "device") "builtin" else micMode
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        micOptions.forEach { id ->
                            val selected = normalizedMicMode == id
                            Surface(
                                onClick = {
                                    micMode = id
                                    archive.micMode = id
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) AccentBlue else SurfaceInset,
                                border = if (selected) null else GlassStroke,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (id) {
                                        "auto" -> Text(
                                            text = "Auto",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (selected) Color.White else MutedZinc
                                        )
                                        "headset" -> Icon(
                                            imageVector = Icons.Default.Headset,
                                            contentDescription = "Oortjes",
                                            tint = if (selected) Color.White else MutedZinc,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        "builtin" -> Icon(
                                            imageVector = Icons.Default.Smartphone,
                                            contentDescription = "Telefoon",
                                            tint = if (selected) Color.White else MutedZinc,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        else -> Text(
                                            text = "Combi",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (selected) Color.White else MutedZinc
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Taal",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = InkLight
                    )
                    val langOptions = listOf("nl" to "Nederlands", "en" to "Engels", "auto" to "Auto")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        langOptions.forEach { (code, label) ->
                            val selected = languageHint == code
                            Surface(
                                onClick = {
                                    languageHint = code
                                    archive.languageHint = code
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) AccentBlue else SurfaceInset,
                                border = if (selected) null else GlassStroke,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (selected) Color.White else MutedZinc
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Snelle sprekermodus",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = InkLight
                        )
                        Text(
                            text = "Beperkt blokken tot maximaal 5 min",
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                    }
                    Switch(
                        checked = liveSpeakerMode,
                        onCheckedChange = {
                            liveSpeakerMode = it
                            archive.liveSpeakerMode = it
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = AccentBlue
                        )
                    )
                }
            }
        }
    }

    if (!ignoringBattery) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
            border = GlassStroke,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.BatteryChargingFull, contentDescription = null, tint = AccentBlue)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Nodig voor broekzak-opnames",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Zet batterijbesparing uit voor Mike Drop zodat Android de microfoon de hele dag door laat lopen met een vergrendeld scherm.",
                    fontSize = 13.sp,
                    color = MutedZinc
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                ) {
                    Text("Batterijbesparing uitschakelen")
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun AudioLevelWaveform(
    isRecording: Boolean,
    level: Float,
    currentDb: Int,
    peakDb: Int,
    bars: List<Float>
) {
    val quietGray = Color(0x47FFFFFF)
    val softBlue = Color(0xFF5AC8FA)
    val loudRed = RecordRed

    val levelLabel = when {
        !isRecording -> "Geen microfoon actief"
        level < 0.08f -> "Stil"
        level < 0.30f -> "Zacht geluid"
        level < 0.65f -> "Normaal geluid"
        else -> "Hard geluid"
    }
    val levelColor = when {
        !isRecording -> MutedZinc
        level < 0.08f -> MutedZinc
        level < 0.30f -> softBlue
        level < 0.65f -> AccentBlue
        else -> loudRed
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(SurfaceInset)
                .border(1.dp, GlassBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            bars.forEach { value ->
                val clamped = if (isRecording) value.coerceIn(0.08f, 1f) else 0.08f
                val barColor = when {
                    !isRecording -> TrackColor
                    clamped < 0.12f -> quietGray
                    clamped < 0.35f -> softBlue
                    clamped < 0.68f -> AccentBlue
                    else -> loudRed
                }
                val barHeightDp = (4f + clamped * 32f).dp
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(barHeightDp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(barColor)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(levelColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = levelLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = levelColor
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isRecording) "~$currentDb dB" else "-- dB",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkLight
                )
                if (peakDb > 0) {
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "(piek ~$peakDb)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MutedZinc
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(TrackColor)
                ) {
                    val fillWidth = (if (isRecording) level.coerceIn(0f, 1f) else 0f) * 64f
                    Box(
                        modifier = Modifier
                            .width(fillWidth.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(levelColor)
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterTabButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) AccentBlue else SurfaceCard,
        border = if (selected) null else GlassStroke,
        modifier = Modifier.height(36.dp)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = if (selected) Color.White else InkLight,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun TimelineTab(
    segments: List<TranscriptEntry>,
    speakers: List<SpeakerInfo>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    activePlaybackEntryId: String?,
    isPlaybackPlaying: Boolean,
    archive: LocalArchive,
    linkedBackupFolder: String,
    onLinkBackupFolder: () -> Unit,
    onPlayEntry: (TranscriptEntry) -> Unit,
    loadingHourKey: String?,
    onPlayHourGroup: (RawAudioHourGroup) -> Unit,
    onRenameOrMergeSpeaker: (speakerId: String, newName: String) -> Unit,
    onReassignSegmentSpeaker: (segmentId: String, targetName: String, explicitTargetId: String?) -> Unit,
    onArchiveUpdated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speakerMap = remember(speakers) { speakers.associateBy { it.id } }
    var editingSpeakerEntry by remember { mutableStateOf<TranscriptEntry?>(null) }
    var editingNoteEntry by remember { mutableStateOf<TranscriptEntry?>(null) }
    var showAuditDialog by remember { mutableStateOf(false) }
    var auditBusy by remember { mutableStateOf(false) }
    var auditProgressText by remember { mutableStateOf("") }
    var auditProgressFraction by remember { mutableStateOf<Float?>(null) }
    var auditError by remember { mutableStateOf<String?>(null) }
    var auditSummary by remember { mutableStateOf("") }
    var auditSuggestions by remember { mutableStateOf<List<SpeakerAuditSuggestion>>(emptyList()) }
    var selectedSuggestionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var auditDoneMessage by remember { mutableStateOf<String?>(null) }
    var sourceFilter by remember { mutableStateOf("all") }
    val sourceFilteredSegments = remember(segments, sourceFilter) {
        when (sourceFilter) {
            "live" -> segments.filter { it.source != "upload" }
            "upload" -> segments.filter { it.source == "upload" }
            else -> segments
        }
    }
    val filtered = remember(sourceFilteredSegments, searchQuery, speakerMap, speakers) {
        val terms = extractSearchTerms(searchQuery)
        if (terms.isEmpty()) sourceFilteredSegments
        else {
            val knownSpeakerNames = speakers.map { normalizeSearchText(it.name).trim() }
                .filter { it.isNotBlank() }
                .toSet()
            val speakerTerms = mutableListOf<String>()
            val otherTerms = mutableListOf<String>()
            for (term in terms) {
                val norm = normalizeSearchText(term)
                if (norm in knownSpeakerNames || norm == "ik") {
                    speakerTerms.add(term)
                } else {
                    otherTerms.add(term)
                }
            }
            val useSpeakerOr = speakerTerms.size >= 2
            val requiredOther = if (otherTerms.size > 1) {
                otherTerms.filterNot { normalizeSearchText(it) in OPTIONAL_COMPANY_SUFFIXES }
                    .ifEmpty { otherTerms }
            } else {
                otherTerms
            }

            segments.filter { entry ->
                val spName = speakerMap[entry.speakerId]?.name ?: entry.speakerId
                val callMeta = if (entry.entryType == "call") {
                    val dirLabel = when (entry.callDirection) {
                        "incoming" -> "inkomend telefoongesprek van"
                        "outgoing" -> "uitgaand telefoongesprek naar"
                        "missed" -> "gemist telefoongesprek van"
                        else -> "telefoongesprek"
                    }
                    "$dirLabel ${entry.phoneNumber}"
                } else {
                    ""
                }
                val rawHaystack = "${entry.text} $spName ${entry.topic} ${entry.locationLabel} $callMeta ${entry.notes}"
                val normHaystack = normalizeSearchText(rawHaystack)
                val compactHaystack = compactSearchText(rawHaystack)
                val words = normHaystack.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }

                if (useSpeakerOr) {
                    val normSp = normalizeSearchText(spName)
                    val speakerMatched = speakerTerms.any { st ->
                        val nst = normalizeSearchText(st)
                        normSp.contains(nst) || termMatches(st, normHaystack, compactHaystack, words)
                    }
                    speakerMatched && requiredOther.all { termMatches(it, normHaystack, compactHaystack, words) }
                } else {
                    (speakerTerms + requiredOther).all { termMatches(it, normHaystack, compactHaystack, words) }
                }
            }
        }
    }

    var rawHourGroups by remember { mutableStateOf<List<RawAudioHourGroup>>(emptyList()) }
    LaunchedEffect(segments) {
        rawHourGroups = withContext(Dispatchers.IO) { archive.listRawAudioHours() }
    }
    val rawHourByKey = remember(rawHourGroups) { rawHourGroups.associateBy { it.hourKey } }

    val groupedByHour = remember(filtered) {
        val hourChronoComparator = Comparator<String> { a, b ->
            val dateA = a.substringBefore("T")
            val dateB = b.substringBefore("T")
            val dateCmp = dateB.compareTo(dateA) // nieuwste dag bovenaan
            if (dateCmp != 0) dateCmp else b.compareTo(a) // binnen elke dag aflopend op uur (nieuwste uur bovenaan)
        }
        filtered
            .groupBy { LocalArchive.canonicalHourKey(it) }
            .toSortedMap(hourChronoComparator)
            .mapValues { (_, items) ->
                items.sortedWith(LocalArchive.segmentChronologicalComparator).reversed()
            }
    }

    val playableClipNames = remember(filtered) {
        filtered
            .filter { it.entryType != "call" && it.clipFileName.isNotBlank() && archive.hasPlayableAudio(it.clipFileName) }
            .sortedWith(LocalArchive.segmentChronologicalComparator)
            .reversed()
            .map { it.clipFileName }
            .distinct()
    }
    val transcriptEntries = remember(filtered) {
        filtered.filter { it.entryType != "call" }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterTabButton(
            text = "Alle Tijdlijn",
            selected = sourceFilter == "all",
            onClick = { sourceFilter = "all" }
        )
        FilterTabButton(
            text = "Live Opnames",
            selected = sourceFilter == "live",
            onClick = { sourceFilter = "live" }
        )
        FilterTabButton(
            text = "Geïmporteerde Bestanden",
            selected = sourceFilter == "upload",
            onClick = { sourceFilter = "upload" }
        )
    }
    Spacer(modifier = Modifier.height(8.dp))

    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Zoek op tekst, spreker of locatie (bv. aandelen, dorpsplein, brecht)...", color = MutedZinc) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AccentBlue,
            unfocusedBorderColor = GlassBorder,
            focusedContainerColor = SurfaceCard,
            unfocusedContainerColor = SurfaceCard,
            focusedTextColor = InkLight,
            unfocusedTextColor = InkLight,
            cursorColor = AccentBlue
        )
    )
    if (transcriptEntries.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        Surface(
            onClick = {
                auditError = null
                auditDoneMessage = null
                showAuditDialog = true
            },
            shape = RoundedCornerShape(14.dp),
            color = SurfaceCard,
            border = GlassStroke,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.People,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = "Controleer sprekers in tijdlijn",
                            color = InkLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (playableClipNames.isNotEmpty()) {
                                "${transcriptEntries.size} regels · ${playableClipNames.size} audio-opnames beschikbaar"
                            } else {
                                "${transcriptEntries.size} regels controleren op fouten"
                            },
                            color = MutedZinc,
                            fontSize = 10.sp
                        )
                    }
                }
                Text(
                    text = "Scan",
                    color = AccentBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(12.dp))

    if (groupedByHour.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 24.dp)
            ) {
                Text(
                    text = if (segments.isEmpty()) "Nog geen opnames uitgeschreven" else "Geen resultaten gevonden",
                    color = MutedZinc,
                    fontSize = 14.sp
                )
                if (segments.isEmpty() && linkedBackupFolder.isBlank()) {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        border = GlassStroke,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Eerdere back-up terugzetten?",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = InkLight
                            )
                            Text(
                                text = "Kies één keer je Daglog-map om scripten en tijdlijn automatisch terug te laden.",
                                fontSize = 12.sp,
                                color = MutedZinc
                            )
                            Button(
                                onClick = onLinkBackupFolder,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentBlue,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Koppel & herstel")
                            }
                        }
                    }
                }
            }
        }
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        groupedByHour.forEach { (hourKey, entries) ->
            item(key = "hdr-$hourKey") {
                val rawHour = rawHourByKey[hourKey]
                val isHourBusy = loadingHourKey == hourKey
                val isHourPlaying = activePlaybackEntryId == "hour-$hourKey" && isPlaybackPlaying
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${hourKey.substringBefore("T")} · ${LocalArchive.formatHourRange(hourKey)} (${entries.size})",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = MutedZinc,
                        modifier = Modifier.weight(1f)
                    )
                    if (rawHour != null) {
                        Surface(
                            onClick = { if (!isHourBusy) onPlayHourGroup(rawHour) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isHourPlaying) AccentBlue else AccentBlue.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHourPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "Beluister volledig uur",
                                    tint = if (isHourPlaying) Color.White else AccentBlue,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (isHourBusy) "Laden..." else "Heel uur",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isHourPlaying) Color.White else InkLight
                                )
                            }
                        }
                    }
                }
            }
            itemsIndexed(entries, key = { idx, item -> "${hourKey}_${idx}_${item.id}" }) { _, entry ->
                val sp = speakerMap[entry.speakerId]
                val hasAudio = archive.hasPlayableAudio(entry.clipFileName)
                val isCurrentAudio = activePlaybackEntryId == entry.id
                val isPlaying = isCurrentAudio && isPlaybackPlaying

                SwipeableTimelineItemWrapper(
                    itemId = entry.id,
                    isBlurred = entry.isBlurred,
                    onDelete = { delId ->
                        val updated = segments.filter { it.id != delId }
                        archive.saveSegments(updated)
                        segments = updated
                    }
                ) { currentlyBlurred ->
                    TimelineFlipCard(
                        entry = entry.copy(text = if (currentlyBlurred) "••••••••••••••••••••••••" else entry.text),
                        speaker = sp,
                        avatarFile = sp?.let { archive.getAvatarFile(it.avatarFileName) },
                        searchQuery = searchQuery,
                        hasAudio = hasAudio,
                        isCurrentAudio = isCurrentAudio,
                        isPlaying = isPlaying,
                        onPlayEntry = { onPlayEntry(entry) },
                        onEditSpeaker = { editingSpeakerEntry = entry },
                        onEditNote = { editingNoteEntry = entry },
                        onToggleBlur = {
                            archive.updateSegmentBlur(entry.id, !entry.isBlurred)
                            segments = archive.loadSegments()
                        }
                    )
                }
            }
        }
    }

    editingSpeakerEntry?.let { targetEntry ->
        val currentSpeaker = speakerMap[targetEntry.speakerId]
        val currentName = currentSpeaker?.name ?: targetEntry.speakerId
        val speakerSegmentCount = remember(segments, targetEntry.speakerId) {
            segments.count { it.speakerId == targetEntry.speakerId }
        }
        val otherSpeakers = remember(speakers, targetEntry.speakerId) {
            speakers.filter { it.id != targetEntry.speakerId }
        }
        var draftName by remember(targetEntry.id, currentName) { mutableStateOf(currentName) }
        var selectedExistingId by remember(targetEntry.id) { mutableStateOf<String?>(null) }
        var applyToAll by remember(targetEntry.id) { mutableStateOf(true) }

        val trimmedDraft = draftName.trim()
        val matchedOther = otherSpeakers.find {
            (selectedExistingId != null && it.id == selectedExistingId && it.name.equals(trimmedDraft, ignoreCase = true)) ||
                it.name.equals(trimmedDraft, ignoreCase = true)
        }

        AlertDialog(
            onDismissRequest = { editingSpeakerEntry = null },
            containerColor = DialogSurface,
            shape = RoundedCornerShape(26.dp),
            title = {
                Text(
                    text = "Spreker aanpassen",
                    fontWeight = FontWeight.SemiBold,
                    color = InkLight
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Huidige spreker: $currentName ($speakerSegmentCount ${if (speakerSegmentCount == 1) "fragment" else "fragmenten"})",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )

                    OutlinedTextField(
                        value = draftName,
                        onValueChange = {
                            draftName = it
                            selectedExistingId = null
                        },
                        singleLine = true,
                        label = { Text("Naam van spreker") },
                        placeholder = { Text("bv. Stijn, Brecht...", color = MutedZinc) },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = GlassBorder,
                            focusedContainerColor = SurfaceInset,
                            unfocusedContainerColor = SurfaceInset,
                            focusedTextColor = InkLight,
                            unfocusedTextColor = InkLight,
                            cursorColor = AccentBlue
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (otherSpeakers.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Of kies een bekende spreker:",
                                fontSize = 11.sp,
                                color = MutedZinc
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                otherSpeakers.forEach { sp ->
                                    val isChosen = matchedOther?.id == sp.id
                                    Surface(
                                        onClick = {
                                            draftName = sp.name
                                            selectedExistingId = sp.id
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isChosen) AccentBlue else SurfaceInset,
                                        border = if (isChosen) null else GlassStroke
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isChosen) Color.White else Color(sp.colorHex))
                                            )
                                            Text(
                                                text = sp.name,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (isChosen) Color.White else InkLight
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Wat moet Mike Drop aanpassen?",
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = { applyToAll = true },
                                shape = RoundedCornerShape(12.dp),
                                color = if (applyToAll) AccentBlue else SurfaceInset,
                                border = if (applyToAll) null else GlassStroke,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
                                ) {
                                    Text(
                                        text = "Alles van spreker",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (applyToAll) Color.White else InkLight,
                                        maxLines = 1
                                    )
                                }
                            }
                            Surface(
                                onClick = { applyToAll = false },
                                shape = RoundedCornerShape(12.dp),
                                color = if (!applyToAll) AccentBlue else SurfaceInset,
                                border = if (!applyToAll) null else GlassStroke,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
                                ) {
                                    Text(
                                        text = "Alleen dit blok",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (!applyToAll) Color.White else InkLight,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        val hintText = when {
                            trimmedDraft.isEmpty() -> "Vul een naam in om op te slaan."
                            applyToAll && matchedOther != null ->
                                "Voegt alle $speakerSegmentCount fragmenten van '$currentName' samen met bestaande spreker '${matchedOther.name}' (incl. scripten & herkenning)."
                            applyToAll ->
                                "Past alle $speakerSegmentCount fragmenten van '$currentName', de scripten én toekomstige herkenning aan naar '$trimmedDraft'."
                            matchedOther != null ->
                                "Koppelt alleen dit fragment aan bestaande spreker '${matchedOther.name}'."
                            else ->
                                "Koppelt alleen dit fragment aan '$trimmedDraft'."
                        }
                        Text(
                            text = hintText,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = trimmedDraft.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    onClick = {
                        if (applyToAll) {
                            onRenameOrMergeSpeaker(targetEntry.speakerId, trimmedDraft)
                        } else {
                            onReassignSegmentSpeaker(targetEntry.id, trimmedDraft, matchedOther?.id)
                        }
                        editingSpeakerEntry = null
                    }
                ) {
                    Text("Opslaan")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSpeakerEntry = null }) {
                    Text("Annuleer", color = MutedZinc)
                }
            }
        )
    }

    editingNoteEntry?.let { target ->
        var noteDraft by remember(target.id) { mutableStateOf(target.notes) }
        AlertDialog(
            onDismissRequest = { editingNoteEntry = null },
            title = { Text("Notitie bij gesprekskaart", color = InkLight, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Schrijf of bewerk een persoonlijke notitie voor dit gesprek:", fontSize = 12.sp, color = MutedZinc)
                    OutlinedTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it },
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        placeholder = { Text("Bijv. Belangrijke afspraak / terugbellen...", color = MutedZinc) },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = GlassBorder,
                            focusedContainerColor = SurfaceInset,
                            unfocusedContainerColor = SurfaceInset,
                            focusedTextColor = InkLight,
                            unfocusedTextColor = InkLight
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    onClick = {
                        archive.updateSegmentNotes(target.id, noteDraft)
                        onArchiveUpdated()
                        editingNoteEntry = null
                    }
                ) {
                    Text("Opslaan")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteEntry = null }) {
                    Text("Annuleer", color = MutedZinc)
                }
            }
        )
    }

    if (showAuditDialog) {
        val entryById = remember(segments) { segments.associateBy { it.id } }

        fun runTextAudit() {
            val serverUrl = archive.serverUrl.trim()
            if (serverUrl.isBlank()) {
                auditError = "Stel eerst je Server-URL in bij Instellingen."
                return
            }
            val targets = transcriptEntries
                .sortedWith(LocalArchive.segmentChronologicalComparator)
                .takeLast(240)
            if (targets.isEmpty()) {
                auditError = "Geen tekstfragmenten gevonden om te controleren."
                return
            }
            auditBusy = true
            auditError = null
            auditDoneMessage = null
            auditSummary = ""
            auditSuggestions = emptyList()
            selectedSuggestionIds = emptySet()
            auditProgressFraction = null
            auditProgressText = "Tijdlijn controleren op foute sprekers..."

            scope.launch {
                try {
                    val batches = targets.chunked(120)
                    val allSuggestions = mutableListOf<SpeakerAuditSuggestion>()
                    var lastSummary = ""
                    val currentSpeakers = withContext(Dispatchers.IO) { archive.loadSpeakers() }

                    batches.forEachIndexed { idx, batch ->
                        auditProgressText = if (batches.size > 1) {
                            "Deel ${idx + 1} van ${batches.size} controleren (${batch.size} regels)..."
                        } else {
                            "${batch.size} tijdlijnregels controleren..."
                        }
                        auditProgressFraction = (idx.toFloat()) / batches.size.toFloat()
                        val res = withContext(Dispatchers.IO) {
                            DaglogApiClient.auditTimelineSpeakers(
                                serverUrl = serverUrl,
                                entries = batch,
                                knownSpeakers = currentSpeakers
                            )
                        }
                        allSuggestions.addAll(res.suggestions)
                        if (res.summary.isNotBlank()) lastSummary = res.summary
                    }

                    val deduped = allSuggestions.distinctBy { it.segmentId }
                    auditSuggestions = deduped
                    selectedSuggestionIds = deduped.map { it.segmentId }.toSet()
                    auditSummary = if (deduped.isEmpty()) {
                        lastSummary.ifBlank { "Geen duidelijke sprekerfouten gevonden in de gecontroleerde fragmenten." }
                    } else {
                        "${deduped.size} mogelijke aanpassing${if (deduped.size == 1) "" else "en"} gevonden. Vink aan wat je wilt toepassen."
                    }
                    auditProgressFraction = 1f
                } catch (e: Throwable) {
                    auditError = e.message ?: "Kon sprekers niet controleren."
                } finally {
                    auditBusy = false
                    auditProgressText = ""
                    auditProgressFraction = null
                }
            }
        }

        fun runAudioRediarize(clipLimit: Int) {
            val serverUrl = archive.serverUrl.trim()
            if (serverUrl.isBlank()) {
                auditError = "Stel eerst je Server-URL in bij Instellingen."
                return
            }
            val clipsToRun = playableClipNames.take(clipLimit)
            if (clipsToRun.isEmpty()) {
                auditError = "Geen opgeslagen audiobestanden gevonden bij deze tijdlijn."
                return
            }
            auditBusy = true
            auditError = null
            auditDoneMessage = null
            auditSummary = ""
            auditSuggestions = emptyList()
            selectedSuggestionIds = emptySet()

            scope.launch {
                var succeeded = 0
                var totalReplaced = 0
                var lastErr: String? = null
                try {
                    clipsToRun.forEachIndexed { idx, clipName ->
                        auditProgressText = "Audio ${idx + 1} van ${clipsToRun.size} opnieuw beluisteren..."
                        auditProgressFraction = idx.toFloat() / clipsToRun.size.toFloat()
                        try {
                            val file = archive.getAudioFile(clipName)
                            if (!file.exists() || file.length() < 1_000L) return@forEachIndexed
                            val durationSec = withContext(Dispatchers.IO) {
                                runCatching {
                                    val retriever = MediaMetadataRetriever()
                                    try {
                                        retriever.setDataSource(file.absolutePath)
                                        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                                        (durMs / 1000.0).coerceAtLeast(1.0)
                                    } finally {
                                        runCatching { retriever.release() }
                                    }
                                }.getOrDefault(60.0)
                            }
                            val currentSpeakers = withContext(Dispatchers.IO) { archive.loadSpeakers() }
                            val result = withContext(Dispatchers.IO) {
                                DaglogApiClient.transcribeClip(
                                    serverUrl = serverUrl,
                                    audioFile = file,
                                    durationSec = durationSec,
                                    knownSpeakers = currentSpeakers,
                                    languageHint = archive.languageHint
                                )
                            }
                            if (result.isSpeechDetected && result.segments.isNotEmpty()) {
                                val written = withContext(Dispatchers.IO) {
                                    archive.replaceClipTranscript(clipName, result)
                                }
                                if (written > 0) {
                                    succeeded++
                                    totalReplaced += written
                                    onArchiveUpdated()
                                }
                            }
                        } catch (clipErr: Throwable) {
                            lastErr = clipErr.message ?: clipErr.javaClass.simpleName
                        }
                    }

                    auditDoneMessage = if (succeeded > 0) {
                        "$succeeded opname${if (succeeded == 1) "" else "s"} opnieuw geanalyseerd op echte stemklank ($totalReplaced regels bijgewerkt)."
                    } else {
                        lastErr ?: "Kon geen opnames opnieuw analyseren."
                    }
                } finally {
                    auditBusy = false
                    auditProgressText = ""
                    auditProgressFraction = null
                }
            }
        }

        AlertDialog(
            onDismissRequest = { if (!auditBusy) showAuditDialog = false },
            containerColor = DialogSurface,
            title = {
                Text(
                    text = "Sprekers in tijdlijn controleren",
                    color = InkLight,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "Spoor verkeerd toegewezen sprekers op in bestaande gesprekken of laat opgeslagen audio opnieuw beluisteren met de nieuwe stemscheiding.",
                        color = MutedZinc,
                        fontSize = 12.sp
                    )

                    if (auditBusy) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = auditProgressText.ifBlank { "Bezig met controleren..." },
                                color = InkLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            val frac = auditProgressFraction
                            if (frac != null) {
                                LinearProgressIndicator(
                                    progress = { frac.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = AccentBlue,
                                    trackColor = TrackColor
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = AccentBlue,
                                    trackColor = TrackColor
                                )
                            }
                        }
                    } else {
                        // Knop 1: Snelle tekst- en contextcontrole
                        Button(
                            onClick = { runTextAudit() },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.People,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Snelle controle (tekst & info-fiches)", fontSize = 12.sp)
                        }

                        // Knop 2: Echte audio herbeluisteren (als opgeslagen .m4a bestanden bestaan)
                        if (playableClipNames.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = SurfaceInset,
                                border = GlassStroke,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Mic,
                                            contentDescription = null,
                                            tint = AccentBlue,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Herluister opgeslagen audio (stemklank)",
                                            color = InkLight,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = "Gebruikt echte stemscheiding op je opgeslagen .m4a-clips en zet meteen de tijdsvolgorde juist.",
                                        color = MutedZinc,
                                        fontSize = 11.sp
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val recentCount = minOf(5, playableClipNames.size)
                                        OutlinedButton(
                                            onClick = { runAudioRediarize(recentCount) },
                                            border = GlassStroke,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text("Laatste $recentCount", color = InkLight, fontSize = 11.sp)
                                        }
                                        if (playableClipNames.size > 5) {
                                            OutlinedButton(
                                                onClick = { runAudioRediarize(playableClipNames.size) },
                                                border = GlassStroke,
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Text("Alle ${playableClipNames.size}", color = AccentBlue, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    auditError?.let { err ->
                        Text(text = err, color = RecordRed, fontSize = 12.sp)
                    }

                    auditDoneMessage?.let { done ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x2630D158),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = done,
                                color = Color(0xFF30D158),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (auditSummary.isNotBlank()) {
                        Text(
                            text = auditSummary,
                            color = InkLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    if (auditSuggestions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            auditSuggestions.forEach { sug ->
                                val isChecked = sug.segmentId in selectedSuggestionIds
                                val seg = entryById[sug.segmentId]
                                val clock = seg?.startTimeIso?.substringAfter("T", "")?.take(5).orEmpty()
                                Surface(
                                    onClick = {
                                        selectedSuggestionIds = if (isChecked) {
                                            selectedSuggestionIds - sug.segmentId
                                        } else {
                                            selectedSuggestionIds + sug.segmentId
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isChecked) Color(0x240A84FF) else SurfaceInset,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isChecked) AccentBlue else GlassBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = 2.dp)
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .background(if (isChecked) AccentBlue else Color.Transparent)
                                                .border(1.5.dp, if (isChecked) AccentBlue else MutedZinc, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isChecked) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (clock.isNotBlank()) {
                                                    Text(
                                                        text = clock,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = MutedZinc,
                                                        fontSize = 10.sp
                                                    )
                                                }
                                                Text(
                                                    text = "${sug.currentSpeakerName} → ${sug.suggestedSpeakerLabel}",
                                                    color = InkLight,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                            if (seg != null) {
                                                Text(
                                                    text = "\"${seg.text.take(120)}${if (seg.text.length > 120) "…" else ""}\"",
                                                    color = MutedZinc,
                                                    fontSize = 11.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (sug.reason.isNotBlank()) {
                                                Text(
                                                    text = sug.reason,
                                                    color = AccentBlue,
                                                    fontSize = 10.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                val toApply = auditSuggestions.filter { it.segmentId in selectedSuggestionIds }
                if (toApply.isNotEmpty() && !auditBusy) {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                        onClick = {
                            scope.launch {
                                val changed = withContext(Dispatchers.IO) {
                                    archive.applySpeakerAuditSuggestions(toApply)
                                }
                                onArchiveUpdated()
                                auditSuggestions = emptyList()
                                selectedSuggestionIds = emptySet()
                                auditSummary = ""
                                auditDoneMessage = "$changed fragment${if (changed == 1) "" else "en"} aangepast (incl. scripten & back-up)."
                                Toast.makeText(
                                    context,
                                    "$changed spreker${if (changed == 1) "" else "s"} aangepast",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Text("Pas ${toApply.size} toe")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !auditBusy,
                    onClick = { showAuditDialog = false }
                ) {
                    Text("Sluiten", color = MutedZinc)
                }
            }
        )
    }
}

private fun formatPlaybackClock(ms: Int): String {
    val totalSec = (ms.coerceAtLeast(0) / 1000)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return "%d:%02d".format(mins, secs)
}

@Composable
private fun AudioPlaybackBar(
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
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (playback.error == null) {
                Slider(
                    value = relMs.toFloat(),
                    onValueChange = onScrubChange,
                    onValueChangeFinished = onScrubFinished,
                    valueRange = 0f..spanMs.toFloat(),
                    enabled = !playback.isLoading,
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
}

private val SEARCH_CONNECTORS = setOf("en", "of", "&")
private val OPTIONAL_COMPANY_SUFFIXES = setOf("bv", "nv", "bvba", "vof", "cv", "cvba", "vzw")

private fun extractSearchTerms(query: String): List<String> {
    val raw = query.split(Regex("[\\s,;]+"))
        .map { it.trim('.', '!', '?', ' ') }
        .filter { it.isNotBlank() }
    if (raw.size <= 1) return raw
    val withoutConnectors = raw.filterNot { normalizeSearchText(it) in SEARCH_CONNECTORS }
    return withoutConnectors.ifEmpty { raw }
}

private fun normalizeSearchText(value: String): String {
    val decomposed = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
    return decomposed.replace(Regex("[\\u0300-\\u036f]"), "").lowercase()
}

private fun compactSearchText(value: String): String {
    return normalizeSearchText(value).replace(Regex("[\\s\\-_.']+"), "")
}

private fun damerauLevenshteinWithin(a: String, b: String, maxDist: Int): Boolean {
    if (kotlin.math.abs(a.length - b.length) > maxDist) return false
    val dp = Array(a.length + 1) { IntArray(b.length + 1) }
    for (i in 0..a.length) dp[i][0] = i
    for (j in 0..b.length) dp[0][j] = j
    for (i in 1..a.length) {
        var rowMin = maxDist + 1
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var value = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                value = minOf(value, dp[i - 2][j - 2] + 1)
            }
            dp[i][j] = value
            if (value < rowMin) rowMin = value
        }
        if (rowMin > maxDist) return false
    }
    return dp[a.length][b.length] <= maxDist
}

private fun termMatches(
    term: String,
    normHaystack: String,
    compactHaystack: String,
    words: List<String>
): Boolean {
    val normTerm = normalizeSearchText(term)
    if (normTerm.isBlank()) return true
    if (normHaystack.contains(normTerm)) return true

    val compTerm = compactSearchText(term)
    if (compTerm.length >= 4 && compactHaystack.contains(compTerm)) return true

    if (normTerm.length >= 5) {
        val maxDist = if (normTerm.length >= 8) 2 else 1
        for (w in words) {
            if (w.length >= 4 && damerauLevenshteinWithin(normTerm, w, maxDist)) return true
            if (w.length >= normTerm.length) {
                val prefixLen = (normTerm.length - 2).coerceAtLeast(4)
                if (w.startsWith(normTerm.substring(0, prefixLen)) &&
                    damerauLevenshteinWithin(normTerm, w.substring(0, normTerm.length), maxDist)
                ) return true
            }
        }
    }
    return false
}

private fun highlightFluo(text: String, query: String): AnnotatedString {
    val terms = extractSearchTerms(query)
        .distinctBy { normalizeSearchText(it) }
    if (terms.isEmpty() || text.isEmpty()) return AnnotatedString(text)

    val normText = normalizeSearchText(text)
    val ranges = mutableListOf<IntRange>()
    val wordRegex = Regex("[\\p{L}\\p{N}]+")

    for (rawTerm in terms) {
        val normTerm = normalizeSearchText(rawTerm)
        if (normTerm.isBlank()) continue

        val flexPattern = if (normTerm.length >= 4) {
            normTerm.replace(Regex("[\\s\\-_.'']+"), "")
                .map { Regex.escape(it.toString()) }
                .joinToString("[\\s\\-]*")
        } else {
            Regex.escape(normTerm)
        }
        runCatching {
            Regex(flexPattern, RegexOption.IGNORE_CASE).findAll(normText).forEach { match ->
                if (match.range.first <= match.range.last) {
                    ranges.add(match.range)
                }
            }
        }

        if (normTerm.length >= 5) {
            val maxDist = if (normTerm.length >= 8) 2 else 1
            wordRegex.findAll(normText).forEach { wm ->
                val word = wm.value
                if (word.length >= 4 && damerauLevenshteinWithin(normTerm, word, maxDist)) {
                    ranges.add(wm.range)
                }
            }
        }
    }

    if (ranges.isEmpty()) return AnnotatedString(text)

    val fluoStyle = SpanStyle(
        background = Color(0xFFE6FF00),
        color = Color(0xFF000000),
        fontWeight = FontWeight.Medium
    )
    return buildAnnotatedString {
        append(text)
        for (r in ranges) {
            addStyle(
                style = fluoStyle,
                start = r.first.coerceIn(0, text.length),
                end = (r.last + 1).coerceIn(0, text.length)
            )
        }
    }
}

@Composable
private fun TimelineFlipCard(
    entry: TranscriptEntry,
    speaker: SpeakerInfo?,
    avatarFile: File?,
    searchQuery: String,
    hasAudio: Boolean,
    isCurrentAudio: Boolean,
    isPlaying: Boolean,
    onPlayEntry: () -> Unit,
    onEditSpeaker: () -> Unit,
    onEditNote: () -> Unit,
    onToggleBlur: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    var isFlipped by remember(entry.id) { mutableStateOf(false) }
    val rotation by animateFloatAsState(
        targetValue = if (isFlipped) 180f else 0f,
        animationSpec = tween(durationMillis = 450),
        label = "timelineCardFlip"
    )
    val hasCoords = entry.latitude != null && entry.longitude != null
    val hasLocation = entry.locationLabel.isNotBlank() || hasCoords
    val clockTime = LocalArchive.formatClockHm(entry.startTimeIso)
    val endClock = if (entry.endTimeIso.isNotBlank()) LocalArchive.formatClockHm(entry.endTimeIso) else ""
    val isCall = entry.entryType == "call"

    var mapBitmap by remember(entry.id, entry.latitude, entry.longitude) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    var mapLoadFailed by remember(entry.id) { mutableStateOf(false) }

    LaunchedEffect(isFlipped, entry.latitude, entry.longitude) {
        if (isFlipped && hasCoords && mapBitmap == null && !mapLoadFailed) {
            val loaded = withContext(Dispatchers.IO) {
                LocationHelper.loadPinnedMapBitmap(entry.latitude!!, entry.longitude!!)
            }
            if (loaded != null) {
                mapBitmap = loaded
            } else {
                mapLoadFailed = true
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = SurfaceCard,
        border = GlassStroke,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                rotationY = rotation
                cameraDistance = 12f * density
            }
            .clickable { isFlipped = !isFlipped }
    ) {
        if (rotation <= 90f) {
            if (isCall) {
                val callTitle = when (entry.callDirection) {
                    "incoming" -> "Inkomend telefoongesprek"
                    "outgoing" -> "Uitgaand telefoongesprek"
                    "missed" -> "Gemist telefoongesprek"
                    else -> "Telefoongesprek"
                }
                val callPrep = when (entry.callDirection) {
                    "outgoing" -> "naar"
                    else -> "van"
                }
                val callNumber = entry.phoneNumber.ifBlank { "onbekend nummer" }
                val callIcon = when (entry.callDirection) {
                    "incoming" -> Icons.Default.CallReceived
                    "outgoing" -> Icons.Default.CallMade
                    else -> Icons.Default.Call
                }
                val callColor = when (entry.callDirection) {
                    "incoming" -> Color(0xFF30D158)
                    "outgoing" -> AccentBlue
                    "missed" -> RecordRed
                    else -> MutedZinc
                }
                val timeRangeLabel = if (endClock.isNotBlank()) {
                    "Start: $clockTime · Stop: $endClock"
                } else {
                    "Start: $clockTime"
                }

                // Voorkant voor telefoongesprek
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(callColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = callIcon,
                            contentDescription = callTitle,
                            tint = callColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = highlightFluo(callTitle, searchQuery),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = InkLight
                            )
                            if (hasLocation) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = "Locatie beschikbaar",
                                    tint = AccentBlue.copy(alpha = 0.8f),
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = highlightFluo("$callPrep $callNumber", searchQuery),
                            fontSize = 14.sp,
                            color = InkLight
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = timeRangeLabel,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                        if (entry.notes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = highlightFluo("Notitie: ${entry.notes}", searchQuery),
                                fontSize = 12.sp,
                                color = AccentBlue,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            } else {
                // Voorkant: schoon script, subtiel pin-icoon als er een locatie is opgeslagen
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (avatarFile != null && avatarFile.exists()) {
                                SpeakerAvatarCircle(
                                    avatarFile = avatarFile,
                                    name = speaker?.name ?: entry.speakerId,
                                    colorHex = speaker?.colorHex ?: 0xFF71717A,
                                    size = 22.dp
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(speaker?.colorHex ?: 0xFF71717A))
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = highlightFluo(speaker?.name ?: entry.speakerId, searchQuery),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = InkLight
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = clockTime,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MutedZinc
                            )
                            if (hasLocation) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = "Locatie beschikbaar",
                                    tint = AccentBlue.copy(alpha = 0.8f),
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = highlightFluo(entry.text, searchQuery),
                            fontSize = 14.sp,
                            color = InkLight
                        )
                    }

                    if (hasAudio) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            onClick = onPlayEntry,
                            shape = CircleShape,
                            color = if (isCurrentAudio) AccentBlue else SurfaceInset,
                            border = if (isCurrentAudio) null else GlassStroke,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Pauzeer fragment" else "Luister fragment",
                                    tint = if (isCurrentAudio) Color.White else InkLight,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Achterkant: locatiegegevens & kaartweergave met pin
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { rotationY = 180f }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (entry.locationLabel.isNotBlank()) {
                                highlightFluo(entry.locationLabel, searchQuery)
                            } else {
                                AnnotatedString("Opnamelocatie")
                            },
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = InkLight
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!isCall) {
                            Surface(
                                onClick = onEditSpeaker,
                                shape = RoundedCornerShape(10.dp),
                                color = AccentBlue.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Spreker wijzigen",
                                        tint = AccentBlue,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "Spreker",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = InkLight
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = onEditNote,
                            shape = RoundedCornerShape(10.dp),
                            color = AccentBlue.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Description,
                                    contentDescription = "Notitie toevoegen",
                                    tint = AccentBlue,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Notitie",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkLight
                                )
                            }
                        }
                        Surface(
                            onClick = onToggleBlur,
                            shape = RoundedCornerShape(10.dp),
                            color = (if (entry.isBlurred) Color(0xFF1976D2) else AccentBlue).copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, (if (entry.isBlurred) Color(0xFF1976D2) else AccentBlue).copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = "Privacy blur",
                                    tint = if (entry.isBlurred) Color(0xFF1976D2) else AccentBlue,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (entry.isBlurred) "Geblurd" else "Blur",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkLight
                                )
                            }
                        }
                        Surface(
                            onClick = { isFlipped = false },
                            shape = RoundedCornerShape(10.dp),
                            color = SurfaceInset,
                            border = GlassStroke
                        ) {
                            Text(
                                text = "Terug",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = InkLight,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                if (hasCoords) {
                    val lat = entry.latitude!!
                    val lon = entry.longitude!!
                    val coordText = String.format(java.util.Locale.US, "%.4f, %.4f", lat, lon)
                    val bmp = mapBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Kaart van opnamelocatie",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, GlassBorder, RoundedCornerShape(14.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(SurfaceInset)
                                .border(1.dp, GlassBorder, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (mapLoadFailed) "Kaartvoorbeeld offline niet beschikbaar" else "Kaart laden...",
                                fontSize = 12.sp,
                                color = MutedZinc
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isCall && endClock.isNotBlank()) "$coordText · $clockTime–$endClock" else "$coordText · $clockTime",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                        TextButton(onClick = {
                            val labelEnc = Uri.encode(entry.locationLabel.ifBlank { "Mike Drop opname" })
                            val geoUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($labelEnc)")
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, geoUri))
                            }
                        }) {
                            Text("Open in kaart", fontSize = 12.sp, color = AccentBlue)
                        }
                    }
                } else if (hasLocation) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isCall && endClock.isNotBlank()) {
                                "Gesprek: $clockTime–$endClock"
                            } else {
                                "Opgenomen om $clockTime"
                            },
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                        TextButton(onClick = {
                            val query = Uri.encode(entry.locationLabel)
                            val geoUri = Uri.parse("geo:0,0?q=$query")
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, geoUri))
                            }
                        }) {
                            Text("Open in kaart", fontSize = 12.sp, color = AccentBlue)
                        }
                    }
                } else {
                    Text(
                        text = "Geen locatie opgeslagen voor dit fragment. Tik om terug te draaien.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeakerAvatarCircle(
    avatarFile: File?,
    name: String,
    colorHex: Long,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val filePath = avatarFile?.takeIf { it.exists() }?.absolutePath
    var loadedBitmap by remember(filePath) { mutableStateOf<android.graphics.Bitmap?>(null) }

    LaunchedEffect(filePath) {
        loadedBitmap = if (filePath != null) {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(filePath) }.getOrNull()
            }
        } else {
            null
        }
    }

    val ringColor = Color(colorHex)
    val bmp = loadedBitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "Profielfoto van $name",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .border(1.5.dp, ringColor, CircleShape)
        )
    } else {
        val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(ringColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.4f).sp
            )
        }
    }
}

@Composable
private fun SpeakersTab(
    archive: LocalArchive,
    speakers: List<SpeakerInfo>,
    segments: List<TranscriptEntry>,
    onRename: (String, String) -> Unit,
    onMerge: (String, String) -> Unit,
    onPickAvatar: (String, Uri) -> Unit,
    onRemoveAvatar: (String) -> Unit,
    onUpdateInfoCard: (String, SpeakerInfoCard) -> Unit
) {
    val totalDurationSec = remember(segments) {
        segments.filter { it.entryType != "call" }
            .sumOf { (it.offsetEndSec - it.offsetStartSec).coerceAtLeast(1.0) }
            .coerceAtLeast(1.0)
    }

    var pendingAvatarSpeakerId by remember { mutableStateOf<String?>(null) }
    val avatarPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val targetId = pendingAvatarSpeakerId
        pendingAvatarSpeakerId = null
        if (uri != null && targetId != null) {
            onPickAvatar(targetId, uri)
        }
    }

    if (speakers.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.People,
                    contentDescription = null,
                    tint = MutedZinc,
                    modifier = Modifier.size(36.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Nog geen sprekers herkend",
                    color = InkLight,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Zodra gesprekken worden uitgeschreven, verschijnen stemmen hier.",
                    color = MutedZinc,
                    fontSize = 13.sp
                )
            }
        }
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(
                text = "${speakers.size} ${if (speakers.size == 1) "spreker" else "sprekers"} herkend",
                fontSize = 13.sp,
                color = MutedZinc
            )
        }
        items(speakers, key = { it.id }) { sp ->
            val spSegments = remember(segments, sp.id) { segments.filter { it.speakerId == sp.id } }
            val spSeconds = remember(spSegments) {
                spSegments.sumOf { (it.offsetEndSec - it.offsetStartSec).coerceAtLeast(1.0) }
            }
            val fraction = (spSeconds / totalDurationSec).toFloat().coerceIn(0f, 1f)
            val minutes = (spSeconds / 60.0).toInt()
            val secs = (spSeconds % 60.0).toInt()
            val durationLabel = if (minutes > 0) "${minutes}m ${secs}s" else "${secs}s"
            val otherSpeakers = remember(speakers, sp.id) { speakers.filter { it.id != sp.id } }
            val avatarFile = remember(sp.avatarFileName) { archive.getAvatarFile(sp.avatarFileName) }
            val hasAvatar = avatarFile != null && avatarFile.exists()

            var editing by remember(sp.id) { mutableStateOf(false) }
            var draftName by remember(sp.id, sp.name) { mutableStateOf(sp.name) }
            var mergeMenuOpen by remember(sp.id) { mutableStateOf(false) }

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clickable {
                                        pendingAvatarSpeakerId = sp.id
                                        avatarPickerLauncher.launch("image/*")
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                SpeakerAvatarCircle(
                                    avatarFile = avatarFile,
                                    name = sp.name,
                                    colorHex = sp.colorHex,
                                    size = 48.dp
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(AccentBlue)
                                        .border(1.5.dp, Color(0xFF1C1C1E), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PhotoCamera,
                                        contentDescription = "Profielfoto kiezen",
                                        tint = Color.White,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            if (editing) {
                                OutlinedTextField(
                                    value = draftName,
                                    onValueChange = { draftName = it },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = AccentBlue,
                                        unfocusedBorderColor = GlassBorder,
                                        focusedContainerColor = SurfaceInset,
                                        unfocusedContainerColor = SurfaceInset,
                                        focusedTextColor = InkLight,
                                        unfocusedTextColor = InkLight,
                                        cursorColor = AccentBlue
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Column {
                                    Text(
                                        text = sp.name,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                        color = InkLight
                                    )
                                    if (sp.voiceProfile.isNotBlank()) {
                                        Text(
                                            text = sp.voiceProfile,
                                            fontSize = 12.sp,
                                            color = MutedZinc
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.padding(top = 2.dp)
                                    ) {
                                        Text(
                                            text = if (hasAvatar) "Andere foto" else "Profielfoto kiezen",
                                            fontSize = 12.sp,
                                            color = AccentBlue,
                                            modifier = Modifier.clickable {
                                                pendingAvatarSpeakerId = sp.id
                                                avatarPickerLauncher.launch("image/*")
                                            }
                                        )
                                        if (hasAvatar) {
                                            Text(
                                                text = "Verwijder foto",
                                                fontSize = 12.sp,
                                                color = MutedZinc,
                                                modifier = Modifier.clickable {
                                                    onRemoveAvatar(sp.id)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (editing) {
                            Row {
                                IconButton(onClick = {
                                    onRename(sp.id, draftName)
                                    editing = false
                                }) {
                                    Icon(Icons.Default.Check, contentDescription = "Opslaan", tint = AccentBlue)
                                }
                                IconButton(onClick = {
                                    draftName = sp.name
                                    editing = false
                                }) {
                                    Icon(Icons.Default.Close, contentDescription = "Annuleren", tint = MutedZinc)
                                }
                            }
                        } else {
                            IconButton(onClick = { editing = true }) {
                                Icon(Icons.Default.Edit, contentDescription = "Hernoem spreker", tint = MutedZinc)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${spSegments.size} ${if (spSegments.size == 1) "fragment" else "fragmenten"}",
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                        Text(
                            text = "$durationLabel · ${(fraction * 100).toInt()}%",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = Color(sp.colorHex),
                        trackColor = TrackColor
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    SpeakerInfoCardBox(
                        card = sp.infoCard,
                        onSaveCard = { updatedCard -> onUpdateInfoCard(sp.id, updatedCard) }
                    )

                    if (otherSpeakers.isNotEmpty() && !editing) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Box {
                            TextButton(onClick = { mergeMenuOpen = true }) {
                                Text("Voeg samen met andere spreker", fontSize = 12.sp, color = AccentBlue)
                            }
                            DropdownMenu(
                                expanded = mergeMenuOpen,
                                onDismissRequest = { mergeMenuOpen = false }
                            ) {
                                otherSpeakers.forEach { target ->
                                    DropdownMenuItem(
                                        text = { Text("Samenvoegen met ${target.name}") },
                                        onClick = {
                                            mergeMenuOpen = false
                                            onMerge(sp.id, target.id)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeakerInfoCardBox(
    card: SpeakerInfoCard,
    onSaveCard: (SpeakerInfoCard) -> Unit
) {
    val filledCount = remember(card) {
        listOf(
            card.partnerName.isNotBlank(),
            card.children.isNotEmpty(),
            card.address.isNotBlank(),
            card.hobbies.isNotEmpty(),
            card.notes.isNotBlank()
        ).count { it }
    }
    var expanded by remember(filledCount > 0) { mutableStateOf(filledCount > 0) }
    var editing by remember(card) { mutableStateOf(false) }

    var draftPartner by remember(card) { mutableStateOf(card.partnerName) }
    var draftChildren by remember(card) { mutableStateOf(card.children.joinToString(", ")) }
    var draftAddress by remember(card) { mutableStateOf(card.address) }
    var draftHobbies by remember(card) { mutableStateOf(card.hobbies.joinToString(", ")) }
    var draftNotes by remember(card) { mutableStateOf(card.notes) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceInset,
        border = GlassStroke,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FormatListBulleted,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (filledCount > 0) "Info-fiche ($filledCount)" else "Info-fiche",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkLight
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "Inklappen" else "Uitklappen",
                    tint = MutedZinc,
                    modifier = Modifier.size(18.dp)
                )
            }

            if (expanded) {
                Spacer(modifier = Modifier.height(8.dp))
                if (editing) {
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = GlassBorder,
                        focusedContainerColor = SurfaceCard,
                        unfocusedContainerColor = SurfaceCard,
                        focusedTextColor = InkLight,
                        unfocusedTextColor = InkLight,
                        cursorColor = AccentBlue
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = draftPartner,
                            onValueChange = { draftPartner = it },
                            label = { Text("Partner (vrouw / man)", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = draftChildren,
                            onValueChange = { draftChildren = it },
                            label = { Text("Kinderen (komma-gescheiden)", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = draftAddress,
                            onValueChange = { draftAddress = it },
                            label = { Text("Adres / woonplaats", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = draftHobbies,
                            onValueChange = { draftHobbies = it },
                            label = { Text("Hobby's (komma-gescheiden)", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = draftNotes,
                            onValueChange = { draftNotes = it },
                            label = { Text("Extra notities", fontSize = 11.sp) },
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = {
                                draftPartner = card.partnerName
                                draftChildren = card.children.joinToString(", ")
                                draftAddress = card.address
                                draftHobbies = card.hobbies.joinToString(", ")
                                draftNotes = card.notes
                                editing = false
                            }) {
                                Text("Annuleer", fontSize = 12.sp, color = MutedZinc)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    fun parseList(raw: String): List<String> = raw
                                        .split(",")
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .distinctBy { it.lowercase() }
                                    onSaveCard(
                                        SpeakerInfoCard(
                                            partnerName = draftPartner.trim(),
                                            children = parseList(draftChildren),
                                            address = draftAddress.trim(),
                                            hobbies = parseList(draftHobbies),
                                            notes = draftNotes.trim()
                                        )
                                    )
                                    editing = false
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentBlue,
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Opslaan", fontSize = 12.sp)
                            }
                        }
                    }
                } else {
                    if (filledCount == 0) {
                        Text(
                            text = "Wordt automatisch aangevuld als deze persoon over hobby's, adres, partner of kinderen vertelt.",
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (card.partnerName.isNotBlank()) {
                                InfoFicheRow("Partner", card.partnerName)
                            }
                            if (card.children.isNotEmpty()) {
                                InfoFicheRow("Kinderen", card.children.joinToString(", "))
                            }
                            if (card.address.isNotBlank()) {
                                InfoFicheRow("Adres", card.address)
                            }
                            if (card.hobbies.isNotEmpty()) {
                                InfoFicheRow("Hobby's", card.hobbies.joinToString(", "))
                            }
                            if (card.notes.isNotBlank()) {
                                InfoFicheRow("Notities", card.notes)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (filledCount == 0) "Zelf invullen" else "Info bewerken",
                        fontSize = 12.sp,
                        color = AccentBlue,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { editing = true }
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoFicheRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$label: ",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MutedZinc
        )
        Text(
            text = value,
            fontSize = 12.sp,
            color = InkLight,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun FilesAndSettingsTab(
    archive: LocalArchive,
    lastExportedAudioPath: String,
    queueCount: Int,
    onRetryFailedQueue: () -> Unit,
    onCompactQueue: () -> Unit,
    onClearQueue: () -> Unit,
    onTriggerQueue: () -> Unit,
    pinEnabled: Boolean,
    biometricSupported: Boolean,
    biometricEnabled: Boolean,
    onToggleBiometric: (Boolean) -> Unit,
    onSetupPin: () -> Unit,
    onChangePin: () -> Unit,
    onLockNow: () -> Unit,
    onRemovePin: () -> Unit,
    linkedBackupFolder: String,
    lastBackupLabel: String,
    backupFeedback: String?,
    syncingBackup: Boolean,
    onLinkBackupFolder: () -> Unit,
    onSyncBackupNow: () -> Unit,
    latestUpdate: AppUpdateInfo?,
    onUpdateChanged: (AppUpdateInfo?) -> Unit,
    loadingHourKey: String?,
    onPlayHourGroup: (RawAudioHourGroup) -> Unit,
    onBackToRecord: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var serverConnected by remember { mutableStateOf<Boolean?>(null) }
    var serverStatus by remember { mutableStateOf("Verbinding controleren...") }
    var serverHealth by remember { mutableStateOf<ServerHealthInfo?>(null) }
    var refreshingHealth by remember { mutableStateOf(false) }

    fun refreshHealthNow() {
        refreshingHealth = true
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                DaglogApiClient.fetchServerHealth(archive.serverUrl, refresh = true)
            }
            serverHealth = info
            serverConnected = info.connected
            serverStatus = if (info.connected) "Verbonden met server" else info.message
            refreshingHealth = false
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val info = withContext(Dispatchers.IO) {
                DaglogApiClient.fetchServerHealth(archive.serverUrl)
            }
            serverHealth = info
            serverConnected = info.connected
            serverStatus = if (info.connected) "Verbonden met server" else info.message
            kotlinx.coroutines.delay(15_000L)
        }
    }
    var audioMb by remember { mutableStateOf(archive.getTotalAudioBytes() / (1024f * 1024f)) }
    var rawHourGroups by remember { mutableStateOf<List<RawAudioHourGroup>>(emptyList()) }
    var exportingHourKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(audioMb) {
        rawHourGroups = withContext(Dispatchers.IO) { archive.listRawAudioHours() }
    }
    var hasStoragePermission by remember { mutableStateOf(SharedAudioStore.hasWritePermission(context)) }
    var exportedCount by remember(lastExportedAudioPath) {
        mutableIntStateOf(SharedAudioStore.getExportedCount(context))
    }
    var storageFeedback by remember { mutableStateOf<String?>(null) }
    var syncingAudio by remember { mutableStateOf(false) }
    val todayFolderPath = remember { SharedAudioStore.getTodayDisplayPath() }
    val exampleInfo = remember { SharedAudioStore.buildPathInfo(System.currentTimeMillis()) }

    val storagePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasStoragePermission = granted
        storageFeedback = if (granted) {
            "Opslagtoestemming gegeven. Nieuwe opnames worden direct bewaard."
        } else {
            "Opslagtoestemming geweigerd. Zonder toestemming kunnen opnames op oudere Android-versies niet in Muziek/Daglog worden gezet."
        }
    }

    var importFeedback by remember { mutableStateOf<String?>(null) }
    var importingAudio by remember { mutableStateOf(false) }
    fun handlePickedAudioUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        importingAudio = true
        importFeedback = "Audio importeren..."
        scope.launch {
            var okCount = 0
            var errMsg: String? = null
            runCatching {
                withContext(Dispatchers.IO) {
                    for (uri in uris) {
                        val res = AudioMerger.importExternalAudioUri(context, archive, uri)
                        if (res.isSuccess) okCount++
                        else errMsg = res.exceptionOrNull()?.message
                    }
                }
            }.onFailure { err ->
                errMsg = err.message ?: "Importeren mislukt."
            }
            importingAudio = false
            audioMb = runCatching { archive.getTotalAudioBytes() / (1024f * 1024f) }.getOrDefault(audioMb)
            if (okCount > 0) {
                importFeedback = "$okCount ${if (okCount == 1) "opname" else "opnames"} toegevoegd aan wachtrij."
                onTriggerQueue()
            } else if (errMsg != null) {
                importFeedback = errMsg
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        handlePickedAudioUris(uris)
    }

    val legacyAudioResult by MainActivity.audioPickerResults.collectAsState()
    LaunchedEffect(legacyAudioResult) {
        legacyAudioResult?.let { (_, uris) ->
            MainActivity.audioPickerResults.value = null
            handlePickedAudioUris(uris)
        }
    }

    fun launchAudioPicker() {
        runCatching {
            importLauncher.launch(arrayOf("audio/*"))
        }.onFailure { firstErr ->
            val activity = context as? Activity
            val openedDoc = runCatching {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                (activity ?: throw IllegalStateException("Geen Activity")).startActivityForResult(
                    intent,
                    MainActivity.REQ_PICK_AUDIO_FILES
                )
                true
            }.getOrDefault(false)
            if (!openedDoc) {
                runCatching {
                    val getContent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "audio/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    @Suppress("DEPRECATION")
                    (activity ?: throw IllegalStateException("Geen Activity")).startActivityForResult(
                        Intent.createChooser(getContent, "Kies audiobestand"),
                        MainActivity.REQ_PICK_AUDIO_FILES
                    )
                }.onFailure { err ->
                    val detail = (err.message ?: firstErr.message ?: err.javaClass.simpleName).take(80)
                    importFeedback = "Kon bestandskiezer niet openen ($detail)."
                    Toast.makeText(context, importFeedback, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val files = remember {
        archive.transcriptsDir.listFiles()?.sortedByDescending { it.name } ?: emptyList()
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = onBackToRecord,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Text("← Terug naar opnemen", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AccentBlue)
                }
                Text(
                    text = "Bestanden & instellingen",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MutedZinc
                )
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("App vergrendelen met code", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (pinEnabled) "Beveiligd met pincode (6 cijfers). Dwangcode 123456 opent een niet-opnemende pagina." else "Stel een toegangscode van 6 cijfers in. Dwangcode 123456 opent een stand-by pagina.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (pinEnabled) {
                            Button(
                                onClick = onLockNow,
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                            ) { Text("Vergrendel") }
                            OutlinedButton(onClick = onChangePin) { Text("Wijzig") }
                            OutlinedButton(onClick = onRemovePin) { Text("Wis") }
                        } else {
                            Button(
                                onClick = onSetupPin,
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                            ) { Text("Stel pincode in") }
                        }
                    }

                    if (pinEnabled && biometricSupported) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Vingerafdruk als alternatief",
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    color = InkLight
                                )
                                Text(
                                    text = "Ontgrendel met je vingerafdruk in plaats van je pincode.",
                                    fontSize = 11.sp,
                                    color = MutedZinc
                                )
                            }
                            Switch(
                                checked = biometricEnabled,
                                onCheckedChange = onToggleBiometric,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = AccentBlue,
                                    uncheckedTrackColor = TrackColor
                                )
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Automatische back-up (scripten & tijdlijn)",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = InkLight
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Alle scripten (.txt), tijdlijn, oproepen, locaties en sprekers worden automatisch bewaard in Documenten/Daglog.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SurfaceInset,
                        border = GlassStroke,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = if (linkedBackupFolder.isNotBlank()) {
                                    "Gekoppeld: $linkedBackupFolder"
                                } else {
                                    "Automatische kopie actief: Documenten/Daglog"
                                },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (linkedBackupFolder.isNotBlank()) Color(0xFF30D158) else AccentBlue
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (linkedBackupFolder.isNotBlank()) {
                                    "Automatisch opslaan én terugladen na herinstallatie actief."
                                } else {
                                    "Koppel één keer een map zodat alles na een herinstallatie ook automatisch terugkomt."
                                },
                                fontSize = 11.sp,
                                color = MutedZinc
                            )
                            if (lastBackupLabel.isNotBlank()) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "Laatst gesynchroniseerd: $lastBackupLabel",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = MutedZinc
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onLinkBackupFolder,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Back-up",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        OutlinedButton(
                            enabled = !syncingBackup,
                            onClick = onSyncBackupNow,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                        ) {
                            Text(
                                text = if (syncingBackup) "Bezig..." else "Sync. nu",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    backupFeedback?.let { msg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(msg, fontSize = 12.sp, color = MutedZinc)
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Audiobestanden op toestel",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = InkLight
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Alle opnames worden automatisch opgeslagen in de Bestanden-app onder:",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SurfaceInset,
                        border = GlassStroke,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = todayFolderPath,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = AccentBlue
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Bestandsnaam bv. ${exampleInfo.fileName}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MutedZinc
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (exportedCount > 0) {
                            "$exportedCount opnames zichtbaar in Muziek/Daglog."
                        } else {
                            "Nieuwe blokken van 15 min verschijnen hier direct zonder elkaar te overschrijven."
                        },
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    if (lastExportedAudioPath.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Laatst bewaard: $lastExportedAudioPath",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                    }

                    if (SharedAudioStore.requiresRuntimeWritePermission() && !hasStoragePermission) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                runCatching {
                                    storagePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                }.onFailure {
                                    storageFeedback = "Kon opslagtoestemming niet aanvragen."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Geef opslagtoestemming")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                storageFeedback = SharedAudioStore.openArchiveFolder(context)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open map")
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(todayFolderPath))
                                storageFeedback = "Pad gekopieerd: $todayFolderPath"
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Kopieer pad")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        enabled = !syncingAudio && hasStoragePermission,
                        onClick = {
                            syncingAudio = true
                            storageFeedback = "Bestaande opnames overzetten..."
                            scope.launch {
                                val count = withContext(Dispatchers.IO) {
                                    SharedAudioStore.syncExistingClips(context, archive)
                                }
                                exportedCount = SharedAudioStore.getExportedCount(context)
                                syncingAudio = false
                                storageFeedback = if (count > 0) {
                                    "$count opnames gekopieerd naar Muziek/Daglog."
                                } else {
                                    "Alle bestaande opnames staan al in Muziek/Daglog."
                                }
                            }
                        }
                    ) {
                        Text(if (syncingAudio) "Overzetten..." else "Zet bestaande opnames in map")
                    }

                    storageFeedback?.let { msg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(msg, fontSize = 12.sp, color = MutedZinc)
                    }

                    if (rawHourGroups.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Onbewerkte opnames in blokken van 1 uur",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = InkLight
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            rawHourGroups.forEach { grp ->
                                val durText = formatPlaybackClock((grp.totalDurationSec * 1000.0).toInt())
                                val mbText = "%.1f MB".format(grp.totalBytes / (1024f * 1024f))
                                val isBusyPlay = loadingHourKey == grp.hourKey
                                val isBusyExport = exportingHourKey == grp.hourKey
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = SurfaceInset,
                                    border = GlassStroke,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${grp.dateKey} · ${LocalArchive.formatHourRange(grp.hourKey)}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = InkLight
                                            )
                                            Text(
                                                text = "$durText · $mbText (${grp.files.size} ${if (grp.files.size == 1) "bestand" else "bestanden"})",
                                                fontSize = 11.sp,
                                                color = MutedZinc
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Surface(
                                                onClick = { if (!isBusyPlay) onPlayHourGroup(grp) },
                                                shape = RoundedCornerShape(10.dp),
                                                color = AccentBlue
                                            ) {
                                                Text(
                                                    text = if (isBusyPlay) "Laden..." else "Beluister 1u",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                            Surface(
                                                onClick = {
                                                    if (isBusyExport) return@Surface
                                                    exportingHourKey = grp.hourKey
                                                    storageFeedback = "1-uur blok samenvoegen voor Muziek/Daglog..."
                                                    scope.launch {
                                                        val savedName = withContext(Dispatchers.IO) {
                                                            val valid = grp.files.filter { it.exists() && it.length() > 1_000L }
                                                            if (valid.isEmpty()) null
                                                            else {
                                                                val srcFile = if (valid.size == 1) {
                                                                    valid.first()
                                                                } else {
                                                                    val tmp = File(context.cacheDir, "export-${grp.hourKey.replace(":", "-")}.m4a")
                                                                    if (AudioMerger.mergeFilesToM4a(valid, tmp)) tmp else valid.first()
                                                                }
                                                                SharedAudioStore.exportHourBlock(context, grp.hourKey, srcFile)
                                                            }
                                                        }
                                                        exportingHourKey = null
                                                        if (savedName != null) {
                                                            exportedCount = SharedAudioStore.getExportedCount(context)
                                                            storageFeedback = "1-uur blok opgeslagen in Muziek/Daglog: $savedName"
                                                        } else {
                                                            storageFeedback = "Kon 1-uur blok niet exporteren naar Muziek/Daglog."
                                                        }
                                                    }
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = SurfaceCard,
                                                border = GlassStroke
                                            ) {
                                                Text(
                                                    text = if (isBusyExport) "..." else "Bewaar 1u",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = InkLight,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Importeer audio (andere recorder)",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = InkLight
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Kies één of meerdere .m4a, .mp3, .wav, .ogg, .aac of .flac opnames zonder bestandsgrootte-limiet. Grote bestanden worden automatisch opgesplitst en uitgeschreven.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        enabled = !importingAudio,
                        onClick = { launchAudioPicker() },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (importingAudio) "Importeren..." else "Kies audiobestand(en)")
                    }
                    importFeedback?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(msg, fontSize = 12.sp, color = MutedZinc)
                    }
                }
            }
        }
        if (queueCount > 0) {
            item {
                var confirmClearQ by remember { mutableStateOf(false) }
                val queueDetails = remember(queueCount) { archive.loadQueue() }
                val lastErrText = queueDetails.firstOrNull { it.lastError.isNotBlank() }?.lastError.orEmpty()
                val hasFailedItem = queueDetails.any { it.attempts > 0 || it.lastError.isNotBlank() }
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = GlassStroke,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Wachtrij voor transcriptie ($queueCount)",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = InkLight
                        )
                        if (lastErrText.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Laatste melding: $lastErrText",
                                fontSize = 12.sp,
                                color = RecordRed
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Meerdere blokken in de wachtrij worden automatisch samengevoegd tot blokken van max. 15 min voordat ze worden verwerkt.",
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onRetryFailedQueue,
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                            ) {
                                Text(if (hasFailedItem) "Wachtrij opnieuw verwerken" else "Verwerk wachtrij", fontSize = 12.sp)
                            }
                            if (confirmClearQ) {
                                Button(
                                    onClick = {
                                        onClearQueue()
                                        confirmClearQ = false
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = RecordRed, contentColor = Color.White)
                                ) {
                                    Text("Ja, wis", fontSize = 12.sp)
                                }
                                TextButton(onClick = { confirmClearQ = false }) {
                                    Text("Annuleer", color = MutedZinc, fontSize = 12.sp)
                                }
                            } else {
                                TextButton(onClick = { confirmClearQ = true }) {
                                    Text("Wis wachtrij", color = MutedZinc, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Server & API-tegoed (gratis API's)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        IconButton(
                            onClick = { if (!refreshingHealth) refreshHealthNow() },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Vernieuw API-tegoed",
                                tint = AccentBlue,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    when (serverConnected) {
                                        true -> Color(0xFF30D158)
                                        false -> RecordRed
                                        null -> AccentBlue
                                    }
                                )
                        )
                        Text(
                            text = serverStatus,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = when (serverConnected) {
                                true -> Color(0xFF30D158)
                                false -> RecordRed
                                null -> MutedZinc
                            }
                        )
                    }

                    val quotaRows = listOf(
                        "Gemini" to serverHealth?.gemini,
                        "Deepgram" to serverHealth?.deepgram,
                        "Groq" to serverHealth?.groq
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        quotaRows.forEach { (name, q) ->
                            val lim = q?.limit
                            val rem = q?.remaining
                            val hasExactFraction = lim != null && lim > 0.0 && rem != null
                            val fraction = when {
                                q == null || !q.configured -> 0f
                                hasExactFraction -> ((rem!! / lim!!).toFloat()).coerceIn(0f, 1f)
                                q.exhausted -> 0f
                                else -> 1f
                            }
                            val barCol = when {
                                q == null -> MutedZinc
                                !q.configured -> MutedZinc
                                q.exhausted || (rem != null && rem <= 0.0) -> RecordRed
                                hasExactFraction && rem!! < lim!! * 0.2 -> Color(0xFFFF9F0A)
                                else -> Color(0xFF30D158)
                            }
                            val valueText = when {
                                q == null -> "—"
                                q.displayValue.isNotBlank() -> q.displayValue
                                !q.configured -> "Niet ingesteld"
                                else -> "${q.used} gebruikt"
                            }
                            val noteText = when {
                                q == null -> "Live gegevens ophalen..."
                                q.statusNote.isNotBlank() -> q.statusNote
                                !q.configured -> "Sleutel niet ingesteld"
                                else -> "Actief"
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SurfaceInset,
                                border = GlassStroke,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = name,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = InkLight
                                        )
                                        Text(
                                            text = valueText,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (q == null) MutedZinc else InkLight
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(5.dp))
                                    LinearProgressIndicator(
                                        progress = { fraction },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(3.dp)),
                                        color = barCol,
                                        trackColor = TrackColor
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = noteText,
                                        fontSize = 10.sp,
                                        color = MutedZinc
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Bloklengte vast op 15 min", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = InkLight)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Elke opname wordt verwerkt in blokken van 15 minuten (900s) en losse wachtrijblokken worden automatisch gebundeld om de API-limiet te sparen.",
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                    }
                }
            }
        }

        item {
            var selectedMicMode by remember { mutableStateOf(archive.micMode) }
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Headset, contentDescription = null, tint = Color(0xFF30D158))
                        Text("Microfoon & oortjes", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Auto kiest de beste mic. Combi (experimenteel) probeert telefoon + headset tegelijk te mixen en valt automatisch terug op 1 mic als Android dit blokkeert.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val normalizedSelectedMic = if (selectedMicMode == "device") "builtin" else selectedMicMode
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("auto", "headset", "builtin", "dual").forEach { id ->
                            val active = normalizedSelectedMic == id
                            Surface(
                                onClick = {
                                    selectedMicMode = id
                                    archive.micMode = id
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (active) AccentBlue else SurfaceInset,
                                border = if (active) null else GlassStroke,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (id) {
                                        "auto" -> Text(
                                            text = "Auto",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (active) Color.White else MutedZinc
                                        )
                                        "headset" -> Icon(
                                            imageVector = Icons.Default.Headset,
                                            contentDescription = "Oortjes",
                                            tint = if (active) Color.White else MutedZinc,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        "builtin" -> Icon(
                                            imageVector = Icons.Default.Smartphone,
                                            contentDescription = "Telefoon",
                                            tint = if (active) Color.White else MutedZinc,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        else -> Text(
                                            text = "Combi",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (active) Color.White else MutedZinc
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            var updateStatus by remember { mutableStateOf<String?>(null) }
            var checkingUpdate by remember { mutableStateOf(false) }
            var downloading by remember { mutableStateOf(false) }
            var downloadPct by remember { mutableIntStateOf(0) }
            val uiHandler = remember { Handler(Looper.getMainLooper()) }
            val activeUpdate = latestUpdate

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = if (activeUpdate != null) Color(0xFF30D158) else AccentBlue
                        )
                        Text(
                            text = "Mike Drop versie ${BuildConfig.VERSION_NAME}",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = InkLight
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        enabled = !checkingUpdate && !downloading,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (activeUpdate != null) Color(0xFF30D158) else AccentBlue,
                            contentColor = Color.White
                        ),
                        onClick = {
                            if (activeUpdate != null) {
                                downloading = true
                                downloadPct = 0
                                updateStatus = "Update downloaden..."
                                scope.launch {
                                    try {
                                        val file = withContext(Dispatchers.IO) {
                                            AppUpdater.downloadApk(context, activeUpdate.apkUrl, activeUpdate.apkFileName) { pct ->
                                                uiHandler.post {
                                                    downloadPct = pct
                                                    updateStatus = "Downloaden... $pct%"
                                                }
                                            }
                                        }
                                        downloading = false
                                        val err = AppUpdater.installApk(context, file)
                                        updateStatus = err ?: "Installatie gestart."
                                    } catch (e: Exception) {
                                        downloading = false
                                        updateStatus = e.message ?: "Download mislukt."
                                    }
                                }
                            } else {
                                checkingUpdate = true
                                updateStatus = null
                                scope.launch {
                                    val info = withContext(Dispatchers.IO) {
                                        AppUpdater.checkForUpdate(archive)
                                    }
                                    checkingUpdate = false
                                    onUpdateChanged(info)
                                }
                            }
                        }
                    ) {
                        Text(
                            text = when {
                                downloading -> "Downloaden... $downloadPct%"
                                checkingUpdate -> "Controleren..."
                                activeUpdate != null -> "Updaten"
                                else -> "Up to date"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (downloading) {
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { downloadPct / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = Color(0xFF30D158),
                            trackColor = TrackColor
                        )
                    }
                    updateStatus?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(msg, fontSize = 12.sp, color = MutedZinc)
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFF30D158))
                        Text("Privacy & bescherming", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "• Audio en transcripties blijven lokaal op je toestel; cloud-back-up staat uit.\n• Serververzoeken gebruiken store: false en no-store headers zonder opslag of logging.\n• Gebruik bij voorkeur een betaalde Gemini API-sleutel zodat gegevens niet voor AI-training worden gebruikt.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Audio-opslag: %.1f MB".format(audioMb),
                    fontSize = 13.sp,
                    color = MutedZinc
                )
                OutlinedButton(onClick = {
                    archive.clearAudioOnly()
                    audioMb = 0f
                }) {
                    Text("Ruim audio op")
                }
            }
        }

        items(files, key = { it.name }) { file: File ->
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = SurfaceCard,
                border = GlassStroke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(file.name, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    IconButton(onClick = {
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, file.name)
                            putExtra(Intent.EXTRA_TEXT, file.readText())
                        }
                        context.startActivity(Intent.createChooser(sendIntent, "Deel transcript"))
                    }) {
                        Icon(Icons.Default.Share, contentDescription = "Deel bestand")
                    }
                }
            }
        }
    }
}

@Composable
fun DecoyScreen(
    onLock: () -> Unit
) {
    var decoyTab by remember { mutableIntStateOf(0) }
    var dummyRecording by remember { mutableStateOf(false) }
    var dummySeconds by remember { mutableIntStateOf(0) }

    LaunchedEffect(dummyRecording) {
        if (dummyRecording) {
            while (true) {
                delay(1000L)
                dummySeconds += 1
            }
        } else {
            dummySeconds = 0
        }
    }

    val timerText = String.format(
        java.util.Locale.US,
        "%02d:%02d:%02d",
        dummySeconds / 3600,
        (dummySeconds % 3600) / 60,
        dummySeconds % 60
    )

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            Surface(
                color = Color(0xD81C1C1E),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                border = BorderStroke(1.dp, GlassBorder)
            ) {
                NavigationBar(containerColor = Color.Transparent) {
                    NavigationBarItem(
                        selected = decoyTab == 0,
                        onClick = { decoyTab = 0 },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentBlue,
                            selectedTextColor = AccentBlue,
                            indicatorColor = AccentBlue.copy(alpha = 0.22f),
                            unselectedIconColor = MutedZinc,
                            unselectedTextColor = MutedZinc
                        ),
                        icon = { Icon(Icons.Default.Mic, contentDescription = "Opnemen") },
                        label = { Text("Opnemen", fontSize = 11.sp, fontWeight = FontWeight.Medium) }
                    )
                    NavigationBarItem(
                        selected = decoyTab == 1,
                        onClick = { decoyTab = 1 },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentBlue,
                            selectedTextColor = AccentBlue,
                            indicatorColor = AccentBlue.copy(alpha = 0.22f),
                            unselectedIconColor = MutedZinc,
                            unselectedTextColor = MutedZinc
                        ),
                        icon = { Icon(Icons.Default.FormatListBulleted, contentDescription = "Tijdlijn") },
                        label = { Text("Tijdlijn", fontSize = 11.sp, fontWeight = FontWeight.Medium) }
                    )
                    NavigationBarItem(
                        selected = decoyTab == 2,
                        onClick = { decoyTab = 2 },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentBlue,
                            selectedTextColor = AccentBlue,
                            indicatorColor = AccentBlue.copy(alpha = 0.22f),
                            unselectedIconColor = MutedZinc,
                            unselectedTextColor = MutedZinc
                        ),
                        icon = { Icon(Icons.Default.People, contentDescription = "Sprekers") },
                        label = { Text("Sprekers", fontSize = 11.sp, fontWeight = FontWeight.Medium) }
                    )
                }
            }
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_daglog_logo),
                        contentDescription = "Mike Drop logo",
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Mike Drop", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkLight)
                }
                IconButton(onClick = onLock) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Vergrendel app",
                        tint = MutedZinc
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            when (decoyTab) {
                0 -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (dummyRecording) Color(0x3330D158) else Color(0x1A8E8E93),
                            border = BorderStroke(1.dp, if (dummyRecording) Color(0x6630D158) else GlassBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (dummyRecording) Color(0xFF30D158) else MutedZinc)
                                )
                                Text(
                                    text = if (dummyRecording) "Opname gestart (stand-by)" else "Gereed om op te nemen",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (dummyRecording) Color(0xFF30D158) else MutedZinc
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Text(
                            text = timerText,
                            fontSize = 54.sp,
                            fontWeight = FontWeight.Light,
                            color = InkLight,
                            fontFamily = FontFamily.Monospace
                        )

                        Spacer(modifier = Modifier.height(24.dp))

                        // Calm idle flat soundwave
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.height(36.dp)
                        ) {
                            repeat(20) { i ->
                                val h = if (dummyRecording) (6 + ((i * 3 + dummySeconds * 5) % 18)).dp else 4.dp
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(h)
                                        .clip(CircleShape)
                                        .background(if (dummyRecording) AccentBlue else Color(0x338E8E93))
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(36.dp))

                        // Mic Button
                        Box(
                            modifier = Modifier
                                .size(112.dp)
                                .clip(CircleShape)
                                .background(if (dummyRecording) Color(0xFFFF453A) else AccentBlue)
                                .clickable { dummyRecording = !dummyRecording },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = if (dummyRecording) Icons.Default.Stop else Icons.Default.Mic,
                                    contentDescription = if (dummyRecording) "Stop" else "Opnemen",
                                    tint = Color.White,
                                    modifier = Modifier.size(38.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = if (dummyRecording) "Stop" else "Opnemen",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(32.dp))

                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            border = GlassStroke,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Microfoon", fontSize = 12.sp, color = MutedZinc)
                                    Text("Ingebouwd (standaard)", fontSize = 12.sp, color = InkLight)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Locatie", fontSize = 12.sp, color = MutedZinc)
                                    Text("Achtergrond actief", fontSize = 12.sp, color = InkLight)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Opslag", fontSize = 12.sp, color = MutedZinc)
                                    Text("Lokaal op toestel", fontSize = 12.sp, color = InkLight)
                                }
                            }
                        }
                    }
                }
                1 -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.FormatListBulleted,
                            contentDescription = null,
                            tint = MutedZinc,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text("Geen opnames voor vandaag", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkLight)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Start een opname om het gesprek automatisch uitgeschreven te zien.",
                            fontSize = 12.sp,
                            color = MutedZinc,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                2 -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.People,
                            contentDescription = null,
                            tint = MutedZinc,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text("Nog geen sprekers geregistreerd", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkLight)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Tijdens opnames worden stemmen automatisch herkend en bewaard.",
                            fontSize = 12.sp,
                            color = MutedZinc,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDismissBackground(state: androidx.compose.material3.SwipeToDismissBoxState) {
    val direction = state.dismissDirection
    val color by animateColorAsState(
        targetValue = when (direction) {
            SwipeToDismissBoxValue.EndToStart -> Color(0xFFD32F2F)
            SwipeToDismissBoxValue.StartToEnd -> Color(0xFF1976D2)
            else -> Color.Transparent
        },
        label = "swipeBgColor"
    )
    val alignment = when (direction) {
        SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
        SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
        else -> Alignment.Center
    }
    val icon = when (direction) {
        SwipeToDismissBoxValue.EndToStart -> Icons.Default.Delete
        SwipeToDismissBoxValue.StartToEnd -> Icons.Default.Visibility
        else -> null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(color)
            .padding(horizontal = 20.dp),
        contentAlignment = alignment
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeableTimelineItemWrapper(
    itemId: String,
    isBlurred: Boolean,
    onDelete: (String) -> Unit,
    content: @Composable (currentlyBlurred: Boolean) -> Unit
) {
    var unblurredUntil by remember(itemId) { mutableStateOf(0L) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(unblurredUntil) {
        while (unblurredUntil > System.currentTimeMillis()) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(500L)
        }
        now = System.currentTimeMillis()
    }

    val currentlyBlurred = isBlurred && (now >= unblurredUntil)

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { targetValue ->
            when (targetValue) {
                SwipeToDismissBoxValue.EndToStart -> {
                    onDelete(itemId)
                    true
                }
                SwipeToDismissBoxValue.StartToEnd -> {
                    if (isBlurred) {
                        unblurredUntil = System.currentTimeMillis() + 10_000L
                        now = System.currentTimeMillis()
                    }
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        },
        positionalThreshold = { totalDistance -> totalDistance * 0.25f }
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromEndToStart = true,
        enableDismissFromStartToEnd = isBlurred,
        backgroundContent = {
            SwipeToDismissBackground(dismissState)
        }
    ) {
        content(currentlyBlurred)
    }
}

@Composable
fun ImportProgressCard(
    isImporting: Boolean,
    progress: Float,
    statusText: String
) {
    if (!isImporting) return

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = statusText.ifBlank { "Audio verwerken..." },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkLight
                )
                Text(
                    text = "${(progress * 100).toInt()}%",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentBlue
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
        }
    }
}

