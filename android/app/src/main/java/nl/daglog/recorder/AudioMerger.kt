package nl.daglog.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class CompactQueueResult(
    val beforeCount: Int,
    val afterCount: Int,
    val mergedGroups: Int
)

object AudioMerger {
    private const val MAX_GROUP_DURATION_SEC = 900.0 // ~15 min per bundled request
    private const val SMALL_CLIP_THRESHOLD_SEC = 840.0 // bundle clips shorter than 14 min
    private const val SPLIT_THRESHOLD_BYTES = 20L * 1024L * 1024L
    private const val MAX_SPLIT_BYTES = 18L * 1024L * 1024L
    private const val MAX_M4A_SPLIT_DURATION_US = 10L * 60L * 1_000_000L // 10 min per M4A chunk
    private const val MAX_WAV_SPLIT_SEC = 240 // 4 min 16kHz mono WAV (~7.68 MB)

    fun compactQueue(archive: LocalArchive): CompactQueueResult {
        val current = archive.loadQueue()
        if (current.size <= 1) {
            return CompactQueueResult(current.size, current.size, 0)
        }

        val sorted = current.sortedWith(
            compareBy<PendingAudioJob>({ LocalArchive.parseIsoMsOrZero(it.startTimeIso) }, { it.startTimeIso })
        )
        val resultJobs = mutableListOf<PendingAudioJob>()
        val batch = mutableListOf<PendingAudioJob>()
        var batchDuration = 0.0
        var mergedGroups = 0

        fun flushBatch() {
            if (batch.isEmpty()) return
            if (batch.size == 1) {
                resultJobs.add(batch.first())
            } else {
                val mergedFile = mergeM4aJobs(archive, batch)
                if (mergedFile != null) {
                    val first = batch.first()
                    resultJobs.add(
                        PendingAudioJob(
                            id = UUID.randomUUID().toString(),
                            dateKey = first.dateKey,
                            hourKey = first.hourKey,
                            clipFileName = mergedFile.name,
                            startTimeIso = first.startTimeIso,
                            durationSec = batchDuration.coerceAtLeast(1.0),
                            attempts = 0,
                            lastError = "",
                            locationLabel = first.locationLabel,
                            latitude = first.latitude,
                            longitude = first.longitude
                        )
                    )
                    mergedGroups++
                } else {
                    resultJobs.addAll(batch)
                }
            }
            batch.clear()
            batchDuration = 0.0
        }

        for (job in sorted) {
            val file = archive.getAudioFile(job.clipFileName)
            if (!file.exists() || file.length() < 1_000L) {
                continue
            }
            val isM4a = file.name.lowercase(Locale.ROOT).endsWith(".m4a")
            val isSmall = job.durationSec < SMALL_CLIP_THRESHOLD_SEC
            val isContiguous = if (batch.isEmpty()) {
                true
            } else {
                val prev = batch.last()
                val prevStartMs = LocalArchive.parseIsoMsOrZero(prev.startTimeIso)
                val prevEndMs = prevStartMs + (prev.durationSec * 1000.0).toLong()
                val jobStartMs = LocalArchive.parseIsoMsOrZero(job.startTimeIso)
                val gapMs = jobStartMs - prevEndMs
                prev.dateKey == job.dateKey && gapMs in -15_000L..90_000L
            }
            val fitsDuration = batchDuration + job.durationSec <= MAX_GROUP_DURATION_SEC

            if (isM4a && isSmall) {
                if (!isContiguous || !fitsDuration) {
                    flushBatch()
                }
                batch.add(job)
                batchDuration += job.durationSec
            } else {
                flushBatch()
                resultJobs.add(job)
            }
        }
        flushBatch()

        archive.saveQueue(resultJobs)
        return CompactQueueResult(
            beforeCount = current.size,
            afterCount = resultJobs.size,
            mergedGroups = mergedGroups
        )
    }

    private fun mergeM4aJobs(archive: LocalArchive, jobs: List<PendingAudioJob>): File? {
        val outName = "merged-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}.m4a"
        val outFile = archive.getAudioFile(outName)
        val sourceFiles = jobs.map { archive.getAudioFile(it.clipFileName) }.filter { it.exists() }
        return if (mergeFilesToM4a(sourceFiles, outFile)) outFile else null
    }

