package nl.daglog.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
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
    private const val MAX_IMPORT_BYTES = 28L * 1024L * 1024L

    fun compactQueue(archive: LocalArchive): CompactQueueResult {
        val current = archive.loadQueue()
        if (current.size <= 1) {
            return CompactQueueResult(current.size, current.size, 0)
        }

        val sorted = current.sortedBy { it.startTimeIso }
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
            val sameHour = batch.isEmpty() || batch.first().hourKey == job.hourKey
            val sameDayClose = batch.isEmpty() || (
                batch.first().dateKey == job.dateKey &&
                    kotlin.math.abs(parseIsoMs(job.startTimeIso) - parseIsoMs(batch.first().startTimeIso)) <= 20 * 60_000L
                )
            val fitsDuration = batchDuration + job.durationSec <= MAX_GROUP_DURATION_SEC

            if (isM4a && isSmall) {
                if (!(sameHour || sameDayClose) || !fitsDuration) {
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
        var muxer: MediaMuxer? = null

        return try {
            var trackIndex = -1
            var muxerStarted = false
            var timeOffsetUs = 0L
            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()

            for (job in jobs) {
                val file = archive.getAudioFile(job.clipFileName)
                if (!file.exists()) continue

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
                    if (audioTrack < 0 || audioFormat == null) continue
                    extractor.selectTrack(audioTrack)

                    if (!muxerStarted) {
                        muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        trackIndex = muxer.addTrack(audioFormat)
                        muxer.start()
                        muxerStarted = true
                    }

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
                if (outFile.exists() && outFile.length() > 1_000L) outFile else null
            } else {
                outFile.delete()
                null
            }
        } catch (_: Exception) {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { outFile.delete() }
            null
        }
    }

    fun importExternalAudioUri(
        context: Context,
        archive: LocalArchive,
        uri: Uri
    ): Result<PendingAudioJob> {
        return runCatching {
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
            var displayName = ""
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    displayName = c.getString(0).orEmpty()
                }
            }

            val ext = resolveExtension(displayName, mime)
            val safeFileName = "import-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}.$ext"
            val destFile = archive.getAudioFile(safeFileName)

            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Kon audiobestand niet openen.")

            var copiedBytes = 0L
            input.use { src ->
                FileOutputStream(destFile).use { dst ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        copiedBytes += n
                        if (copiedBytes > MAX_IMPORT_BYTES) {
                            throw IllegalStateException("Bestand is groter dan 28 MB. Knip het bestand eerst op of importeer via de webapp (splitst automatisch).")
                        }
                        dst.write(buf, 0, n)
                    }
                }
            }

            if (copiedBytes < 500L) {
                destFile.delete()
                throw IllegalStateException("Audiobestand is leeg of ongeldig.")
            }

            val durationSec = readDurationSec(destFile)
            val nowMs = System.currentTimeMillis()
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date(nowMs))
            val job = PendingAudioJob(
                id = UUID.randomUUID().toString(),
                dateKey = LocalArchive.dateKeyFor(nowMs),
                hourKey = LocalArchive.hourKeyFor(nowMs),
                clipFileName = destFile.name,
                startTimeIso = iso,
                durationSec = durationSec
            )
            archive.enqueueJob(job)
            job
        }
    }

    private fun parseIsoMs(iso: String): Long {
        if (iso.isBlank()) return 0L
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            fmt.parse(iso)?.time ?: 0L
        }.getOrElse {
            runCatching {
                val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }
                fmt.parse(iso)?.time ?: 0L
            }.getOrDefault(0L)
        }
    }

    private fun readDurationSec(file: File): Double {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            (ms / 1000.0).coerceAtLeast(1.0)
        } catch (_: Exception) {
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
