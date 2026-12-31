package nl.daglog.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
            DaglogTheme {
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
                data.data?.let { uri -> folderPickerResults.value = System.nanoTime() to uri }
            }
            REQ_PICK_AUDIO_FILES -> {
                val picked = mutableListOf<Uri>()
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { picked.add(it) }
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

@Composable
private fun DaglogScreen(archive: LocalArchive) {
    val context = LocalContext.current
    val appScope = rememberCoroutineScope()
    val snapshot by RecordingForegroundService.snapshot.collectAsState()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var selectedTab by remember { mutableIntStateOf(0) }
    var segments by remember { mutableStateOf(archive.loadSegments()) }
    var speakers by remember { mutableStateOf(archive.loadSpeakers()) }
    var searchQuery by remember { mutableStateOf("") }

    val playbackController = rememberAudioPlaybackController()

    var pinEnabled by remember { mutableStateOf(PinStore.hasPin(context)) }
    var isLocked by remember { mutableStateOf(PinStore.hasPin(context)) }
    var isDecoyMode by remember { mutableStateOf(false) }
    var pinModalMode by remember { mutableStateOf<PinMode?>(null) }
    val biometricSupported = remember { BiometricHelper.canAuthenticate(context) }
    var biometricEnabled by remember { mutableStateOf(PinStore.isBiometricEnabled(context)) }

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
                val restored = runCatching { SharedArchiveBackup.restoreIntoArchive(context, archive) }.getOrNull()
                runCatching { archive.repairSegmentsFromTranscripts() }
                runCatching { SharedArchiveBackup.syncAll(context, archive, forceScripts = false) }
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

    fun sendServiceAction(action: String) {
        runCatching {
            val intent = Intent(context, RecordingForegroundService::class.java).apply { this.action = action }
            context.startService(intent)
        }
    }

    val importManager = rememberImportManager(
        archive = archive,
        onTriggerQueue = { sendServiceAction(RecordingForegroundService.ACTION_FLUSH_QUEUE) },
        onArchiveUpdated = {
            segments = archive.loadSegments()
            speakers = archive.loadSpeakers()
            runBackupSyncAndRestore(showFeedback = false)
        }
    )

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

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val hasMic = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            refreshHeaderLocation()
            startRecordingServiceSafely()
        } else {
            RecordingForegroundService.setStatus("Microfoontoestemming is geweigerd. Sta deze toe in Instellingen.")
            showMicPermissionDialog = true
        }
    }

    fun requestStart() {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasLocation = LocationHelper.hasLocationPermission(context)
        val hasPhoneState = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        val hasCallLog = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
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
        val missing = perms.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            startRecordingServiceSafely()
        } else {
            if (!hasLocation) archive.askedLocationOnce = true
            if (needsPhonePrompt) archive.askedPhoneOnce = true
            RecordingForegroundService.setStatus(if (!hasMic) "Microfoontoestemming vragen..." else "Locatietoestemming vragen...")
            if (!runCatching { permissionLauncher.launch(missing.toTypedArray()); true }.getOrDefault(false)) {
                if (hasMic) startRecordingServiceSafely() else showMicPermissionDialog = true
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { playbackController.stopPlayback() }
    }

    fun syncPlaybackSpeaker(speakerId: String, newName: String) {
        playbackController.activePlayback?.let { pb ->
            val updated = segments.find { it.id == pb.entry.id }
            val name = speakers.find { it.id == (updated?.speakerId ?: pb.entry.speakerId) }?.name
            if (name != null) playbackController.activePlayback = pb.copy(entry = updated ?: pb.entry, speakerName = name)
        }
    }

    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = AccentBlue,
        selectedTextColor = AccentBlue,
        indicatorColor = AccentBlue.copy(alpha = 0.22f),
        unselectedIconColor = MutedZinc,
        unselectedTextColor = MutedZinc
    )

    Box(modifier = Modifier.fillMaxSize().background(BgCanvas)) {
        Box(modifier = Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0x2E0A84FF), Color.Transparent), Offset(220f, 180f), 780f)))
        Box(modifier = Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0x1C5E5CE6), Color.Transparent), Offset(920f, 1700f), 860f)))

        if (isDecoyMode && !isLocked) {
            DecoyScreen(onLock = { isLocked = true; isDecoyMode = false })
        } else {
            Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        playbackController.activePlayback?.let { pb ->
                            AudioPlaybackBar(
                                playback = pb,
                                isScrubbing = playbackController.isScrubbingAudio,
                                scrubTargetPosMs = playbackController.scrubTargetPosMs,
                                onTogglePlayPause = { playbackController.togglePlaybackPause() },
                                onScrubChange = { relMs ->
                                    playbackController.isScrubbingAudio = true
                                    playbackController.scrubTargetPosMs = (pb.rangeStartMs + relMs.toInt()).coerceIn(pb.rangeStartMs, pb.rangeEndMs)
                                },
                                onScrubFinished = {
                                    val target = playbackController.scrubTargetPosMs
                                    playbackController.isScrubbingAudio = false
                                    playbackController.seekPlaybackTo(target)
                                },
                                onClose = { playbackController.stopPlayback() }
                            )
                        }
                        Surface(color = Color(0xD81C1C1E), shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), border = BorderStroke(1.dp, GlassBorder)) {
                            NavigationBar(containerColor = Color.Transparent) {
                                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, colors = navColors, icon = { Icon(Icons.Default.Mic, "Opnemen") }, label = { Text("Opnemen") })
                                NavigationBarItem(selected = selectedTab == 1, onClick = { segments = archive.loadSegments(); speakers = archive.loadSpeakers(); selectedTab = 1 }, colors = navColors, icon = { Icon(Icons.Default.FormatListBulleted, "Tijdlijn") }, label = { Text("Tijdlijn") })
                                NavigationBarItem(selected = selectedTab == 2, onClick = { segments = archive.loadSegments(); speakers = archive.loadSpeakers(); selectedTab = 2 }, colors = navColors, icon = { Icon(Icons.Default.People, "Sprekers") }, label = { Text("Sprekers") })
                            }
                        }
                    }
                }
            ) { padding ->
                Column(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp, vertical = 14.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        if (selectedTab == 0) {
                            val headerLoc = snapshot.activeLocationLabel.ifBlank { currentLocationLabel }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { refreshHeaderLocation() }.padding(vertical = 4.dp, horizontal = 2.dp)
                            ) {
                                Icon(Icons.Default.LocationOn, "Huidige locatie", tint = AccentBlue, modifier = Modifier.size(18.dp))
                                Text(headerLoc.ifBlank { if (loadingLocation) "Locatie ophalen..." else "Locatie onbekend" }, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InkLight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Image(painterResource(R.drawable.ic_daglog_logo), "Mike Drop logo", modifier = Modifier.size(36.dp))
                                Column {
                                    Text("Mike Drop", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkLight)
                                    Text("v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MutedZinc)
                                }
                            }
                        }
                        IconButton(onClick = { if (pinEnabled) { isLocked = true; isDecoyMode = false } else pinModalMode = PinMode.SETUP }) {
                            Icon(Icons.Default.Lock, if (pinEnabled) "Vergrendel app" else "Stel pincode in (6 cijfers)", tint = MutedZinc)
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))

                    when (selectedTab) {
                        0 -> RecordTab(
                            archive = archive,
                            snapshot = snapshot,
                            knownSpeakerCount = speakers.size,
                            importManager = importManager,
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
                            activePlaybackEntryId = playbackController.activePlayback?.entry?.id,
                            isPlaybackPlaying = playbackController.activePlayback?.isPlaying == true,
                            archive = archive,
                            linkedBackupFolder = linkedBackupFolder,
                            onLinkBackupFolder = { importManager.launchBackupFolderPicker() },
                            onPlayEntry = { playbackController.playEntry(it, speakers, archive) },
                            loadingHourKey = playbackController.loadingHourKey,
                            onPlayHourGroup = { playbackController.playHourGroup(it) },
                            onRenameOrMergeSpeaker = { speakerId, newName ->
                                val msg = archive.renameOrMergeSpeaker(speakerId, newName)
                                speakers = archive.loadSpeakers(); segments = archive.loadSegments()
                                syncPlaybackSpeaker(speakerId, newName)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            },
                            onReassignSegmentSpeaker = { segmentId, targetName, explicitTargetId ->
                                val msg = archive.reassignSegmentSpeaker(segmentId, targetName, explicitTargetId)
                                speakers = archive.loadSpeakers(); segments = archive.loadSegments()
                                syncPlaybackSpeaker(segmentId, targetName)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            },
                            onArchiveUpdated = { speakers = archive.loadSpeakers(); segments = archive.loadSegments() }
                        )
                        2 -> SpeakersTab(
                            archive = archive,
                            speakers = speakers,
                            segments = segments,
                            onRename = { id, newName -> archive.renameOrMergeSpeaker(id, newName); speakers = archive.loadSpeakers(); segments = archive.loadSegments() },
                            onMerge = { sId, tId -> archive.mergeSpeakers(sId, tId); speakers = archive.loadSpeakers(); segments = archive.loadSegments() },
                            onPickAvatar = { id, uri ->
                                appScope.launch {
                                    val ok = withContext(Dispatchers.IO) { runCatching { archive.saveSpeakerAvatarFromUri(id, uri) }.getOrDefault(false) }
                                    if (ok) { speakers = archive.loadSpeakers(); Toast.makeText(context, "Profielfoto opgeslagen", Toast.LENGTH_SHORT).show() }
                                    else Toast.makeText(context, "Kon afbeelding niet opslaan", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onRemoveAvatar = { id -> archive.removeSpeakerAvatar(id); speakers = archive.loadSpeakers() },
                            onUpdateInfoCard = { id, card -> archive.updateSpeakerInfoCard(id, card); speakers = archive.loadSpeakers() }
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
                            onToggleBiometric = { enabled -> biometricEnabled = enabled; PinStore.setBiometricEnabled(context, enabled) },
                            onSetupPin = { pinModalMode = PinMode.SETUP },
                            onChangePin = { pinModalMode = PinMode.CHANGE },
                            onLockNow = { isLocked = true; isDecoyMode = false },
                            onRemovePin = { PinStore.clearPin(context); pinEnabled = false; biometricEnabled = true; isLocked = false; isDecoyMode = false },
                            linkedBackupFolder = linkedBackupFolder,
                            lastBackupLabel = lastBackupLabel,
                            backupFeedback = backupFeedback,
                            syncingBackup = syncingBackup,
                            onLinkBackupFolder = { importManager.launchBackupFolderPicker() },
                            onSyncBackupNow = { backupFeedback = "Back-up synchroniseren..."; runBackupSyncAndRestore(showFeedback = true) },
                            latestUpdate = latestUpdate,
                            onUpdateChanged = { info -> latestUpdate = info; if (info == null) availableUpdate = null },
                            loadingHourKey = playbackController.loadingHourKey,
                            onPlayHourGroup = { playbackController.playHourGroup(it) },
                            onBackToRecord = { selectedTab = 0 },
                            sharedImportManager = importManager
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
                { BiometricHelper.promptUnlock(activity, { isLocked = false; isDecoyMode = false }, {}) }
            } else null,
            onVerifyPin = { PinStore.verifyPin(context, it) },
            onSavePin = { PinStore.savePin(context, it) },
            onUnlocked = { isLocked = false; isDecoyMode = false },
            onDecoyUnlocked = { isLocked = false; isDecoyMode = true }
        )
    }

    pinModalMode?.let { mode ->
        PinLockScreen(
            mode = mode,
            isRecordingActive = snapshot.runState == RecorderRunState.RECORDING,
            onVerifyPin = { PinStore.verifyPin(context, it) },
            onSavePin = { PinStore.savePin(context, it) },
            onUnlocked = { pinEnabled = true; pinModalMode = null },
            onCancel = { pinModalMode = null }
        )
    }

    availableUpdate?.let { update ->
        UpdateDialog(
            update = update,
            downloadingUpdate = downloadingUpdate,
            downloadProgress = downloadProgress,
            updateDialogError = updateDialogError,
            onInstall = {
                downloadingUpdate = true; downloadProgress = 0; updateDialogError = null
                appScope.launch {
                    try {
                        val apkFile = withContext(Dispatchers.IO) { AppUpdater.downloadApk(context, update.apkUrl, update.apkFileName) { pct -> mainHandler.post { downloadProgress = pct } } }
                        downloadingUpdate = false
                        val err = AppUpdater.installApk(context, apkFile)
                        if (err != null) updateDialogError = err else availableUpdate = null
                    } catch (e: Exception) {
                        downloadingUpdate = false
                        updateDialogError = e.message ?: "Download mislukt."
                    }
                }
            },
            onDismiss = { dismissedUpdateCode = update.versionCode; availableUpdate = null }
        )
    }

    if (showMicPermissionDialog) {
        MicPermissionDialog(
            onDismiss = { showMicPermissionDialog = false },
            onOpenSettings = {
                showMicPermissionDialog = false
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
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
    importManager: ImportManager,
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
    val scrollState = rememberScrollState()
    val pm = remember { context.getSystemService(PowerManager::class.java) }
    val ignoringBattery = remember(snapshot.runState) { pm?.isIgnoringBatteryOptimizations(context.packageName) == true }

    var chunkSeconds by remember { mutableIntStateOf(archive.chunkSeconds) }
    var micMode by remember { mutableStateOf(archive.micMode) }
    var languageHint by remember { mutableStateOf(archive.languageHint) }
    var liveSpeakerMode by remember { mutableStateOf(archive.liveSpeakerMode) }
    var showQuickSettings by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = SurfaceCard), border = GlassStroke, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val statusIsError = snapshot.lastStatus.let {
                    it.startsWith("Kon ") || it.startsWith("Geef ") || it.startsWith("Opnameservice fout") ||
                        it.contains("geweigerd", ignoreCase = true) || it.contains("geblokkeerd", ignoreCase = true)
                }
                if (statusIsError) {
                    Surface(shape = RoundedCornerShape(12.dp), color = RecordRed.copy(alpha = 0.16f), border = BorderStroke(1.dp, RecordRed.copy(alpha = 0.45f)), modifier = Modifier.fillMaxWidth()) {
                        Text(snapshot.lastStatus, fontSize = 12.sp, color = InkLight, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                } else {
                    Text(snapshot.lastStatus, fontSize = 13.sp, color = MutedZinc)
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(RecordingForegroundService.formatTimer(snapshot.elapsedSeconds), fontSize = 48.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, color = InkLight)

                if (snapshot.runState == RecorderRunState.IDLE) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val chunkLabel = if (chunkSeconds >= 60) "${chunkSeconds / 60} min" else "${chunkSeconds}s"
                    Text("Automatische blokken van $chunkLabel · per uur gebundeld", fontSize = 12.sp, color = MutedZinc)
                } else {
                    Spacer(modifier = Modifier.height(6.dp))
                    val remMin = snapshot.nextChunkRemainingSec / 60L
                    val remSec = snapshot.nextChunkRemainingSec % 60L
                    Text("Volgend blok over %02d:%02d".format(remMin, remSec), fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AccentBlue)
                }

                if (snapshot.currentHourKey.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Uurblok ${LocalArchive.formatHourRange(snapshot.currentHourKey)}", fontSize = 12.sp, color = MutedZinc)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(if (snapshot.activeMicIsHeadset) Icons.Default.Headset else Icons.Default.Mic, null, tint = if (snapshot.activeMicIsHeadset) Color(0xFF30D158) else MutedZinc, modifier = Modifier.size(14.dp))
                    Text(if (snapshot.activeMicIsHeadset) "Oortjes / headset: ${snapshot.activeMicLabel}" else "Microfoon: ${snapshot.activeMicLabel}", fontSize = 11.sp, color = MutedZinc)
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
                    Surface(shape = RoundedCornerShape(14.dp), color = SurfaceInset, border = GlassStroke, modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                knownSpeakerCount == 0 -> Text("Live sprekerherkenning start zodra er sprekers in je lijst staan.", fontSize = 12.sp, color = MutedZinc)
                                snapshot.activeSpeakerName.isNotBlank() -> {
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(snapshot.activeSpeakerColorHex)))
                                            Text("Aan het woord: ${snapshot.activeSpeakerName}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkLight, maxLines = 1)
                                        }
                                        val badge = when {
                                            snapshot.isActiveSpeakerUnknown -> "Andere stem"
                                            snapshot.activeSpeakerConfidence.isNotBlank() -> "Live · ${snapshot.activeSpeakerConfidence}"
                                            else -> "Live"
                                        }
                                        Text(badge, fontSize = 11.sp, color = MutedZinc)
                                    }
                                }
                                else -> Text("Luisteren naar bekende sprekers (wisselt live)...", fontSize = 12.sp, color = MutedZinc)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (snapshot.runState == RecorderRunState.IDLE) {
                        Surface(onClick = onStart, shape = CircleShape, color = RecordRed, border = BorderStroke(3.dp, RecordRed.copy(alpha = 0.28f)), modifier = Modifier.size(88.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Mic, "Start opname", tint = Color.White, modifier = Modifier.size(34.dp)) }
                        }
                    } else {
                        Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(SurfaceInset).border(1.dp, GlassBorder, CircleShape).clickable { if (snapshot.runState == RecorderRunState.RECORDING) onPause() else onResume() }, contentAlignment = Alignment.Center) {
                            Icon(if (snapshot.runState == RecorderRunState.RECORDING) Icons.Default.Pause else Icons.Default.PlayArrow, "Pauzeer of hervat", tint = InkLight)
                        }
                        Box(modifier = Modifier.size(88.dp).clip(CircleShape).border(3.dp, InkLight.copy(alpha = 0.22f), CircleShape).padding(4.dp).clip(CircleShape).background(InkLight).clickable { onStop() }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Stop, "Stop opname", tint = BgCanvas, modifier = Modifier.size(30.dp))
                        }
                    }
                }

                if (snapshot.queueCount > 0) {
                    val queuedJobs = remember(snapshot.queueCount, snapshot.lastStatus) { archive.loadQueue() }
                    val hasFailed = queuedJobs.any { it.attempts > 0 || it.lastError.isNotBlank() }
                    val actionLabel = if (hasFailed) "Mislukte opnieuw proberen (${snapshot.queueCount})" else "Wachtrij verwerken (${snapshot.queueCount})"
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(onClick = onFlushQueue, colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)) {
                        Text(actionLabel)
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(onClick = { if (!importManager.isImporting) importManager.launchAudioPicker() }, shape = RoundedCornerShape(18.dp), color = SurfaceCard, border = GlassStroke, modifier = Modifier.weight(1f).height(50.dp)) {
                Row(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.UploadFile, "Upload audio", tint = InkLight, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (importManager.isImporting) "Importeren..." else "Upload audio", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = InkLight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Surface(onClick = { showQuickSettings = !showQuickSettings }, shape = RoundedCornerShape(18.dp), color = if (showQuickSettings) AccentBlue.copy(alpha = 0.22f) else SurfaceCard, border = if (showQuickSettings) BorderStroke(1.dp, AccentBlue.copy(alpha = 0.55f)) else GlassStroke, modifier = Modifier.weight(1f).height(50.dp)) {
                Row(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.Tune, "Instellingen", tint = if (showQuickSettings) AccentBlue else InkLight, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Instellingen", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (showQuickSettings) AccentBlue else InkLight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(if (showQuickSettings) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = if (showQuickSettings) AccentBlue else MutedZinc, modifier = Modifier.size(18.dp))
                }
            }
        }

        ImportProgressBar(manager = importManager)

        if (showQuickSettings) {
            Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = SurfaceCard), border = GlassStroke, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Button(onClick = { showQuickSettings = false; onOpenFilesTab() }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Folder, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Bestanden, back-up & instellingen", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Bloklengte per transcriptie", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkLight)
                        Surface(shape = RoundedCornerShape(12.dp), color = SurfaceInset, border = GlassStroke, modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Lock, null, tint = AccentBlue, modifier = Modifier.size(15.dp))
                                Text("Vast ingesteld op 15 minuten · wachtrij bundelt automatisch", fontSize = 12.sp, color = MutedZinc)
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Microfoon & oortjes", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkLight)
                        Text("Auto kiest de beste mic. Combi (experimenteel) probeert telefoon + headset tegelijk te mixen.", fontSize = 11.sp, color = MutedZinc)
                        val micOptions = listOf("auto", "headset", "builtin", "dual")
                        val normalizedMic = if (micMode == "device") "builtin" else micMode
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            micOptions.forEach { id ->
                                val selected = normalizedMic == id
                                Surface(onClick = { micMode = id; archive.micMode = id }, shape = RoundedCornerShape(12.dp), color = if (selected) AccentBlue else SurfaceInset, border = if (selected) null else GlassStroke, modifier = Modifier.weight(1f).height(42.dp)) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        when (id) {
                                            "auto" -> Text("Auto", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (selected) Color.White else MutedZinc)
                                            "headset" -> Icon(Icons.Default.Headset, "Oortjes", tint = if (selected) Color.White else MutedZinc, modifier = Modifier.size(18.dp))
                                            "builtin" -> Icon(Icons.Default.Smartphone, "Telefoon", tint = if (selected) Color.White else MutedZinc, modifier = Modifier.size(18.dp))
                                            else -> Text("Combi", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (selected) Color.White else MutedZinc)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Taal", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkLight)
                        val langOptions = listOf("nl" to "Nederlands", "en" to "Engels", "auto" to "Auto")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            langOptions.forEach { (code, label) ->
                                val selected = languageHint == code
                                Surface(onClick = { languageHint = code; archive.languageHint = code }, shape = RoundedCornerShape(10.dp), color = if (selected) AccentBlue else SurfaceInset, border = if (selected) null else GlassStroke, modifier = Modifier.weight(1f)) {
                                    Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (selected) Color.White else MutedZinc)
                                    }
                                }
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Snelle sprekermodus", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkLight)
                            Text("Beperkt blokken tot maximaal 5 min", fontSize = 11.sp, color = MutedZinc)
                        }
                        Switch(checked = liveSpeakerMode, onCheckedChange = { liveSpeakerMode = it; archive.liveSpeakerMode = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AccentBlue))
                    }
                }
            }
        }

        if (!ignoringBattery) {
            Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = SurfaceCard), border = GlassStroke, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BatteryChargingFull, null, tint = AccentBlue)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Nodig voor broekzak-opnames", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Zet batterijbesparing uit voor Mike Drop zodat Android de microfoon de hele dag door laat lopen met een vergrendeld scherm.", fontSize = 13.sp, color = MutedZinc)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply { data = Uri.parse("package:${context.packageName}") }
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