    fun mergeFilesToM4a(files: List<File>, outFile: File): Boolean {
        val validFiles = files.filter { it.exists() && it.length() > 1_000L }
        if (validFiles.isEmpty()) return false
        if (validFiles.size == 1) {
            return runCatching {
                outFile.parentFile?.mkdirs()
                validFiles.first().copyTo(outFile, overwrite = true)
                outFile.exists() && outFile.length() > 1_000L
            }.getOrDefault(false)
        }

        outFile.parentFile?.mkdirs()
        var muxer: MediaMuxer? = null

        return try {
            var trackIndex = -1
            var muxerStarted = false
            var baseSampleRate = -1
            var baseChannels = -1
            var timeOffsetUs = 0L
            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()

            for (file in validFiles) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(file.absolutePath)
                    var audioTrack = -1
                    var audioFormat: MediaFormat? = null
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("audio/")) {
                            audioTrack = i
                            audioFormat = fmt
                            break
                        }
                    }
                    if (audioTrack < 0 || audioFormat == null) return false

                    val sr = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    } else -1
                    val ch = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else -1

                    if (!muxerStarted) {
                        baseSampleRate = sr
                        baseChannels = ch
                        muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        trackIndex = muxer.addTrack(audioFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if ((baseSampleRate > 0 && sr > 0 && sr != baseSampleRate) || (baseChannels > 0 && ch > 0 && ch != baseChannels)) {
                        // Incompatible AAC stream parameters inside this hour; abort cleanly so caller can play sequentially
                        throw IllegalStateException("Mismatched audio format ($sr Hz / $ch ch)")
                    }

                    extractor.selectTrack(audioTrack)

                    var lastSampleUs = 0L
                    var firstSampleUs = -1L
                    while (true) {
                        buffer.clear()
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) break
                        val rawTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                        if (firstSampleUs < 0L) firstSampleUs = rawTimeUs
                        val relTimeUs = (rawTimeUs - firstSampleUs).coerceAtLeast(0L)
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = timeOffsetUs + relTimeUs
                        info.flags = extractor.sampleFlags
                        muxer?.writeSampleData(trackIndex, buffer, info)
                        lastSampleUs = relTimeUs
                        extractor.advance()
                    }
                    timeOffsetUs += lastSampleUs + 23_220L // ~1 AAC frame gap
                } finally {
                    extractor.release()
                }
            }

            if (muxerStarted) {
                muxer?.stop()
                muxer?.release()
                outFile.exists() && outFile.length() > 1_000L
            } else {
                outFile.delete()
                false
            }
        } catch (_: Exception) {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { outFile.delete() }
            false
        }
    }

    fun importExternalAudioUri(
        context: Context,
        archive: LocalArchive,
        uri: Uri,
        onProgress: ((copiedBytes: Long, totalBytes: Long, phase: String) -> Unit)? = null
    ): Result<PendingAudioJob> {
        var destFile: File? = null
        return try {
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
            var displayName = ""
            var totalBytes = -1L
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) displayName = c.getString(nameIdx).orEmpty()
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) totalBytes = c.getLong(sizeIdx)
                    }
                }
            }
            if (totalBytes <= 0L) {
                totalBytes = runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                }.getOrDefault(-1L)
            }

            val ext = resolveExtension(displayName, mime)
            val baseBatchId = System.currentTimeMillis()
            val safeFileName = "upload-$baseBatchId-${UUID.randomUUID().toString().take(6)}.$ext"
            val targetFile = archive.getAudioFile(safeFileName)
            destFile = targetFile

            // Controleer vrije opslagruimte vooraf (bestandsgrootte + 50 MB reserve)
            val targetDir = targetFile.parentFile ?: context.filesDir
            val usableSpace = targetDir.usableSpace
            val safetyMarginBytes = 50L * 1024L * 1024L
            if (totalBytes > 0L && usableSpace > 0L && usableSpace < totalBytes + safetyMarginBytes) {
                val needed = formatBytesLabel(totalBytes)
                val available = formatBytesLabel(usableSpace)
                throw IllegalStateException(
                    "Onvoldoende opslagruimte: $needed nodig, maar slechts $available vrij."
                )
            }

            val rawInput = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Kon audiobestand niet openen (geen leesrechten).")

            var copiedBytes = 0L
            val bufferSize = 65536 // 64 KB streaming buffer (geen readBytes(), geen OOM)
            var lastProgressMs = 0L
            onProgress?.invoke(0L, totalBytes, "copy")

            BufferedInputStream(rawInput, bufferSize).use { src ->
                BufferedOutputStream(FileOutputStream(targetFile), bufferSize).use { dst ->
                    val buf = ByteArray(bufferSize)
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        dst.write(buf, 0, n)
                        copiedBytes += n
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastProgressMs >= 500L) {
                            lastProgressMs = now
                            onProgress?.invoke(copiedBytes, totalBytes, "copy")
                        }
                    }
                    dst.flush()
                }
            }

            if (copiedBytes < 500L) {
                runCatching { targetFile.delete() }
                throw IllegalStateException("Audiobestand is leeg of ongeldig.")
            }

            val finalTotal = if (totalBytes > 0L) totalBytes else copiedBytes
            onProgress?.invoke(copiedBytes, finalTotal, "metadata")

            // Sla zware conversie/chunking over: lees alleen veilig de speelduur uit en voeg direct toe
            val durationSec = readDurationSec(targetFile)
            val job = PendingAudioJob(
                id = "upload-${UUID.randomUUID()}",
                dateKey = LocalArchive.dateKeyFor(baseBatchId),
                hourKey = LocalArchive.hourKeyFor(baseBatchId),
                clipFileName = targetFile.name,
                startTimeIso = LocalArchive.formatUtcIso(baseBatchId),
                durationSec = durationSec
            )
            archive.enqueueJob(job)
            Result.success(job)
        } catch (t: Throwable) {
            // Ruim half-gekopieerd groot bestand op bij fout of OOM
            destFile?.let { f -> runCatching { if (f.exists()) f.delete() } }
            Result.failure(t)
        }
    }

    private fun formatBytesLabel(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    private data class SplitChunkInfo(
        val file: File,
        val offsetSec: Double,
        val durationSec: Double
    )

    private fun splitLargeImportedFile(
        archive: LocalArchive,
        sourceFile: File,
        ext: String,
        baseBatchId: Long
    ): List<SplitChunkInfo> {
        if (ext in setOf("m4a", "mp4", "aac")) {
            val m4aParts = splitContainerViaMuxer(archive, sourceFile, baseBatchId)
            if (m4aParts.isNotEmpty()) return m4aParts
        }
        val wavParts = transcodeLargeFileToWavChunks(archive, sourceFile, baseBatchId)
        if (wavParts.isNotEmpty()) return wavParts
        return emptyList()
    }

    private fun splitContainerViaMuxer(
        archive: LocalArchive,
        sourceFile: File,
        baseBatchId: Long
    ): List<SplitChunkInfo> {
        val extractor = MediaExtractor()
        val created = mutableListOf<SplitChunkInfo>()
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrack = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrack < 0 || audioFormat == null) return emptyList()
            extractor.selectTrack(audioTrack)

            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()
            var partIdx = 0
            var muxer: MediaMuxer? = null
            var trackIndex = -1
            var partFile: File? = null
            var partStartUs = -1L
            var partBytes = 0L
            var lastRelUs = 0L

            fun startNewPart(sampleTimeUs: Long): Boolean {
                val outName = "import-${baseBatchId + (sampleTimeUs / 1000L)}-p${partIdx + 1}.m4a"
                val file = archive.getAudioFile(outName)
                val m = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                trackIndex = m.addTrack(audioFormat)
                m.start()
                muxer = m
                partFile = file
                partStartUs = sampleTimeUs
                partBytes = 0L
                lastRelUs = 0L
                partIdx++
                return true
            }

            fun finishCurrentPart() {
                val m = muxer ?: return
                val f = partFile
                runCatching { m.stop() }
                runCatching { m.release() }
                muxer = null
                if (f != null && f.exists() && f.length() > 1_000L) {
                    created.add(
                        SplitChunkInfo(
                            file = f,
                            offsetSec = partStartUs.coerceAtLeast(0L) / 1_000_000.0,
                            durationSec = (lastRelUs / 1_000_000.0).coerceAtLeast(1.0)
                        )
                    )
                } else {
                    runCatching { f?.delete() }
                }
            }

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                if (muxer == null) {
                    startNewPart(sampleTimeUs)
                } else {
                    val relUs = (sampleTimeUs - partStartUs).coerceAtLeast(0L)
                    if (relUs >= MAX_M4A_SPLIT_DURATION_US || partBytes + sampleSize >= MAX_SPLIT_BYTES) {
                        finishCurrentPart()
                        startNewPart(sampleTimeUs)
                    }
                }
                val relUs = (sampleTimeUs - partStartUs).coerceAtLeast(0L)
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = relUs
                info.flags = extractor.sampleFlags
                muxer?.writeSampleData(trackIndex, buffer, info)
                partBytes += sampleSize
                lastRelUs = relUs
                extractor.advance()
            }
            finishCurrentPart()
            return created
        } catch (_: Exception) {
            for (c in created) runCatching { c.file.delete() }
            return emptyList()
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun transcodeLargeFileToWavChunks(
        archive: LocalArchive,
        sourceFile: File,
        baseBatchId: Long
    ): List<SplitChunkInfo> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val created = mutableListOf<SplitChunkInfo>()
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = fmt
                    break
                }
            }
            if (audioTrack < 0 || format == null) return emptyList()
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 16000
            val channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1) else 1

            extractor.selectTrack(audioTrack)
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            val targetRate = 16000
            val bytesPerSecondOut = targetRate * 2 // 16-bit mono PCM
            val maxChunkDataBytes = MAX_WAV_SPLIT_SEC * bytesPerSecondOut
            var partIdx = 0
            var curFile: File? = null
            var curOut: java.io.RandomAccessFile? = null
            var curDataBytes = 0L
            var totalOffsetSec = 0.0

            fun openNextWav() {
                val startMs = baseBatchId + (totalOffsetSec * 1000.0).toLong()
                val f = archive.getAudioFile("import-$startMs-p${partIdx + 1}.wav")
                val raf = java.io.RandomAccessFile(f, "rw")
                raf.setLength(0L)
                raf.write(ByteArray(44)) // reserve WAV header
                curFile = f
                curOut = raf
                curDataBytes = 0L
                partIdx++
            }

            fun closeCurrentWav() {
                val raf = curOut ?: return
                val f = curFile
                val dataLen = curDataBytes
                runCatching {
                    writeWavHeader(raf, dataLen, targetRate, 1, 16)
                    raf.close()
                }
                curOut = null
                if (f != null && f.exists() && dataLen > 2_000L) {
                    val dur = dataLen.toDouble() / bytesPerSecondOut
                    created.add(SplitChunkInfo(f, totalOffsetSec, dur))
                    totalOffsetSec += dur
                } else {
                    runCatching { f?.delete() }
                }
            }

            val bufInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var resamplePhase = 0.0
            val ratio = sampleRate.toDouble() / targetRate.toDouble()
            val pcmOutBuf = ByteArray(16384)
            var pcmOutPos = 0

            openNextWav()

            fun flushPcmOut() {
                if (pcmOutPos <= 0) return
                curOut?.write(pcmOutBuf, 0, pcmOutPos)
                curDataBytes += pcmOutPos
                pcmOutPos = 0
                if (curDataBytes >= maxChunkDataBytes) {
                    closeCurrentWav()
                    openNextWav()
                }
            }

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = c.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                c.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                c.queueInputBuffer(inIdx, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = c.dequeueOutputBuffer(bufInfo, 10_000L)
                if (outIdx >= 0) {
                    val outBuf = c.getOutputBuffer(outIdx)
                    if (outBuf != null && bufInfo.size > 0) {
                        outBuf.position(bufInfo.offset)
                        outBuf.limit(bufInfo.offset + bufInfo.size)
                        val shortBuf = outBuf.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val totalSamples = shortBuf.remaining()
                        val frames = totalSamples / channelCount
                        while (resamplePhase < frames) {
                            val frameIdx = resamplePhase.toInt()
                            var sum = 0
                            for (ch in 0 until channelCount) {
                                sum += shortBuf.get(frameIdx * channelCount + ch).toInt()
                            }
                            val mono = (sum / channelCount).coerceIn(-32768, 32767)
                            pcmOutBuf[pcmOutPos++] = (mono and 0xff).toByte()
                            pcmOutBuf[pcmOutPos++] = ((mono ushr 8) and 0xff).toByte()
                            if (pcmOutPos >= pcmOutBuf.size - 1) {
                                flushPcmOut()
                            }
                            resamplePhase += ratio
                        }
                        resamplePhase -= frames
                    }
                    c.releaseOutputBuffer(outIdx, false)
                    if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }

            flushPcmOut()
            closeCurrentWav()
            return created
        } catch (_: Exception) {
            for (c in created) runCatching { c.file.delete() }
            return emptyList()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun writeWavHeader(
        raf: java.io.RandomAccessFile,
        dataLen: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalDataLen = dataLen + 36L
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte(); header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte(); header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte(); header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte(); header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte(); header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte(); header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = blockAlign.toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (dataLen and 0xff).toByte(); header[41] = ((dataLen shr 8) and 0xff).toByte()
        header[42] = ((dataLen shr 16) and 0xff).toByte(); header[43] = ((dataLen shr 24) and 0xff).toByte()
        raf.seek(0L)
        raf.write(header)
    }

    private fun parseIsoMs(iso: String): Long {
        return LocalArchive.parseIsoMsOrZero(iso)
    }

    private fun readDurationSec(file: File): Double {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            (ms / 1000.0).coerceAtLeast(1.0)
        } catch (_: Throwable) {
            (file.length() / 16_000.0).coerceAtLeast(5.0)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun resolveExtension(displayName: String, mime: String): String {
        val fromName = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (fromName in setOf("m4a", "mp3", "wav", "ogg", "aac", "flac", "webm", "mp4")) {
            return fromName
        }
        return when {
            mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
            mime.contains("wav") -> "wav"
            mime.contains("ogg") -> "ogg"
            mime.contains("aac") -> "aac"
            mime.contains("flac") -> "flac"
            mime.contains("webm") -> "webm"
            else -> "m4a"
        }
    }
}
