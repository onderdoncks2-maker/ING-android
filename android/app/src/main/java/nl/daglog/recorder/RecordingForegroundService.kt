package nl.daglog.recorder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class RecorderRunState { IDLE, RECORDING, PAUSED }

data class ServiceSnapshot(
    val runState: RecorderRunState = RecorderRunState.IDLE,
    val elapsedSeconds: Long = 0L,
    val currentHourKey: String = "",
    val queueCount: Int = 0,
    val lastStatus: String = "Klaar om op te nemen",
    val currentLevel: Float = 0f,
    val currentDb: Int = 0,
    val peakDb: Int = 0,
    val activeSpeakerId: String = "",
    val activeSpeakerName: String = "",
    val activeSpeakerColorHex: Long = 0xFF0A84FF,
    val activeSpeakerConfidence: String = "",
    val isActiveSpeakerUnknown: Boolean = false,
    val waveformBars: List<Float> = List(28) { 0.08f },
    val nextChunkRemainingSec: Long = 900L,
    val lastExportedAudioPath: String = "",
    val activeMicLabel: String = "Telefoonmicrofoon",
    val activeMicIsHeadset: Boolean = false,
    val activeLocationLabel: String = ""
)

class RecordingForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var archive: LocalArchive
    private lateinit var audioDevices: AudioDeviceHelper
    private lateinit var callMonitor: PhoneCallMonitor
    private var recorder: MediaRecorder? = null
    private var dualRecorder: DualMicM4aRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var timerJob: Job? = null
    private var meterJob: Job? = null
    private var queueJob: Job? = null
    private var locationJob: Job? = null
    private var liveSpeakerJob: Job? = null

    private val recorderLock = Any()
    private var activeFile: File? = null
    private var activeStartMs: Long = 0L
    private var activeHourKey: String = ""
    private var activeChunkSeconds: Long = 0L
    private var totalElapsedSeconds: Long = 0L
    private var lastRequestFinishedMs: Long = 0L
    private var activeLocation: CapturedLocation = CapturedLocation()
    private var activeChunkLocation: CapturedLocation = CapturedLocation()
    private var pausedByCall: Boolean = false
    private var callResumeJob: Job? = null
    private var recoveryJob: Job? = null
    @Volatile
    private var isRotatingChunk: Boolean = false
    @Volatile
    private var pendingExportCount: Int = 0
    @Volatile
    private var lastLiveProbeAtMs: Long = 0L
    @Volatile
    private var liveRateLimitedUntilMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        archive = LocalArchive(this)
        audioDevices = AudioDeviceHelper(this) { info ->
            _snapshot.value = _snapshot.value.copy(
                activeMicLabel = info.label,
                activeMicIsHeadset = info.isHeadset
            )
        }
        callMonitor = PhoneCallMonitor(
            context = this,
            onCallStarted = { direction -> handlePhoneCallStarted(direction) },
            onCallEnded = { event -> handlePhoneCallEnded(event) }
        )
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_START -> startRecordingSession()
                ACTION_PAUSE -> pauseRecording()
                ACTION_RESUME -> resumeRecording()
                ACTION_STOP -> stopRecordingSession()
                ACTION_FLUSH_QUEUE -> triggerQueueWorker()
                ACTION_RETRY_FAILED -> retryFailedAndStartWorker()
                ACTION_COMPACT_QUEUE -> compactAndProcessQueue()
                ACTION_CLEAR_QUEUE -> clearQueue()
            }
        } catch (e: Throwable) {
            stopRecordingWithError("Opnameservice fout: ${(e.message ?: e.javaClass.simpleName).take(80)}")
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startRecordingSession() {
        if (_snapshot.value.runState == RecorderRunState.RECORDING) return

        if (!hasRecordPermission()) {
            _snapshot.value = _snapshot.value.copy(
                runState = RecorderRunState.IDLE,
                lastStatus = "Geef eerst microfoontoestemming aan Mike Drop."
            )
            stopSelf()
            return
        }

        val notification = buildNotification("Opname actief in achtergrond")
        val foregroundStarted = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Throwable) {
            val detail = "${e.javaClass.simpleName}: ${e.message ?: "geblokkeerd door Android"}".take(90)
            _snapshot.value = _snapshot.value.copy(
                runState = RecorderRunState.IDLE,
                lastStatus = "Kon achtergrondopname niet starten ($detail)"
            )
            false
        }

        if (!foregroundStarted) {
            stopSelf()
            return
        }

        acquireWakeLock()
        totalElapsedSeconds = 0L

        val selectedMic = runCatching {
            audioDevices.startMonitoring(archive.micMode)
        }.getOrElse {
            SelectedMicInfo(label = "Telefoonmicrofoon", isHeadset = false, device = null)
        }
        _snapshot.value = _snapshot.value.copy(
            activeMicLabel = selectedMic.label,
            activeMicIsHeadset = selectedMic.isHeadset
        )

        val started = startNewChunk(allowDual = true, stopOnFailure = true)
        if (!started) {
            return
        }

        audioDevices.isRecordingActive = true
        val initialStatus = if (dualRecorder?.isDualActive == true) {
            "Opname actief (Combi: telefoon + headset)"
        } else if (archive.micMode == "dual") {
            "Opname actief (teruggevallen op 1 microfoon)"
        } else {
            "Opname actief — veilig in broekzak"
        }
        clearLiveSpeaker()
        updateSnapshot(RecorderRunState.RECORDING, initialStatus)
        runCatching { callMonitor.start() }
        refreshLocationAsync()
        startLocationLoop()
        startTimerLoop()
        startMeterLoop()
        startLiveSpeakerLoop()
        triggerQueueWorker()
    }

    private fun handlePhoneCallStarted(direction: String) {
        if (_snapshot.value.runState != RecorderRunState.RECORDING) return
        callResumeJob?.cancel()
        recoveryJob?.cancel()
        pausedByCall = true
        audioDevices.isRecordingActive = false
        synchronized(recorderLock) {
            runCatching { dualRecorder?.pause() }
            runCatching { recorder?.pause() }
        }
        resetMeter()
        val label = when (direction) {
            "incoming" -> "Gepauzeerd tijdens inkomend telefoongesprek"
            "outgoing" -> "Gepauzeerd tijdens uitgaand telefoongesprek"
            else -> "Gepauzeerd tijdens telefoongesprek"
        }
        updateSnapshot(RecorderRunState.PAUSED, label)
        refreshNotification(label)
    }

    private fun handlePhoneCallEnded(event: CallEndedEvent) {
        val shouldResume = pausedByCall
        val callLocation = activeLocation
        scope.launch {
            // Geef Android kort de tijd om het gesprek in het bellogboek weg te schrijven
            delay(1_200L)
            val details = PhoneCallMonitor.lookupLatestCallLog(
                context = this@RecordingForegroundService,
                approxStartMs = event.startMs,
                fallbackDirection = event.direction
            )
            val finalDirection = details?.direction?.ifBlank { event.direction } ?: event.direction
            val finalNumber = details?.phoneNumber.orEmpty()
            val finalStartMs = if (details != null && details.startMs > 0L) details.startMs else event.startMs
            val finalEndMs = if (details != null && details.endMs >= finalStartMs) details.endMs else event.endMs

            runCatching {
                archive.appendPhoneCallEntry(
                    direction = finalDirection,
                    phoneNumber = finalNumber,
                    startMs = finalStartMs,
                    endMs = finalEndMs,
                    location = callLocation
                )
            }
            _events.value = System.currentTimeMillis()

            if (shouldResume && pausedByCall && _snapshot.value.runState == RecorderRunState.PAUSED) {
                pausedByCall = false
                callResumeJob?.cancel()
                callResumeJob = scope.launch {
                    delay(1_200L)
                    resumeRecording(statusMessage = "Opname hervat na telefoongesprek")
                }
            }
        }
    }

    private fun startLocationLoop() {
        locationJob?.cancel()
        locationJob = scope.launch {
            while (true) {
                delay(LOCATION_REFRESH_INTERVAL_MS)
                if (_snapshot.value.runState == RecorderRunState.RECORDING) {
                    refreshLocationAsync()
                }
            }
        }
    }

    private fun refreshLocationAsync() {
        scope.launch {
            val resolved = runCatching {
                LocationHelper.resolveCurrentLocation(this@RecordingForegroundService)
            }.getOrDefault(CapturedLocation())
            if (resolved.label.isNotBlank()) {
                activeLocation = resolved
                if (activeChunkLocation.label.isBlank()) {
                    activeChunkLocation = resolved
                }
                _snapshot.value = _snapshot.value.copy(activeLocationLabel = resolved.label)
            }
        }
    }

    private data class RecorderProfile(
        val audioSource: Int,
        val sampleRate: Int?,
        val bitRate: Int?,
        val resetAudioModeFirst: Boolean = false
    )

    private fun createMediaRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    private fun startNewChunk(allowDual: Boolean = true, stopOnFailure: Boolean = false): Boolean {
        val nowMs = System.currentTimeMillis()
        val hourKey = LocalArchive.hourKeyFor(nowMs)
        val fileName = "clip-${nowMs}.m4a"
        val outFile = archive.getAudioFile(fileName)
        runCatching { outFile.parentFile?.mkdirs() }

        if (allowDual && archive.micMode == "dual") {
            val pair = audioDevices.resolveDualMics()
            if (pair.hasBoth && pair.builtIn != null && pair.headset != null) {
                val candidate = DualMicM4aRecorder(
                    outputFile = outFile,
                    primaryDevice = pair.builtIn,
                    secondaryDevice = pair.headset,
                    primaryLabel = pair.builtInLabel,
                    secondaryLabel = pair.headsetLabel,
                    onStatusUpdate = { bothActive, label ->
                        _snapshot.value = _snapshot.value.copy(
                            activeMicLabel = label,
                            activeMicIsHeadset = bothActive
                        )
                    },
                    onUnexpectedStop = { reason ->
                        recoverRecorderAsync(
                            reason = "Combi-mic onderbroken ($reason) — doorgeschakeld op 1 microfoon",
                            allowDual = false
                        )
                    }
                )
                val res = candidate.start()
                if (res.started) {
                    synchronized(recorderLock) {
                        dualRecorder = candidate
                        recorder = null
                        activeFile = outFile
                        activeStartMs = nowMs
                        activeHourKey = hourKey
                        activeChunkSeconds = 0L
                        activeChunkLocation = activeLocation
                    }
                    _snapshot.value = _snapshot.value.copy(
                        activeMicLabel = res.detail,
                        activeMicIsHeadset = true
                    )
                    return true
                } else {
                    runCatching { if (outFile.exists() && outFile.length() == 0L) outFile.delete() }
                    _snapshot.value = _snapshot.value.copy(
                        activeMicLabel = "${pair.headsetLabel.ifBlank { pair.builtInLabel }} (1 mic actief)"
                    )
                }
            }
        }

        // Probeer eerst enkele-microfoon PCM+AAC recorder (geeft directe live stemherkenning via ringbuffer; valt bij fout direct terug op MediaRecorder)
        val bestMic = runCatching { audioDevices.resolveBestMic(archive.micMode) }.getOrNull()
        val singlePcmCandidate = DualMicM4aRecorder(
            outputFile = outFile,
            primaryDevice = bestMic?.device,
            secondaryDevice = null,
            primaryLabel = bestMic?.label ?: "Telefoonmicrofoon",
            secondaryLabel = "",
            onUnexpectedStop = { reason ->
                recoverRecorderAsync(
                    reason = "Microfoon automatisch hersteld ($reason)",
                    allowDual = false
                )
            }
        )
        val singlePcmRes = singlePcmCandidate.start()
        if (singlePcmRes.started) {
            synchronized(recorderLock) {
                dualRecorder = singlePcmCandidate
                recorder = null
                activeFile = outFile
                activeStartMs = nowMs
                activeHourKey = hourKey
                activeChunkSeconds = 0L
                activeChunkLocation = activeLocation
            }
            return true
        } else {
            runCatching { if (outFile.exists() && outFile.length() == 0L) outFile.delete() }
        }

        // Hogere spraakkwaliteit (24 kHz / 64 kbps AAC) behoudt stemklank en formanten beter voor sprekerherkenning
        val profiles = listOf(
            RecorderProfile(MediaRecorder.AudioSource.MIC, 24_000, 64_000, resetAudioModeFirst = false),
            RecorderProfile(MediaRecorder.AudioSource.MIC, 44_100, 64_000, resetAudioModeFirst = false),
            RecorderProfile(MediaRecorder.AudioSource.MIC, 16_000, 48_000, resetAudioModeFirst = true),
            RecorderProfile(MediaRecorder.AudioSource.DEFAULT, null, null, resetAudioModeFirst = true)
        )

        var lastError: Throwable? = null
        for (profile in profiles) {
            if (profile.resetAudioModeFirst) {
                runCatching { audioDevices.resetToNormalMode() }
            }
            var mr: MediaRecorder? = null
            try {
                mr = createMediaRecorder().apply {
                    setAudioSource(profile.audioSource)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    if (profile.sampleRate != null) setAudioSamplingRate(profile.sampleRate)
                    if (profile.bitRate != null) setAudioEncodingBitRate(profile.bitRate)
                    setOutputFile(outFile.absolutePath)
                    setOnErrorListener { _, what, extra ->
                        recoverRecorderAsync(
                            reason = "Microfoon automatisch hersteld (code $what/$extra)",
                            allowDual = false
                        )
                    }
                    prepare()
                    start()
                }
                synchronized(recorderLock) {
                    recorder = mr
                    dualRecorder = null
                    activeFile = outFile
                    activeStartMs = nowMs
                    activeHourKey = hourKey
                    activeChunkSeconds = 0L
                    activeChunkLocation = activeLocation
                }
                return true
            } catch (e: Throwable) {
                lastError = e
                runCatching { mr?.reset() }
                runCatching { mr?.release() }
                runCatching { if (outFile.exists() && outFile.length() == 0L) outFile.delete() }
            }
        }

        if (stopOnFailure) {
            val reason = (lastError?.message ?: lastError?.javaClass?.simpleName ?: "microfoon bezet").take(80)
            stopRecordingWithError("Kon microfoon niet starten: $reason")
        }
        return false
    }

    private suspend fun startNewChunkWithRetry(
        allowDual: Boolean = true,
        maxAttempts: Int = 5
    ): Boolean {
        val backoffMs = longArrayOf(0L, 450L, 1_000L, 2_000L, 3_500L)
        for (attempt in 0 until maxAttempts) {
            if (_snapshot.value.runState != RecorderRunState.RECORDING) return false
            val wait = backoffMs.getOrElse(attempt) { 3_500L }
            if (wait > 0L) {
                _snapshot.value = _snapshot.value.copy(
                    lastStatus = "Microfoon tijdelijk bezet — herprobeert (${attempt + 1}/$maxAttempts)..."
                )
                delay(wait)
            }
            if (_snapshot.value.runState != RecorderRunState.RECORDING) return false
            val useDual = allowDual && attempt == 0
            if (attempt >= 2) {
                runCatching { audioDevices.resetToNormalMode() }
            }
            if (startNewChunk(allowDual = useDual, stopOnFailure = false)) {
                return true
            }
        }
        stopRecordingWithError("Microfoon bleef geblokkeerd na $maxAttempts pogingen")
        return false
    }

    private fun recoverRecorderAsync(reason: String, allowDual: Boolean = false) {
        if (_snapshot.value.runState != RecorderRunState.RECORDING) return
        if (isRotatingChunk || recoveryJob?.isActive == true) return
        recoveryJob = scope.launch {
            if (_snapshot.value.runState != RecorderRunState.RECORDING || isRotatingChunk) return@launch
            isRotatingChunk = true
            audioDevices.isRecordingActive = false
            try {
                finishCurrentChunkAndQueue()
                delay(250L)
                if (_snapshot.value.runState == RecorderRunState.RECORDING) {
                    runCatching { audioDevices.applyRoutingBeforeChunkStart() }
                    if (startNewChunkWithRetry(allowDual = allowDual, maxAttempts = 5)) {
                        audioDevices.isRecordingActive = true
                        refreshLocationAsync()
                        updateSnapshot(RecorderRunState.RECORDING, reason)
                        refreshNotification("Opname actief — ${LocalArchive.formatHourRange(activeHourKey)}")
                    }
                }
            } finally {
                isRotatingChunk = false
                recoveryJob = null
            }
        }
    }

    private fun stopRecordingWithError(message: String) {
        timerJob?.cancel()
        meterJob?.cancel()
        locationJob?.cancel()
        liveSpeakerJob?.cancel()
        callResumeJob?.cancel()
        recoveryJob?.cancel()
        isRotatingChunk = false
        pausedByCall = false
        audioDevices.isRecordingActive = false
        runCatching { callMonitor.stop() }
        synchronized(recorderLock) {
            runCatching { dualRecorder?.stopAndRelease() }
            dualRecorder = null
            runCatching { recorder?.release() }
            recorder = null
            activeFile = null
        }
        activeLocation = CapturedLocation()
        activeChunkLocation = CapturedLocation()
        runCatching { audioDevices.stopMonitoring() }
        releaseWakeLock()
        resetMeter()
        clearLiveSpeaker()
        _snapshot.value = _snapshot.value.copy(activeLocationLabel = "")
        updateSnapshot(RecorderRunState.IDLE, message)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun finishCurrentChunkAndQueue() {
        val file: File?
        val startMs: Long
        val hourKey: String
        val chunkLoc: CapturedLocation
        val activeDual: DualMicM4aRecorder?
        val activeRec: MediaRecorder?

        synchronized(recorderLock) {
            file = activeFile
            startMs = activeStartMs
            hourKey = activeHourKey
            chunkLoc = if (activeChunkLocation.label.isNotBlank()) activeChunkLocation else activeLocation
            activeFile = null
            activeDual = dualRecorder
            dualRecorder = null
            activeRec = recorder
            recorder = null
        }

        if (activeDual != null) {
            runCatching { activeDual.stopAndRelease() }
        }

        if (activeRec != null) {
            runCatching { activeRec.setOnErrorListener(null) }
            runCatching { activeRec.stop() }
            runCatching { activeRec.release() }
        }

        if (file != null && file.exists() && file.length() > 1_000) {
            val durationSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(1.0)
            val iso = LocalArchive.formatUtcIso(startMs)
            val job = PendingAudioJob(
                id = UUID.randomUUID().toString(),
                dateKey = LocalArchive.dateKeyFor(startMs),
                hourKey = hourKey,
                clipFileName = file.name,
                startTimeIso = iso,
                durationSec = durationSec,
                locationLabel = chunkLoc.label,
                latitude = chunkLoc.latitude,
                longitude = chunkLoc.longitude
            )
            archive.enqueueJob(job)
            triggerQueueWorker()

            pendingExportCount++
            scope.launch {
                try {
                    val exported = runCatching {
                        SharedAudioStore.exportClip(this@RecordingForegroundService, file, startMs)
                    }.getOrNull()
                    if (exported != null) {
                        _snapshot.value = _snapshot.value.copy(
                            lastExportedAudioPath = exported.displayPath
                        )
                    }
                } finally {
                    pendingExportCount = (pendingExportCount - 1).coerceAtLeast(0)
                    stopSelfIfIdle()
                }
            }
        }
    }

    private suspend fun rotateChunk(reason: String) {
        if (isRotatingChunk) return
        isRotatingChunk = true
        audioDevices.isRecordingActive = false
        try {
            finishCurrentChunkAndQueue()
            // Korte rustpauze zodat Android audio-HAL de vorige opname volledig vrijgeeft
            delay(180L)
            if (_snapshot.value.runState == RecorderRunState.RECORDING) {
                runCatching { audioDevices.applyRoutingBeforeChunkStart() }
                if (startNewChunkWithRetry(allowDual = true, maxAttempts = 5)) {
                    audioDevices.isRecordingActive = true
                    refreshLocationAsync()
                    updateSnapshot(RecorderRunState.RECORDING, reason)
                }
            }
        } finally {
            isRotatingChunk = false
        }
    }

    private fun pauseRecording() {
        if (_snapshot.value.runState != RecorderRunState.RECORDING) return
        pausedByCall = false
        callResumeJob?.cancel()
        audioDevices.isRecordingActive = false
        synchronized(recorderLock) {
            runCatching { dualRecorder?.pause() }
            runCatching { recorder?.pause() }
        }
        resetMeter()
        updateSnapshot(RecorderRunState.PAUSED, "Opname gepauzeerd")
        refreshNotification("Opname gepauzeerd")
    }

    private fun resumeRecording(statusMessage: String = "Opname hervat") {
        if (_snapshot.value.runState != RecorderRunState.PAUSED) return
        pausedByCall = false
        val activeDual = synchronized(recorderLock) { dualRecorder }
        if (activeDual != null && activeDual.isActive) {
            runCatching { activeDual.resume() }
            audioDevices.isRecordingActive = true
            updateSnapshot(RecorderRunState.RECORDING, statusMessage)
            startMeterLoop()
            refreshNotification("Opname actief — ${LocalArchive.formatHourRange(activeHourKey)}")
            return
        }
        val resumed = synchronized(recorderLock) {
            recorder != null && runCatching { recorder?.resume() }.isSuccess
        }
        if (!resumed) {
            updateSnapshot(RecorderRunState.RECORDING, "Microfoon herstarten...")
            scope.launch {
                isRotatingChunk = true
                try {
                    finishCurrentChunkAndQueue()
                    delay(200L)
                    runCatching { audioDevices.applyRoutingBeforeChunkStart() }
                    if (startNewChunkWithRetry(allowDual = true, maxAttempts = 5)) {
                        audioDevices.isRecordingActive = true
                        updateSnapshot(RecorderRunState.RECORDING, statusMessage)
                        startMeterLoop()
                        refreshNotification("Opname actief — ${LocalArchive.formatHourRange(activeHourKey)}")
                    }
                } finally {
                    isRotatingChunk = false
                }
            }
            return
        }
        audioDevices.isRecordingActive = true
        updateSnapshot(RecorderRunState.RECORDING, statusMessage)
        startMeterLoop()
        refreshNotification("Opname actief — ${LocalArchive.formatHourRange(activeHourKey)}")
    }

    private fun stopRecordingSession() {
        timerJob?.cancel()
        meterJob?.cancel()
        locationJob?.cancel()
        liveSpeakerJob?.cancel()
        callResumeJob?.cancel()
        recoveryJob?.cancel()
        isRotatingChunk = false
        pausedByCall = false
        audioDevices.isRecordingActive = false
        runCatching { callMonitor.stop() }
        finishCurrentChunkAndQueue()
        activeLocation = CapturedLocation()
        activeChunkLocation = CapturedLocation()
        runCatching { audioDevices.stopMonitoring() }
        releaseWakeLock()
        resetMeter()
        clearLiveSpeaker()
        _snapshot.value = _snapshot.value.copy(activeLocationLabel = "")
        val remainingQ = archive.loadQueue().size
        if (remainingQ > 0 || queueJob?.isActive == true || pendingExportCount > 0) {
            val statusText = if (remainingQ > 0) {
                "Opname opgeslagen — verwerken ($remainingQ in wachtrij)..."
            } else {
                "Opname opslaan..."
            }
            updateSnapshot(RecorderRunState.IDLE, statusText)
            refreshNotification(statusText)
            triggerQueueWorker()
            stopSelfIfIdle()
        } else {
            updateSnapshot(RecorderRunState.IDLE, "Opname opgeslagen")
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
    }

    private fun stopSelfIfIdle() {
        if (_snapshot.value.runState == RecorderRunState.IDLE &&
            queueJob?.isActive != true &&
            pendingExportCount <= 0
        ) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
    }

    private fun startMeterLoop() {
        meterJob?.cancel()
        meterJob = scope.launch {
            val rolling = ArrayDeque<Float>(WAVEFORM_BAR_COUNT).apply {
                repeat(WAVEFORM_BAR_COUNT) { addLast(0.08f) }
            }
            while (true) {
                delay(100)
                if (_snapshot.value.runState != RecorderRunState.RECORDING || isRotatingChunk) {
                    continue
                }
                val rawAmp = synchronized(recorderLock) {
                    runCatching {
                        dualRecorder?.maxAmplitude ?: recorder?.maxAmplitude ?: 0
                    }.getOrDefault(0)
                }
                // Perceptual curve (sqrt) makes soft speech clearly visible while keeping loud peaks distinct
                val norm = (kotlin.math.sqrt((rawAmp.coerceIn(0, 28_000) / 28_000.0))).toFloat().coerceIn(0f, 1f)
                val barVal = norm.coerceAtLeast(0.08f)
                val ratio = (rawAmp.coerceAtLeast(1) / 32_767.0)
                val dbfs = 20.0 * kotlin.math.log10(ratio)
                val estDb = (92.0 + dbfs).toInt().coerceIn(25, 96)
                val nextPeak = maxOf(_snapshot.value.peakDb, estDb)
                if (rolling.size >= WAVEFORM_BAR_COUNT) rolling.removeFirst()
                rolling.addLast(barVal)
                _snapshot.value = _snapshot.value.copy(
                    currentLevel = norm,
                    currentDb = estDb,
                    peakDb = nextPeak,
                    waveformBars = rolling.toList()
                )
            }
        }
    }

    private fun resetMeter() {
        _snapshot.value = _snapshot.value.copy(
            currentLevel = 0f,
            currentDb = 0,
            peakDb = 0,
            waveformBars = List(WAVEFORM_BAR_COUNT) { 0.08f }
        )
    }

    private fun clearLiveSpeaker() {
        _snapshot.value = _snapshot.value.copy(
            activeSpeakerId = "",
            activeSpeakerName = "",
            activeSpeakerColorHex = 0xFF0A84FF,
            activeSpeakerConfidence = "",
            isActiveSpeakerUnknown = false
        )
    }

    private fun startLiveSpeakerLoop() {
        liveSpeakerJob?.cancel()
        lastLiveProbeAtMs = 0L
        liveSpeakerJob = scope.launch {
            while (true) {
                delay(1_500L)
                if (_snapshot.value.runState != RecorderRunState.RECORDING || isRotatingChunk) continue

                val pcmRec = synchronized(recorderLock) { dualRecorder } ?: continue
                val now = System.currentTimeMillis()
                val lastSpeech = pcmRec.lastSpeechTimestampMs

                // Reset active speaker banner na >10s stilte zodat oude spreker niet blijft hangen
                if (_snapshot.value.activeSpeakerName.isNotBlank() && lastSpeech > 0L && now - lastSpeech > 10_000L) {
                    clearLiveSpeaker()
                }

                if (now < liveRateLimitedUntilMs) continue
                if (lastSpeech == 0L || now - lastSpeech > 3_500L) continue

                val serverUrl = archive.serverUrl.trim()
                if (serverUrl.isBlank()) continue
                val speakers = archive.loadSpeakers()
                if (speakers.isEmpty()) continue

                val shiftReason = pcmRec.peekPendingProbeReason()
                val elapsed = now - lastLiveProbeAtMs
                val shouldProbe = if (shiftReason != null) elapsed >= 5_500L else elapsed >= 14_000L
                if (!shouldProbe) continue

                val wavBytes = pcmRec.exportRecentWavBytes(seconds = 3) ?: continue
                pcmRec.consumePendingProbeReason()
                lastLiveProbeAtMs = now

                val prevId = _snapshot.value.activeSpeakerId
                val prevName = _snapshot.value.activeSpeakerName

                val res = runCatching {
                    DaglogApiClient.identifyLiveSpeaker(
                        serverUrl = serverUrl,
                        wavBytes = wavBytes,
                        knownSpeakers = speakers,
                        previousSpeakerId = prevId,
                        previousSpeakerLabel = prevName
                    )
                }.getOrNull() ?: continue

                if (_snapshot.value.runState != RecorderRunState.RECORDING) continue
                if (res.rateLimited) {
                    liveRateLimitedUntilMs = System.currentTimeMillis() + (res.retryAfterSec.coerceAtLeast(15) * 1_000L)
                    continue
                }
                if (res.skippedCooldown) continue

                if (res.isSpeechDetected && res.speakerLabel.isNotBlank()) {
                    val matched = speakers.find {
                        it.id.equals(res.speakerId, ignoreCase = true) ||
                            it.name.equals(res.speakerLabel, ignoreCase = true)
                    }
                    val isUnknown = matched == null && res.speakerId.equals("unknown", ignoreCase = true)
                    _snapshot.value = _snapshot.value.copy(
                        activeSpeakerId = matched?.id ?: res.speakerId,
                        activeSpeakerName = matched?.name ?: res.speakerLabel,
                        activeSpeakerColorHex = matched?.colorHex ?: if (isUnknown) 0xFFFF9F0AL else 0xFF0A84FF,
                        activeSpeakerConfidence = res.confidence,
                        isActiveSpeakerUnknown = isUnknown
                    )
                    pcmRec.confirmBaselineZcr()

                    if (matched != null && matched.voiceProfile.isBlank() && res.voiceProfile.isNotBlank()) {
                        val updatedSpeakers = speakers.map {
                            if (it.id == matched.id) it.copy(voiceProfile = res.voiceProfile) else it
                        }
                        archive.saveSpeakersWithoutBackup(updatedSpeakers)
                        _events.value = System.currentTimeMillis()
                    }
                }
            }
        }
    }

    private fun currentMaxChunkSec(): Long = 900L

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (true) {
                delay(1_000)
                if (_snapshot.value.runState != RecorderRunState.RECORDING) continue

                totalElapsedSeconds++
                activeChunkSeconds++

                // Watchdog: herstel opname automatisch als de microfoon-thread onverwacht stopte
                if (!isRotatingChunk && recoveryJob?.isActive != true) {
                    val recorderDead = synchronized(recorderLock) {
                        val d = dualRecorder
                        val r = recorder
                        (d == null && r == null) || (d != null && !d.isActive)
                    }
                    if (recorderDead) {
                        recoverRecorderAsync("Opname automatisch hervat na microfoononderbreking", allowDual = false)
                        continue
                    }
                }

                // Ververs wake-lock periodiek bij lange opnamedagen
                if (totalElapsedSeconds % 1_800L == 0L) {
                    acquireWakeLock()
                }

                val nowHourKey = LocalArchive.hourKeyFor(System.currentTimeMillis())
                val maxChunkSec = currentMaxChunkSec()
                val remainingSec = (maxChunkSec - activeChunkSeconds).coerceAtLeast(0L)

                if (nowHourKey != activeHourKey) {
                    val finishedRange = LocalArchive.formatHourRange(activeHourKey)
                    rotateChunk("Uurblok $finishedRange afgerond")
                } else if (activeChunkSeconds >= maxChunkSec) {
                    val labelMin = (maxChunkSec / 60L).coerceAtLeast(1L)
                    rotateChunk("Blok van ${labelMin} min opgeslagen — wachtrij gestart")
                } else {
                    _snapshot.value = _snapshot.value.copy(
                        elapsedSeconds = totalElapsedSeconds,
                        currentHourKey = activeHourKey,
                        queueCount = archive.loadQueue().size,
                        nextChunkRemainingSec = remainingSec
                    )
                }

                if (totalElapsedSeconds % 10L == 0L) {
                    refreshNotification(
                        "Opname actief · ${LocalArchive.formatHourRange(activeHourKey)} · ${formatTimer(totalElapsedSeconds)}"
                    )
                }
            }
        }
    }

    private fun triggerQueueWorker() {
        if (queueJob?.isActive == true) return
        queueJob = scope.launch {
            while (true) {
                val preQueue = archive.loadQueue()
                if (preQueue.isEmpty()) break
                if (preQueue.size >= 2) {
                    val compacted = runCatching { AudioMerger.compactQueue(archive) }.getOrNull()
                    if (compacted != null && compacted.afterCount < compacted.beforeCount) {
                        _snapshot.value = _snapshot.value.copy(
                            queueCount = compacted.afterCount,
                            lastStatus = "Wachtrij automatisch gebundeld (${compacted.beforeCount} → ${compacted.afterCount} blok${if (compacted.afterCount == 1) "" else "ken"})"
                        )
                    }
                }
                val pending = archive.loadQueue().firstOrNull() ?: break
                val clipFile = archive.getAudioFile(pending.clipFileName)
                if (!clipFile.exists()) {
                    archive.removeJob(pending.id)
                    continue
                }

                // Verplichte pauze van minimaal 25 seconden tussen elk transcriptieverzoek (veilig onder 5/min)
                val elapsedSinceLast = System.currentTimeMillis() - lastRequestFinishedMs
                val waitMs = QUEUE_GAP_MS - elapsedSinceLast
                if (lastRequestFinishedMs > 0L && waitMs > 0L) {
                    var remainingGapSec = ((waitMs + 999L) / 1000L).toInt()
                    while (remainingGapSec > 0) {
                        _snapshot.value = _snapshot.value.copy(
                            queueCount = archive.loadQueue().size,
                            lastStatus = "Wachtrij-pauze: ${remainingGapSec}s voor volgend blok"
                        )
                        delay(1_000L)
                        remainingGapSec--
                    }
                }

                try {
                    val response = DaglogApiClient.transcribeClip(
                        serverUrl = archive.serverUrl,
                        audioFile = clipFile,
                        durationSec = pending.durationSec,
                        knownSpeakers = archive.loadSpeakers(),
                        languageHint = archive.languageHint
                    )
                    lastRequestFinishedMs = System.currentTimeMillis()
                    val added = archive.appendTranscribedResult(pending, response)
                    archive.removeJob(pending.id)
                    _events.value = System.currentTimeMillis()
                    val latestEntry = added.lastOrNull()
                    val latestSpeaker = latestEntry?.let { entry ->
                        archive.loadSpeakers().find { it.id == entry.speakerId }
                    }
                    val msg = if (added.isNotEmpty()) {
                        "${added.size} regels opgeslagen in ${LocalArchive.formatHourRange(pending.hourKey)}"
                    } else {
                        "Geen spraak in blok ${LocalArchive.formatHourRange(pending.hourKey)}"
                    }
                    _snapshot.value = _snapshot.value.copy(
                        queueCount = archive.loadQueue().size,
                        lastStatus = msg,
                        activeSpeakerId = latestSpeaker?.id ?: _snapshot.value.activeSpeakerId,
                        activeSpeakerName = latestSpeaker?.name ?: _snapshot.value.activeSpeakerName,
                        activeSpeakerColorHex = latestSpeaker?.colorHex ?: _snapshot.value.activeSpeakerColorHex,
                        activeSpeakerConfidence = if (latestSpeaker != null) "hoog" else _snapshot.value.activeSpeakerConfidence,
                        isActiveSpeakerUnknown = if (latestSpeaker != null) false else _snapshot.value.isActiveSpeakerUnknown
                    )
                } catch (e: RateLimitException) {
                    lastRequestFinishedMs = System.currentTimeMillis()
                    if (e.quotaType == "daily") {
                        val dailyMsg = e.message?.takeIf { it.isNotBlank() }
                            ?: "Daglimiet gratis modellen (429) bereikt — wacht op reset of voeg reservesleutels toe"
                        val updated = archive.loadQueue().map {
                            if (it.id == pending.id) {
                                it.copy(lastError = dailyMsg)
                            } else it
                        }
                        archive.saveQueue(updated)
                        _snapshot.value = _snapshot.value.copy(
                            queueCount = updated.size,
                            lastStatus = "$dailyMsg (${updated.size} in wachtrij)"
                        )
                        break
                    }
                    val nextAttempts = pending.attempts + 1
                    val baseRetrySec = maxOf(RATE_LIMIT_RETRY_SEC, e.retryAfterSec)
                    val retrySec = (baseRetrySec + (nextAttempts - 1).coerceIn(0, 5) * 30).coerceAtMost(300)
                    val updated = archive.loadQueue().map {
                        if (it.id == pending.id) {
                            it.copy(
                                attempts = nextAttempts,
                                lastError = "Minuutlimiet (429) — herprobeert over ${retrySec}s"
                            )
                        } else it
                    }
                    archive.saveQueue(updated)
                    if (nextAttempts >= MAX_RATE_LIMIT_ATTEMPTS) {
                        _snapshot.value = _snapshot.value.copy(
                            queueCount = updated.size,
                            lastStatus = "Rate-limit (429) na $nextAttempts pogingen — tik 'Wachtrij verwerken' (${updated.size} in wachtrij)"
                        )
                        break
                    }
                    var remainingRetrySec = retrySec
                    while (remainingRetrySec > 0) {
                        _snapshot.value = _snapshot.value.copy(
                            queueCount = updated.size,
                            lastStatus = "Minuutlimiet (429) — hervat over ${remainingRetrySec}s (${updated.size} in wachtrij)"
                        )
                        delay(1_000L)
                        remainingRetrySec--
                    }
                    continue
                } catch (e: Exception) {
                    lastRequestFinishedMs = System.currentTimeMillis()
                    // Bewaar in offline wachtrij en probeer later opnieuw
                    val updated = archive.loadQueue().map {
                        if (it.id == pending.id) {
                            it.copy(attempts = it.attempts + 1, lastError = e.message ?: "Offline")
                        } else it
                    }
                    archive.saveQueue(updated)
                    val reason = (e.message ?: "Offline").take(110)
                    _snapshot.value = _snapshot.value.copy(
                        queueCount = updated.size,
                        lastStatus = "$reason (${updated.size} in wachtrij)"
                    )
                    break
                }
            }
            queueJob = null
            stopSelfIfIdle()
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Daglog::MicWakeLock").apply {
                setReferenceCounted(false)
                acquire(14 * 60 * 60 * 1000L) // tot 14 uur veilig
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Mike Drop achtergrondopname",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Houdt de microfoon actief terwijl je telefoon vergrendeld is."
                }
                val nm = getSystemService(NotificationManager::class.java)
                nm?.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RecordingForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val isPaused = _snapshot.value.runState == RecorderRunState.PAUSED
        val toggleIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, RecordingForegroundService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Mike Drop")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, if (isPaused) "Hervat" else "Pauzeer", toggleIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun refreshNotification(text: String) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun updateSnapshot(state: RecorderRunState, status: String) {
        val remainingSec = (currentMaxChunkSec() - activeChunkSeconds).coerceAtLeast(0L)
        _snapshot.value = _snapshot.value.copy(
            runState = state,
            elapsedSeconds = totalElapsedSeconds,
            currentHourKey = activeHourKey,
            queueCount = archive.loadQueue().size,
            lastStatus = status,
            nextChunkRemainingSec = remainingSec
        )
    }

    override fun onDestroy() {
        timerJob?.cancel()
        meterJob?.cancel()
        locationJob?.cancel()
        liveSpeakerJob?.cancel()
        callResumeJob?.cancel()
        recoveryJob?.cancel()
        audioDevices.isRecordingActive = false
        runCatching { callMonitor.stop() }
        audioDevices.stopMonitoring()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    private fun retryFailedAndStartWorker() {
        scope.launch {
            val reset = archive.loadQueue().map {
                it.copy(attempts = 0, lastError = "")
            }
            if (reset.isNotEmpty()) {
                archive.saveQueue(reset)
                val compacted = runCatching { AudioMerger.compactQueue(archive) }.getOrNull()
                val afterCount = compacted?.afterCount ?: reset.size
                _snapshot.value = _snapshot.value.copy(
                    queueCount = afterCount,
                    lastStatus = if (compacted != null && compacted.afterCount < compacted.beforeCount) {
                        "Wachtrij automatisch samengevoegd (${compacted.beforeCount} → ${compacted.afterCount} blok${if (compacted.afterCount == 1) "" else "ken"}). Verwerken..."
                    } else {
                        "Wachtrij verwerken ($afterCount)..."
                    }
                )
            }
            triggerQueueWorker()
        }
    }

    private fun compactAndProcessQueue() {
        scope.launch {
            _snapshot.value = _snapshot.value.copy(
                lastStatus = "Kleine wachtrijblokken worden gebundeld..."
            )
            val result = AudioMerger.compactQueue(archive)
            _snapshot.value = _snapshot.value.copy(
                queueCount = result.afterCount,
                lastStatus = if (result.beforeCount > result.afterCount) {
                    "Wachtrij gebundeld: ${result.beforeCount} → ${result.afterCount} blokken. Transcriptie gestart..."
                } else {
                    "Wachtrij gecontroleerd (${result.afterCount} blokken). Transcriptie gestart..."
                }
            )
            triggerQueueWorker()
        }
    }

    private fun clearQueue() {
        queueJob?.cancel()
        archive.saveQueue(emptyList())
        _snapshot.value = _snapshot.value.copy(
            queueCount = 0,
            lastStatus = "Wachtrij geleegd"
        )
    }

    companion object {
        const val CHANNEL_ID = "daglog_recording_channel"
        const val NOTIFICATION_ID = 1001
        const val WAVEFORM_BAR_COUNT = 28
        private const val QUEUE_GAP_MS = 25_000L
        private const val LOCATION_REFRESH_INTERVAL_MS = 60_000L
        private const val RATE_LIMIT_RETRY_SEC = 60
        private const val MAX_RATE_LIMIT_ATTEMPTS = 12
        const val ACTION_START = "nl.daglog.recorder.START"
        const val ACTION_PAUSE = "nl.daglog.recorder.PAUSE"
        const val ACTION_RESUME = "nl.daglog.recorder.RESUME"
        const val ACTION_STOP = "nl.daglog.recorder.STOP"
        const val ACTION_FLUSH_QUEUE = "nl.daglog.recorder.FLUSH_QUEUE"
        const val ACTION_RETRY_FAILED = "nl.daglog.recorder.RETRY_FAILED"
        const val ACTION_COMPACT_QUEUE = "nl.daglog.recorder.COMPACT_QUEUE"
        const val ACTION_CLEAR_QUEUE = "nl.daglog.recorder.CLEAR_QUEUE"

        private val _snapshot = MutableStateFlow(ServiceSnapshot())
        val snapshot: StateFlow<ServiceSnapshot> = _snapshot

        private val _events = MutableStateFlow(0L)
        val events: StateFlow<Long> = _events

        fun setStatus(message: String) {
            _snapshot.value = _snapshot.value.copy(lastStatus = message)
        }

        fun formatTimer(seconds: Long): String {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val s = seconds % 60
            return "%02d:%02d:%02d".format(h, m, s)
        }
    }
}
