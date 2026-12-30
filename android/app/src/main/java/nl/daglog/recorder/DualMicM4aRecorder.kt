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
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

data class DualMicStartResult(
    val started: Boolean,
    val detail: String
)

/**
 * Experimentele dual-microfoon opname: neemt tegelijk op via twee AudioRecord-streams
 * (telefoonmicrofoon + aangesloten headset/USB-mic), mixt ze in real-time naar mono PCM16
 * en codeert direct naar een standaard AAC .m4a-bestand via MediaCodec + MediaMuxer.
 *
 * Wanneer Android op toestelniveau de tweede microfoon blokkeert, mislukt start() netjes
 * of schakelt de mixer automatisch door op de actieve microfoon zodat er nooit audio verloren gaat.
 */
class DualMicM4aRecorder(
    private val outputFile: File,
    private val primaryDevice: AudioDeviceInfo,
    private val secondaryDevice: AudioDeviceInfo,
    private val primaryLabel: String,
    private val secondaryLabel: String,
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

    val isActive: Boolean
        get() = running.get() && (workerThread?.isAlive == true)

    val maxAmplitude: Int
        get() = latestPeak.getAndSet(0)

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
            ?: return DualMicStartResult(false, "Kon telefoonmicrofoon niet openen")

        val sRec = createAudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, secondaryDevice, bufferBytes)
            ?: createAudioRecord(MediaRecorder.AudioSource.MIC, secondaryDevice, bufferBytes)
            ?: createAudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, secondaryDevice, bufferBytes)

        if (sRec == null) {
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
            runCatching { sRec.release() }
            return DualMicStartResult(false, "AAC-encoder fout: ${e.message ?: "onbekend"}")
        }

        try {
            pRec.startRecording()
            sRec.startRecording()
            if (pRec.recordingState != AudioRecord.RECORDSTATE_RECORDING ||
                sRec.recordingState != AudioRecord.RECORDSTATE_RECORDING
            ) {
                throw IllegalStateException("Tweede microfoon kon niet tegelijk starten")
            }
        } catch (e: Throwable) {
            runCatching { pRec.stop() }
            runCatching { pRec.release() }
            runCatching { sRec.stop() }
            runCatching { sRec.release() }
            runCatching { enc.stop() }
            runCatching { enc.release() }
            runCatching { mx.release() }
            runCatching { if (outputFile.exists()) outputFile.delete() }
            return DualMicStartResult(false, e.message ?: "Gelijktijdige opname geweigerd door toestel")
        }

        primaryRecord = pRec
        secondaryRecord = sRec
        codec = enc
        muxer = mx
        muxerTrackIndex = -1
        muxerStarted = false
        paused.set(false)
        running.set(true)

        val thread = Thread({ runCaptureAndEncodeLoop() }, "MikeDrop-DualMic")
        workerThread = thread
        thread.start()

        return DualMicStartResult(true, "Combi: $primaryLabel + $secondaryLabel")
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        source: Int,
        preferred: AudioDeviceInfo,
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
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
        val sRec = secondaryRecord ?: return
        val enc = codec ?: return
        val mx = muxer ?: return

        val frameSamples = 1024 // ~64 ms at 16 kHz (matches AAC frame size)
        val pBuf = ShortArray(frameSamples)
        val sBuf = ShortArray(frameSamples)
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
                val sRead = runCatching {
                    sRec.read(sBuf, 0, frameSamples, AudioRecord.READ_NON_BLOCKING)
                }.getOrDefault(0)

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

                val pSilent = consecutivePrimarySilent > 45 // ~3s
                val sSilent = consecutiveSecondarySilent > 45 // ~3s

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

                val pGain = when {
                    pSilent -> 0f
                    sSilent -> 1.0f
                    else -> 0.72f
                }
                val sGain = when {
                    sSilent -> 0f
                    pSilent -> 1.0f
                    else -> 0.72f
                }

                var framePeak = 0
                for (i in 0 until count) {
                    val ps = if (i < pRead) pBuf[i].toInt() else 0
                    val ss = if (i < sRead) sBuf[i].toInt() else 0
                    val sum = (ps * pGain + ss * sGain).toInt().coerceIn(-32_768, 32_767)
                    mixedShorts[i] = sum.toShort()
                    val mag = abs(sum)
                    if (mag > framePeak) framePeak = mag
                }

                val prevPeak = latestPeak.get()
                if (framePeak > prevPeak) {
                    latestPeak.set(framePeak)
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
