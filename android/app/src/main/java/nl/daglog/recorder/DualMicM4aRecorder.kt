package nl.daglog.recorder

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

data class DualMicStartResult(
    val started: Boolean,
    val detail: String
)

/**
 * PCM-naar-AAC (.m4a) opnamemodule met ondersteuning voor zowel dubbele microfoon
 * (telefoonmicrofoon + headset/USB-mic gemixt in real-time) als enkele microfoon.
 * Houdt tevens een 4-seconden ringbuffer van live PCM-audio bij zodat tijdens het opnemen
 * direct korte stemfragmenten kunnen worden herkend zonder de opname te onderbreken.
 */
class DualMicM4aRecorder(
    private val outputFile: File,
    private val primaryDevice: AudioDeviceInfo? = null,
    private val secondaryDevice: AudioDeviceInfo? = null,
    private val primaryLabel: String = "Telefoonmicrofoon",
    private val secondaryLabel: String = "",
    private val sampleRate: Int = 24_000,
    private val bitRate: Int = 64_000,
    private val onStatusUpdate: ((bothActive: Boolean, label: String) -> Unit)? = null,
    private val onUnexpectedStop: ((reason: String) -> Unit)? = null
) {
    private var primaryRecord: AudioRecord? = null
    private var secondaryRecord: AudioRecord? = null
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var muxerTrackIndex = -1
    private var muxerStarted = false

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val latestPeak = AtomicInteger(0)
    private var workerThread: Thread? = null

    // 4-seconden ringbuffer + real-time spraak/stemwissel-detectie voor live sprekerherkenning
    private val ringCapacity = sampleRate * 4
    private val ringBuffer = ShortArray(ringCapacity)
    private var ringWritePos = 0
    private var ringTotalSamples = 0L
    private val ringLock = Any()

    private val lastSpeechAtMs = AtomicLong(0L)
    @Volatile
    private var pendingProbeReason: String? = null
    private var baselineZcr = 0f
    private var smoothedZcr = 0f
    private var shiftAccumMs = 0L
    private var lastFrameCheckMs = 0L

    val isActive: Boolean
        get() = running.get() && (workerThread?.isAlive == true)

    val isDualActive: Boolean
        get() = secondaryDevice != null && secondaryRecord != null

    val lastSpeechTimestampMs: Long
        get() = lastSpeechAtMs.get()

    val maxAmplitude: Int
        get() = latestPeak.getAndSet(0)

    fun peekPendingProbeReason(): String? = pendingProbeReason

    fun consumePendingProbeReason() {
        pendingProbeReason = null
    }

    fun confirmBaselineZcr() {
        if (smoothedZcr > 0f) {
            baselineZcr = smoothedZcr
        }
    }

    fun exportRecentWavBytes(seconds: Int = 3): ByteArray? {
        val wantedSamples = (sampleRate * seconds).coerceIn(sampleRate, ringCapacity)
        val rawSamples: ShortArray
        synchronized(ringLock) {
            val avail = minOf(ringTotalSamples, wantedSamples.toLong()).toInt()
            if (avail < sampleRate / 2) return null
            rawSamples = ShortArray(avail)
            val startPos = (ringWritePos - avail + ringCapacity) % ringCapacity
            val firstPart = minOf(avail, ringCapacity - startPos)
            System.arraycopy(ringBuffer, startPos, rawSamples, 0, firstPart)
            if (firstPart < avail) {
                System.arraycopy(ringBuffer, 0, rawSamples, firstPart, avail - firstPart)
            }
        }

        // Downsample 2:1 (24kHz -> 12kHz) houdt spraak en stemklank scherp maar halveert uploadtijd (~72 KB)
        val downRate = sampleRate / 2
        val outCount = rawSamples.size / 2
        if (outCount <= 0) return null
        val dataBytes = outCount * 2
        val out = ByteArrayOutputStream(44 + dataBytes)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataBytes)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1) // AudioFormat = PCM
        header.putShort(1) // NumChannels = 1
        header.putInt(downRate) // SampleRate
        header.putInt(downRate * 2) // ByteRate
        header.putShort(2) // BlockAlign
        header.putShort(16) // BitsPerSample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes)
        out.write(header.array())

        val pcmBuf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until outCount) {
            val s0 = rawSamples[i * 2].toInt()
            val s1 = rawSamples[i * 2 + 1].toInt()
            pcmBuf.putShort(((s0 + s1) / 2).toShort())
        }
        out.write(pcmBuf.array())
        return out.toByteArray()
    }

    @SuppressLint("MissingPermission")
    fun start(): DualMicStartResult {
        if (running.get()) return DualMicStartResult(true, "Al actief")

        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) {
            return DualMicStartResult(false, "Ongeldige audiobuffer")
        }
        val bufferBytes = maxOf(minBufBytes * 2, 4096)

        val pRec = createAudioRecord(MediaRecorder.AudioSource.MIC, primaryDevice, bufferBytes)
            ?: return DualMicStartResult(false, "Kon microfoon niet openen")

        val wantDual = secondaryDevice != null
        val sRec = if (wantDual) {
            createAudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, secondaryDevice, bufferBytes)
                ?: createAudioRecord(MediaRecorder.AudioSource.MIC, secondaryDevice, bufferBytes)
                ?: createAudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, secondaryDevice, bufferBytes)
        } else null

        if (wantDual && sRec == null) {
            runCatching { pRec.release() }
            return DualMicStartResult(false, "Android blokkeert gelijktijdige tweede microfoon")
        }

        val enc: MediaCodec
        val mx: MediaMuxer
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()

            outputFile.parentFile?.mkdirs()
            mx = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Throwable) {
            runCatching { pRec.release() }
            runCatching { sRec?.release() }
            return DualMicStartResult(false, "AAC-encoder fout: ${e.message ?: "onbekend"}")
        }

        try {
            pRec.startRecording()
            sRec?.startRecording()
            if (pRec.recordingState != AudioRecord.RECORDSTATE_RECORDING ||
                (sRec != null && sRec.recordingState != AudioRecord.RECORDSTATE_RECORDING)
            ) {
                throw IllegalStateException("Microfoon kon niet starten")
            }
        } catch (e: Throwable) {
            runCatching { pRec.stop() }
            runCatching { pRec.release() }
            runCatching { sRec?.stop() }
            runCatching { sRec?.release() }
            runCatching { enc.stop() }
            runCatching { enc.release() }
            runCatching { mx.release() }
            runCatching { if (outputFile.exists()) outputFile.delete() }
            return DualMicStartResult(false, e.message ?: "Opname geweigerd door toestel")
        }

        primaryRecord = pRec
        secondaryRecord = sRec
        codec = enc
        muxer = mx
        muxerTrackIndex = -1
        muxerStarted = false
        synchronized(ringLock) {
            ringWritePos = 0
            ringTotalSamples = 0L
        }
        lastSpeechAtMs.set(0L)
        pendingProbeReason = null
        baselineZcr = 0f
        smoothedZcr = 0f
        shiftAccumMs = 0L
        lastFrameCheckMs = 0L
        paused.set(false)
        running.set(true)

        val thread = Thread({ runCaptureAndEncodeLoop() }, "MikeDrop-PcmMic")
        workerThread = thread
        thread.start()

        val label = if (sRec != null) "Combi: $primaryLabel + $secondaryLabel" else primaryLabel
        return DualMicStartResult(true, label)
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        source: Int,
        preferred: AudioDeviceInfo?,
        bufferBytes: Int
    ): AudioRecord? {
        return runCatching {
            val rec = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return null
            }
            if (preferred != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                rec.setPreferredDevice(preferred)
            }
            rec
        }.getOrNull()
    }

    fun pause() {
        paused.set(true)
        latestPeak.set(0)
    }

    fun resume() {
        paused.set(false)
    }

    fun stopAndRelease() {
        running.set(false)
        paused.set(false)
        runCatching { primaryRecord?.stop() }
        runCatching { secondaryRecord?.stop() }
        runCatching { workerThread?.join(2_500L) }
        workerThread = null
        runCatching { primaryRecord?.release() }
        runCatching { secondaryRecord?.release() }
        primaryRecord = null
        secondaryRecord = null
        latestPeak.set(0)
    }

    private fun runCaptureAndEncodeLoop() {
        val pRec = primaryRecord ?: return
        val sRec = secondaryRecord
        val enc = codec ?: return
        val mx = muxer ?: return

        val frameSamples = 1024 // ~42.6 ms at 24 kHz
        val pBuf = ShortArray(frameSamples)
        val sBuf = if (sRec != null) ShortArray(frameSamples) else ShortArray(0)
        val mixedShorts = ShortArray(frameSamples)
        val mixedBytes = ByteArray(frameSamples * 2)
        val byteWrapper = ByteBuffer.wrap(mixedBytes).order(ByteOrder.LITTLE_ENDIAN)
        val bufferInfo = MediaCodec.BufferInfo()

        var totalSamplesEncoded = 0L
        var consecutivePrimarySilent = 0
        var consecutiveSecondarySilent = 0
        var notifiedFallback = false

        try {
            while (running.get()) {
                val pRead = pRec.read(pBuf, 0, frameSamples, AudioRecord.READ_BLOCKING)
                val sRead = if (sRec != null) {
                    runCatching {
                        sRec.read(sBuf, 0, frameSamples, AudioRecord.READ_NON_BLOCKING)
                    }.getOrDefault(0)
                } else 0

                if (pRead <= 0 && sRead <= 0) {
                    if (!running.get()) break
                    Thread.sleep(10L)
                    continue
                }

                if (paused.get()) {
                    latestPeak.set(0)
                    continue
                }

                val count = maxOf(pRead.coerceAtLeast(0), sRead.coerceAtLeast(0)).coerceAtMost(frameSamples)
                if (count <= 0) continue

                val pGain: Float
                val sGain: Float
                if (sRec != null) {
                    var pFramePeak = 0
                    var sFramePeak = 0
                    for (i in 0 until count) {
                        if (i < pRead) {
                            val a = abs(pBuf[i].toInt())
                            if (a > pFramePeak) pFramePeak = a
                        }
                        if (i < sRead) {
                            val a = abs(sBuf[i].toInt())
                            if (a > sFramePeak) sFramePeak = a
                        }
                    }

                    if (pFramePeak <= 8) consecutivePrimarySilent++ else consecutivePrimarySilent = 0
                    if (sRead <= 0 || sFramePeak <= 8) consecutiveSecondarySilent++ else consecutiveSecondarySilent = 0

                    val pSilent = consecutivePrimarySilent > 45
                    val sSilent = consecutiveSecondarySilent > 45

                    if (!notifiedFallback && (pSilent || sSilent) && !(pSilent && sSilent)) {
                        notifiedFallback = true
                        if (sSilent) {
                            onStatusUpdate?.invoke(false, "$primaryLabel (2e mic gedempt door Android)")
                        } else {
                            onStatusUpdate?.invoke(false, "$secondaryLabel (telefoonmic gedempt door Android)")
                        }
                    } else if (notifiedFallback && !pSilent && !sSilent) {
                        notifiedFallback = false
                        onStatusUpdate?.invoke(true, "Combi: $primaryLabel + $secondaryLabel")
                    }

                    pGain = when {
                        pSilent -> 0f
                        sSilent -> 1.0f
                        else -> 0.72f
                    }
                    sGain = when {
                        sSilent -> 0f
                        pSilent -> 1.0f
                        else -> 0.72f
                    }
                } else {
                    pGain = 1.0f
                    sGain = 0f
                }

                var framePeak = 0
                var zeroCrossings = 0
                var prevSign = 0
                for (i in 0 until count) {
                    val ps = if (i < pRead) pBuf[i].toInt() else 0
                    val ss = if (sRec != null && i < sRead) sBuf[i].toInt() else 0
                    val sum = if (sRec != null) {
                        (ps * pGain + ss * sGain).toInt().coerceIn(-32_768, 32_767)
                    } else {
                        ps
                    }
                    mixedShorts[i] = sum.toShort()
                    val mag = abs(sum)
                    if (mag > framePeak) framePeak = mag
                    val sign = if (sum > 80) 1 else if (sum < -80) -1 else 0
                    if (sign != 0) {
                        if (prevSign != 0 && sign != prevSign) {
                            zeroCrossings++
                        }
                        prevSign = sign
                    }
                }

                val prevPeak = latestPeak.get()
                if (framePeak > prevPeak) {
                    latestPeak.set(framePeak)
                }

                // Append to 4s ring buffer for instant speaker identification
                synchronized(ringLock) {
                    val firstChunk = minOf(count, ringCapacity - ringWritePos)
                    System.arraycopy(mixedShorts, 0, ringBuffer, ringWritePos, firstChunk)
                    if (firstChunk < count) {
                        System.arraycopy(mixedShorts, firstChunk, ringBuffer, 0, count - firstChunk)
                    }
                    ringWritePos = (ringWritePos + count) % ringCapacity
                    ringTotalSamples += count
                }

                // Track voice activity onset & ZCR timbre transitions locally
                val nowMs = System.currentTimeMillis()
                if (framePeak >= 620) {
                    val prevSpeechMs = lastSpeechAtMs.getAndSet(nowMs)
                    val zcr = zeroCrossings.toFloat() / count.coerceAtLeast(1)
                    if (zcr > 0f) {
                        smoothedZcr = if (smoothedZcr > 0f) smoothedZcr * 0.82f + zcr * 0.18f else zcr
                    }
                    if (prevSpeechMs == 0L || nowMs - prevSpeechMs >= 1_100L) {
                        pendingProbeReason = "speech_start"
                        if (zcr > 0f) baselineZcr = zcr
                        shiftAccumMs = 0L
                    } else if (baselineZcr > 0f && smoothedZcr > 0f) {
                        val relDiff = abs(smoothedZcr - baselineZcr) / baselineZcr
                        val dt = if (lastFrameCheckMs > 0L) (nowMs - lastFrameCheckMs).coerceIn(10L, 120L) else 42L
                        if (relDiff > 0.28f) {
                            shiftAccumMs += dt
                            if (shiftAccumMs >= 420L) {
                                pendingProbeReason = "voice_shift"
                                baselineZcr = smoothedZcr
                                shiftAccumMs = 0L
                            }
                        } else {
                            shiftAccumMs = (shiftAccumMs - dt).coerceAtLeast(0L)
                        }
                    }
                    lastFrameCheckMs = nowMs
                }

                byteWrapper.clear()
                for (i in 0 until count) {
                    byteWrapper.putShort(mixedShorts[i])
                }
                val bytesToWrite = count * 2
                val ptsUs = (totalSamplesEncoded * 1_000_000L) / sampleRate
                totalSamplesEncoded += count

                queuePcmToEncoder(enc, mixedBytes, bytesToWrite, ptsUs, endOfStream = false)
                drainEncoder(enc, mx, bufferInfo, endOfStream = false)
            }

            // Signal EOS and drain remaining AAC frames
            val finalPtsUs = (totalSamplesEncoded * 1_000_000L) / sampleRate
            queuePcmToEncoder(enc, mixedBytes, 0, finalPtsUs, endOfStream = true)
            drainEncoder(enc, mx, bufferInfo, endOfStream = true)
        } catch (e: Throwable) {
            val wasRunning = running.getAndSet(false)
            if (wasRunning) {
                onUnexpectedStop?.invoke(e.message ?: e.javaClass.simpleName)
            }
        } finally {
            runCatching { enc.stop() }
            runCatching { enc.release() }
            codec = null
            if (muxerStarted) {
                runCatching { mx.stop() }
            }
            runCatching { mx.release() }
            muxer = null
            muxerStarted = false
            muxerTrackIndex = -1
        }
    }

    private fun queuePcmToEncoder(
        enc: MediaCodec,
        data: ByteArray,
        length: Int,
        ptsUs: Long,
        endOfStream: Boolean
    ) {
        var offset = 0
        while (offset < length || (endOfStream && length == 0)) {
            val inIdx = enc.dequeueInputBuffer(10_000L)
            if (inIdx < 0) {
                if (!running.get() && !endOfStream) return
                continue
            }
            val inBuf = enc.getInputBuffer(inIdx) ?: return
            inBuf.clear()
            if (endOfStream && length == 0) {
                enc.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                return
            }
            val chunk = minOf(inBuf.remaining(), length - offset)
            inBuf.put(data, offset, chunk)
            val chunkPtsUs = ptsUs + ((offset / 2L) * 1_000_000L) / sampleRate
            enc.queueInputBuffer(inIdx, 0, chunk, chunkPtsUs, 0)
            offset += chunk
        }
    }

    private fun drainEncoder(
        enc: MediaCodec,
        mx: MediaMuxer,
        info: MediaCodec.BufferInfo,
        endOfStream: Boolean
    ) {
        val timeoutUs = if (endOfStream) 10_000L else 0L
        var eosLoops = 0
        while (true) {
            val outIdx = enc.dequeueOutputBuffer(info, timeoutUs)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++eosLoops > 25) return
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        muxerTrackIndex = mx.addTrack(enc.outputFormat)
                        mx.start()
                        muxerStarted = true
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = enc.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!muxerStarted) {
                            muxerTrackIndex = mx.addTrack(enc.outputFormat)
                            mx.start()
                            muxerStarted = true
                        }
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        mx.writeSampleData(muxerTrackIndex, outBuf, info)
                    }
                    enc.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        return
                    }
                }
            }
        }
    }
}
