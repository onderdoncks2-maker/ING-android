package nl.daglog.recorder

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale


fun getUriMeta(context: Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment ?: "bestand"
    var size = -1L
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIndex != -1) {
                    val n = cursor.getString(nameIndex)
                    if (!n.isNullOrBlank()) name = n
                }
                if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex)
                }
            }
        }
    }
    if (size <= 0L) {
        size = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
    }
    return Pair(name, size)
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.1f MB", mb)
    }
}

class ImportManager(
    val context: Context,
    val archive: LocalArchive,
    val scope: CoroutineScope,
    val onTriggerQueue: () -> Unit = {},
    val onArchiveUpdated: () -> Unit = {}
) {
    var isImporting by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    var statusText by mutableStateOf<String?>(null)
    var errorText by mutableStateOf<String?>(null)

    private var audioLauncher: (() -> Unit)? = null
    private var backupLauncher: (() -> Unit)? = null
    private var hostActivity: Activity? = null

    fun bindLaunchers(
        audioLauncher: () -> Unit,
        backupLauncher: () -> Unit,
        activity: Activity?
    ) {
        this.audioLauncher = audioLauncher
        this.backupLauncher = backupLauncher
        this.hostActivity = activity
    }

    fun launchAudioPicker() {
        statusText = "Knop geklikt — bestandskiezer geopend"
        errorText = null
        try {
            val launcher = audioLauncher
            if (launcher != null) {
                launcher()
            } else {
                fallbackLaunchAudioIntent()
            }
        } catch (e: Exception) {
            fallbackLaunchAudioIntent(e)
        }
    }

    private fun fallbackLaunchAudioIntent(originalErr: Exception? = null) {
        try {
            val act = hostActivity ?: throw IllegalStateException("Geen actieve Activity")
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            @Suppress("DEPRECATION")
            act.startActivityForResult(intent, MainActivity.REQ_PICK_AUDIO_FILES)
        } catch (e2: Exception) {
            try {
                val act = hostActivity ?: throw IllegalStateException("Geen actieve Activity")
                val getContent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                act.startActivityForResult(
                    Intent.createChooser(getContent, "Kies audiobestand"),
                    MainActivity.REQ_PICK_AUDIO_FILES
                )
            } catch (e3: Exception) {
                val err = originalErr ?: e3
                val msg = "FOUT: ${err.javaClass.simpleName}: ${err.message}"
                statusText = msg
                errorText = msg
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    fun handlePickedAudioUris(uris: List<Uri>?) {
        if (uris.isNullOrEmpty()) {
            statusText = "Geannuleerd / geen bestand gekozen"
            isImporting = false
            return
        }

        isImporting = true
        progress = 0.01f
        errorText = null

        val (firstFileName, firstFileSize) = getUriMeta(context, uris.first())
        val sizeFormatted = formatFileSize(firstFileSize)
        val fileInfo = if (sizeFormatted.isNotBlank()) "$firstFileName ($sizeFormatted)" else firstFileName
        statusText = "1. Bestand gekozen: $fileInfo"

        scope.launch {
            var okCount = 0
            var lastErr: String? = null
            try {
                withContext(Dispatchers.IO) {
                    val totalFiles = uris.size.toFloat().coerceAtLeast(1f)
                    for ((index, uri) in uris.withIndex()) {
                        val (curName, curSize) = getUriMeta(context, uri)
                        val curSizeStr = formatFileSize(curSize)
                        val prefix = if (uris.size > 1) "(${index + 1}/${uris.size}) " else ""
                        mainHandler.post {
                            progress = (index / totalFiles).coerceIn(0.01f, 0.99f)
                            statusText = if (curSizeStr.isNotBlank()) {
                                "${prefix}Kopiëren starten: $curName ($curSizeStr)..."
                            } else {
                                "${prefix}Kopiëren starten: $curName..."
                            }
                        }

                        val res = AudioMerger.importExternalAudioUri(
                            context = context,
                            archive = archive,
                            uri = uri
                        ) { copiedBytes, totalBytes, phase ->
                            val fileFrac = if (totalBytes > 0L) {
                                (copiedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0.5f
                            }
                            val overallProgress = ((index + fileFrac * 0.95f) / totalFiles).coerceIn(0.01f, 0.99f)
                            val pct = (fileFrac * 100f).toInt().coerceIn(0, 100)
                            val msg = when (phase) {
                                "metadata" -> "${prefix}Duur lezen & toevoegen aan archief..."
                                else -> {
                                    val copiedStr = formatFileSize(copiedBytes).ifBlank { "0.0 MB" }
                                    if (totalBytes > 0L) {
                                        "${prefix}Kopiëren: $pct% ($copiedStr / ${formatFileSize(totalBytes)})"
                                    } else {
                                        "${prefix}Kopiëren: $copiedStr..."
                                    }
                                }
                            }
                            mainHandler.post {
                                progress = overallProgress
                                statusText = msg
                            }
                        }

                        if (res.isSuccess) {
                            okCount++
                        } else {
                            val err = res.exceptionOrNull()
                            lastErr = if (err != null) {
                                "FOUT: ${err.javaClass.simpleName}: ${err.message ?: "onbekend"}"
                            } else {
                                "FOUT bij importeren van $curName"
                            }
                        }
                    }
                }
                progress = 1.0f
                if (okCount > 0) {
                    statusText = "Klaar! $okCount bestand${if (okCount == 1) "" else "en"} geïmporteerd"
                    onTriggerQueue()
                    onArchiveUpdated()
                } else if (lastErr != null) {
                    statusText = lastErr
                    errorText = lastErr
                } else {
                    val msg = "Geen geldige audiobestanden geïmporteerd."
                    statusText = msg
                    errorText = msg
                }
            } catch (t: Throwable) {
                val errMsg = "FOUT: ${t.javaClass.simpleName}: ${t.message ?: "onverwachte fout"}"
                statusText = errMsg
                errorText = errMsg
            } finally {
                isImporting = false
            }
        }
    }

    fun launchBackupFolderPicker() {
        statusText = "Knop geklikt — mapkiezer geopend"
        errorText = null
        try {
            val launcher = backupLauncher
            if (launcher != null) {
                launcher()
            } else {
                fallbackLaunchBackupIntent()
            }
        } catch (e: Exception) {
            fallbackLaunchBackupIntent(e)
        }
    }

    private fun fallbackLaunchBackupIntent(originalErr: Exception? = null) {
        try {
            val act = hostActivity ?: throw IllegalStateException("Geen actieve Activity")
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
            }
            @Suppress("DEPRECATION")
            act.startActivityForResult(intent, MainActivity.REQ_PICK_BACKUP_TREE)
        } catch (e2: Exception) {
            val err = originalErr ?: e2
            val msg = "FOUT: ${err.javaClass.simpleName}: ${err.message}"
            statusText = msg
            errorText = msg
        }
    }

    fun handlePickedBackupTreeUri(uri: Uri?) {
        if (uri == null) {
            statusText = "Geannuleerd / geen map gekozen"
            return
        }
        statusText = "Back-upmap ontvangen. Bezig met koppelen..."
        isImporting = true
        progress = 0.2f
        errorText = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SharedArchiveBackup.persistLinkedTreeUri(context, uri)
                    withContext(Dispatchers.Main) {
                        progress = 0.5f
                        statusText = "Bezig met verwerken: gegevens herstellen en synchroniseren..."
                    }
                    SharedArchiveBackup.restoreIntoArchive(context, archive)
                    archive.repairSegmentsFromTranscripts()
                    SharedArchiveBackup.syncAll(context, archive, forceScripts = false)
                }
                progress = 1.0f
                val folderLabel = SharedArchiveBackup.getLinkedFolderLabel(context)
                statusText = "Klaar: back-upmap '$folderLabel' succesvol gekoppeld en hersteld."
                onArchiveUpdated()
            } catch (t: Throwable) {
                val errMsg = "FOUT: ${t.javaClass.simpleName}: ${t.message ?: "onverwachte fout"}"
                statusText = errMsg
                errorText = errMsg
            } finally {
                isImporting = false
            }
        }
    }
}

