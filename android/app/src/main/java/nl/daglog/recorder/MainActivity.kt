package nl.daglog.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
}

@Composable
private fun DaglogScreen(archive: LocalArchive) {
    val context = LocalContext.current
    val snapshot by RecordingForegroundService.snapshot.collectAsState()
    val lastEvent by RecordingForegroundService.events.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var segments by remember { mutableStateOf(archive.loadSegments()) }
    var speakers by remember { mutableStateOf(archive.loadSpeakers()) }
    var searchQuery by remember { mutableStateOf("") }
    var playingEntryId by remember { mutableStateOf<String?>(null) }
    var pinEnabled by remember { mutableStateOf(PinStore.hasPin(context)) }
    var isLocked by remember { mutableStateOf(PinStore.hasPin(context)) }
    var pinModalMode by remember { mutableStateOf<PinMode?>(null) }
    val biometricSupported = remember { BiometricHelper.canAuthenticate(context) }
    var biometricEnabled by remember { mutableStateOf(PinStore.isBiometricEnabled(context)) }
    val appScope = rememberCoroutineScope()
    var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var updateDialogError by remember { mutableStateOf<String?>(null) }
    var showMicPermissionDialog by remember { mutableStateOf(false) }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var stopPlaybackRunnable by remember { mutableStateOf<Runnable?>(null) }

    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) {
            AppUpdater.checkForUpdate(archive)
        }
        if (found != null) {
            availableUpdate = found
        }
    }

    LaunchedEffect(lastEvent) {
        segments = archive.loadSegments()
        speakers = archive.loadSpeakers()
    }

    fun stopPlayback() {
        stopPlaybackRunnable?.let { mainHandler.removeCallbacks(it) }
        stopPlaybackRunnable = null
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        playingEntryId = null
    }

    fun playEntry(entry: TranscriptEntry) {
        if (playingEntryId == entry.id) {
            stopPlayback()
            return
        }
        stopPlayback()
        val file = archive.getAudioFile(entry.clipFileName)
        if (!file.exists()) return

        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                val startMs = (entry.offsetStartSec * 1000).toInt().coerceIn(0, (duration - 300).coerceAtLeast(0))
                seekTo(startMs)
                start()
            }
            mediaPlayer = mp
            playingEntryId = entry.id

            val spanMs = (((entry.offsetEndSec - entry.offsetStartSec).coerceAtLeast(2.0)) * 1000).toLong() + 350L
            val stopTask = Runnable { stopPlayback() }
            stopPlaybackRunnable = stopTask
            mainHandler.postDelayed(stopTask, spanMs)

            mp.setOnCompletionListener { stopPlayback() }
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

        if (hasMic) {
            startRecordingServiceSafely()
            return
        }

        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startRecordingServiceSafely()
        } else {
            RecordingForegroundService.setStatus("Microfoontoestemming vragen...")
            val launched = runCatching {
                permissionLauncher.launch(missing.toTypedArray())
                true
            }.getOrDefault(false)
            if (!launched) {
                showMicPermissionDialog = true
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
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = {
                            speakers = archive.loadSpeakers()
                            selectedTab = 3
                        },
                        colors = navColors,
                        icon = { Icon(Icons.Default.Folder, contentDescription = "Bestanden") },
                        label = { Text("Bestanden") }
                    )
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_daglog_logo),
                        contentDescription = "Daglog logo",
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Column {
                        Text(
                            text = "Daglog",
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
                IconButton(onClick = {
                    if (pinEnabled) isLocked = true else pinModalMode = PinMode.SETUP
                }) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = if (pinEnabled) "Vergrendel app" else "Stel toegangscode in",
                        tint = MutedZinc
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))

            when (selectedTab) {
                0 -> RecordTab(
                    snapshot = snapshot,
                    knownSpeakerCount = speakers.size,
                    chunkSeconds = archive.chunkSeconds,
                    onStart = { requestStart() },
                    onPause = { sendServiceAction(RecordingForegroundService.ACTION_PAUSE) },
                    onResume = { sendServiceAction(RecordingForegroundService.ACTION_RESUME) },
                    onStop = { sendServiceAction(RecordingForegroundService.ACTION_STOP) },
                    onFlushQueue = { sendServiceAction(RecordingForegroundService.ACTION_RETRY_FAILED) },
                    onCompactQueue = { sendServiceAction(RecordingForegroundService.ACTION_COMPACT_QUEUE) }
                )

                1 -> TimelineTab(
                    segments = segments,
                    speakers = speakers,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    playingEntryId = playingEntryId,
                    archive = archive,
                    onPlayEntry = { playEntry(it) }
                )

                2 -> SpeakersTab(
                    speakers = speakers,
                    segments = segments,
                    onRename = { id, newName ->
                        archive.renameSpeaker(id, newName)
                        speakers = archive.loadSpeakers()
                    },
                    onMerge = { sourceId, targetId ->
                        archive.mergeSpeakers(sourceId, targetId)
                        speakers = archive.loadSpeakers()
                        segments = archive.loadSegments()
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
                    onLockNow = { isLocked = true },
                    onRemovePin = {
                        PinStore.clearPin(context)
                        pinEnabled = false
                        biometricEnabled = true
                        isLocked = false
                    }
                )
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
                        onSuccess = { isLocked = false },
                        onError = { /* gebruiker kan alsnog beide pincodes invoeren */ }
                    )
                }
            } else null,
            onVerifyCode1 = { PinStore.verifyCode1(context, it) },
            onVerifyCode2 = { PinStore.verifyCode2(context, it) },
            onSavePins = { c1, c2 -> PinStore.savePins(context, c1, c2) },
            onUnlocked = { isLocked = false }
        )
    }

    pinModalMode?.let { mode ->
        PinLockScreen(
            mode = mode,
            isRecordingActive = snapshot.runState == RecorderRunState.RECORDING,
            onVerifyCode1 = { PinStore.verifyCode1(context, it) },
            onVerifyCode2 = { PinStore.verifyCode2(context, it) },
            onSavePins = { c1, c2 -> PinStore.savePins(context, c1, c2) },
            onUnlocked = {
                pinEnabled = true
                pinModalMode = null
            },
            onCancel = { pinModalMode = null }
        )
    }

    availableUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = { if (!downloadingUpdate) availableUpdate = null },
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
                        text = "Daglog ${update.versionName} (build #${update.versionCode}) staat klaar. Je gebruikt nu ${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE}).",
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
                                    AppUpdater.downloadApk(context, update.apkUrl) { pct ->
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
                    onClick = { availableUpdate = null }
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
                    text = "Android blokkeert de microfoon voor Daglog. Tik op 'Open instellingen' en zet Microfoon op 'Toestaan bij gebruik van app'.",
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
    snapshot: ServiceSnapshot,
    knownSpeakerCount: Int,
    chunkSeconds: Int,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onFlushQueue: () -> Unit,
    onCompactQueue: () -> Unit
) {
    val context = LocalContext.current
    val pm = remember { context.getSystemService(PowerManager::class.java) }
    val ignoringBattery = remember(snapshot.runState) {
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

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
                                    color = InkLight
                                )
                            }
                            else -> {
                                Text(
                                    text = "Luisteren naar bekende sprekers...",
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
                Spacer(modifier = Modifier.height(20.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (snapshot.queueCount >= 3) {
                        Button(
                            onClick = onCompactQueue,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                        ) {
                            Text("Bundel & verwerk wachtrij (${snapshot.queueCount})")
                        }
                        OutlinedButton(onClick = onFlushQueue) {
                            Text("Mislukte opnieuw proberen")
                        }
                    } else {
                        Button(
                            onClick = onFlushQueue,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                        ) {
                            Text("Mislukte opnieuw proberen (${snapshot.queueCount})")
                        }
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(16.dp))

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
                    text = "Zet batterijbesparing uit voor Daglog zodat Android de microfoon de hele dag door laat lopen met een vergrendeld scherm.",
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
private fun TimelineTab(
    segments: List<TranscriptEntry>,
    speakers: List<SpeakerInfo>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    playingEntryId: String?,
    archive: LocalArchive,
    onPlayEntry: (TranscriptEntry) -> Unit
) {
    val speakerMap = remember(speakers) { speakers.associateBy { it.id } }
    val filtered = remember(segments, searchQuery, speakerMap) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) segments
        else segments.filter { entry ->
            val spName = speakerMap[entry.speakerId]?.name ?: entry.speakerId
            entry.text.lowercase().contains(q) ||
                spName.lowercase().contains(q) ||
                entry.topic.lowercase().contains(q)
        }
    }

    val groupedByHour = remember(filtered) {
        filtered.groupBy { it.hourKey }.toSortedMap(compareByDescending { it })
    }

    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Zoek in gesprekken of op spreker...", color = MutedZinc) },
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
    Spacer(modifier = Modifier.height(12.dp))

    if (groupedByHour.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = if (segments.isEmpty()) "Nog geen opnames uitgeschreven" else "Geen resultaten gevonden",
                color = MutedZinc,
                fontSize = 14.sp
            )
        }
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        groupedByHour.forEach { (hourKey, entries) ->
            item(key = "hdr-$hourKey") {
                Text(
                    text = "${hourKey.substringBefore("T")} · ${LocalArchive.formatHourRange(hourKey)} (${entries.size})",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = MutedZinc,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                )
            }
            items(entries, key = { it.id }) { entry ->
                val sp = speakerMap[entry.speakerId]
                val hasAudio = archive.getAudioFile(entry.clipFileName).exists()
                val isPlaying = playingEntryId == entry.id

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = SurfaceCard,
                    border = GlassStroke,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(sp?.colorHex ?: 0xFF71717A))
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = sp?.name ?: entry.speakerId,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = InkLight
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = entry.startTimeIso.substringAfter("T").take(5),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = MutedZinc
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = entry.text,
                                fontSize = 14.sp,
                                color = InkLight
                            )
                        }

                        if (hasAudio) {
                            IconButton(onClick = { onPlayEntry(entry) }) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Stop" else "Luister fragment",
                                    tint = if (isPlaying) AccentBlue else InkLight
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeakersTab(
    speakers: List<SpeakerInfo>,
    segments: List<TranscriptEntry>,
    onRename: (String, String) -> Unit,
    onMerge: (String, String) -> Unit
) {
    val totalDurationSec = remember(segments) {
        segments.sumOf { (it.offsetEndSec - it.offsetStartSec).coerceAtLeast(1.0) }.coerceAtLeast(1.0)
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
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(Color(sp.colorHex))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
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
    onRemovePin: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(archive.serverUrl) }
    var serverStatus by remember { mutableStateOf<String?>(null) }
    var checkingServer by remember { mutableStateOf(false) }
    var audioMb by remember { mutableStateOf(archive.getTotalAudioBytes() / (1024f * 1024f)) }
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
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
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

    val files = remember {
        archive.transcriptsDir.listFiles()?.sortedByDescending { it.name } ?: emptyList()
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        text = if (pinEnabled) "Beveiligd met 2 codes (6 en 8 cijfers)." else "Stel 2 codes in (eerst 6, dan 8 cijfers) voor extra privacy.",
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
                            ) { Text("Stel 2 codes in") }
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
                                    text = "Ontgrendel met je vingerafdruk in plaats van beide pincodes.",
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
                        text = "Kies één of meerdere .m4a, .mp3, .wav, .ogg of .aac opnames uit een andere recorder-app om er scripts met sprekerherkenning van te maken.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        enabled = !importingAudio,
                        onClick = {
                            runCatching {
                                importLauncher.launch(arrayOf("audio/*"))
                            }.onFailure { err ->
                                importFeedback = "Kon bestandskiezer niet openen: ${(err.message ?: "probeer opnieuw").take(80)}"
                            }
                        },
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
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Staan er veel kleine blokken in de wachtrij door eerdere rate-limits? Tik op 'Bundel & verwerk' om ze automatisch samen te voegen tot blokken van ~10 min zodat ze snel uitgeschreven worden.",
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        if (queueCount >= 3) {
                            Button(
                                onClick = onCompactQueue,
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Bundel & verwerk wachtrij ($queueCount)")
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onRetryFailedQueue) {
                                Text("Mislukte opnieuw", fontSize = 12.sp)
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
                    Text("Server-URL voor transcriptie", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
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
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                archive.serverUrl = serverUrl
                                serverStatus = "Server-URL opgeslagen."
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                        ) {
                            Text("Opslaan")
                        }
                        OutlinedButton(
                            enabled = !checkingServer,
                            onClick = {
                                archive.serverUrl = serverUrl
                                checkingServer = true
                                serverStatus = "Verbinding testen..."
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        DaglogApiClient.checkHealth(serverUrl)
                                    }
                                    serverStatus = result
                                    checkingServer = false
                                }
                            }
                        ) {
                            Text(if (checkingServer) "Testen..." else "Test verbinding")
                        }
                    }
                    serverStatus?.let { msg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(msg, fontSize = 12.sp, color = MutedZinc)
                    }
                }
            }
        }

        item {
            var liveMode by remember { mutableStateOf(archive.liveSpeakerMode) }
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
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Snellere blokken (5 min)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Standaard elke 15 min (900s). Met deze optie aan elke 5 min (300s) zodat je nooit een grote wachtrij of rate-limit opbouwt.",
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                    }
                    Switch(
                        checked = liveMode,
                        onCheckedChange = {
                            liveMode = it
                            archive.liveSpeakerMode = it
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = AccentBlue,
                            uncheckedTrackColor = TrackColor
                        )
                    )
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
                        text = "Bij Automatisch kiest Daglog zelf de beste aangesloten microfoon (USB, Bluetooth-oortjes of bedrade headset).",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "auto" to "Automatisch",
                            "headset" to "Oortjes",
                            "builtin" to "Telefoon"
                        ).forEach { (id, label) ->
                            val active = selectedMicMode == id
                            if (active) {
                                Button(
                                    onClick = {
                                        selectedMicMode = id
                                        archive.micMode = id
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                                ) { Text(label, fontSize = 12.sp) }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        selectedMicMode = id
                                        archive.micMode = id
                                    }
                                ) { Text(label, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }

        item {
            var updateFeed by remember { mutableStateOf(archive.updateFeedUrl) }
            var updateStatus by remember { mutableStateOf<String?>(null) }
            var checkingUpdate by remember { mutableStateOf(false) }
            var foundUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
            var downloading by remember { mutableStateOf(false) }
            val uiHandler = remember { Handler(Looper.getMainLooper()) }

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
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = AccentBlue)
                        Column {
                            Text(
                                text = "Daglog versie ${BuildConfig.VERSION_NAME}",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = InkLight
                            )
                            Text(
                                text = "Build #${BuildConfig.VERSION_CODE} · past automatisch aan bij elke build",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MutedZinc
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Optionele update-feed (latest.json van je GitHub Release). Leeg laten gebruikt je server (/api/app-version).",
                        fontSize = 11.sp,
                        color = MutedZinc
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = updateFeed,
                        onValueChange = { updateFeed = it },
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
                        placeholder = { Text("https://github.com/naam/repo/releases/download/latest/latest.json", fontSize = 11.sp, color = MutedZinc) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !checkingUpdate && !downloading,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                            onClick = {
                                archive.updateFeedUrl = updateFeed
                                checkingUpdate = true
                                updateStatus = "Controleren op nieuwe versie..."
                                scope.launch {
                                    val info = withContext(Dispatchers.IO) {
                                        AppUpdater.checkForUpdate(archive)
                                    }
                                    checkingUpdate = false
                                    foundUpdate = info
                                    updateStatus = if (info != null) {
                                        "Update gevonden: ${info.versionName} (build #${info.versionCode})."
                                    } else {
                                        "Je hebt de nieuwste versie (${BuildConfig.VERSION_NAME} #${BuildConfig.VERSION_CODE})."
                                    }
                                }
                            }
                        ) {
                            Text(if (checkingUpdate) "Controleren..." else "Controleer updates", fontSize = 12.sp)
                        }
                        if (foundUpdate != null) {
                            OutlinedButton(
                                enabled = !downloading,
                                onClick = {
                                    val target = foundUpdate ?: return@OutlinedButton
                                    downloading = true
                                    updateStatus = "Update downloaden..."
                                    scope.launch {
                                        try {
                                            val file = withContext(Dispatchers.IO) {
                                                AppUpdater.downloadApk(context, target.apkUrl) { pct ->
                                                    uiHandler.post { updateStatus = "Downloaden... $pct%" }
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
                                }
                            ) {
                                Text("Installeer nu", fontSize = 12.sp)
                            }
                        }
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