@Composable
fun rememberImportManager(
    archive: LocalArchive,
    onTriggerQueue: () -> Unit = {},
    onArchiveUpdated: () -> Unit = {}
): ImportManager {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(archive) {
        ImportManager(
            context = context.applicationContext,
            archive = archive,
            scope = scope,
            onTriggerQueue = onTriggerQueue,
            onArchiveUpdated = onArchiveUpdated
        )
    }

    val audioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        manager.handlePickedAudioUris(uris)
    }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        manager.handlePickedBackupTreeUri(uri)
    }

    val activity = context as? Activity
    manager.bindLaunchers(
        audioLauncher = { audioLauncher.launch(arrayOf("audio/*", "*/*")) },
        backupLauncher = { backupLauncher.launch(null) },
        activity = activity
    )

    val legacyAudioResult by MainActivity.audioPickerResults.collectAsState()
    LaunchedEffect(legacyAudioResult) {
        legacyAudioResult?.let { (_, uris) ->
            MainActivity.audioPickerResults.value = null
            manager.handlePickedAudioUris(uris)
        }
    }

    val legacyFolderResult by MainActivity.folderPickerResults.collectAsState()
    LaunchedEffect(legacyFolderResult) {
        legacyFolderResult?.let { (_, uri) ->
            MainActivity.folderPickerResults.value = null
            manager.handlePickedBackupTreeUri(uri)
        }
    }

    return manager
}

@Composable
fun ImportProgressBar(
    manager: ImportManager,
    modifier: Modifier = Modifier
) {
    ImportProgressBar(
        isImporting = manager.isImporting,
        progress = manager.progress,
        statusText = manager.statusText,
        errorText = manager.errorText,
        modifier = modifier
    )
}

@Composable
fun ImportProgressBar(
    isImporting: Boolean,
    progress: Float,
    statusText: String?,
    errorText: String? = null,
    modifier: Modifier = Modifier
) {
    val show = isImporting || !statusText.isNullOrBlank() || !errorText.isNullOrBlank()
    if (!show) return

    val displayText = errorText ?: statusText ?: if (isImporting) "Bezig met verwerken..." else ""
    val isError = !errorText.isNullOrBlank() || displayText.startsWith("FOUT")

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = BorderStroke(1.dp, if (isError) RecordRed.copy(alpha = 0.5f) else GlassBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = displayText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isError) RecordRed else InkLight,
                    modifier = Modifier.weight(1f)
                )
                if (isImporting) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentBlue
                    )
                }
            }
            if (isImporting) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = AccentBlue,
                    trackColor = TrackColor
                )
            }
        }
    }
}

@Composable
fun ImportSectionCard(
    title: String,
    subtitle: String = "",
    buttonText: String = "Kies audiobestand(en)",
    icon: ImageVector = Icons.Default.FolderOpen,
    isImporting: Boolean,
    progress: Float,
    statusText: String?,
    errorText: String? = null,
    onButtonClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = GlassStroke,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = InkLight
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MutedZinc
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                enabled = !isImporting,
                onClick = onButtonClick,
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isImporting) "Importeren..." else buttonText)
            }
            ImportProgressBar(
                isImporting = isImporting,
                progress = progress,
                statusText = statusText,
                errorText = errorText
            )
        }
    }
}
