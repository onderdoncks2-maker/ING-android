package nl.daglog.recorder

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun UpdateDialog(
    update: AppUpdateInfo,
    downloadingUpdate: Boolean,
    downloadProgress: Int,
    updateDialogError: String?,
    onInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!downloadingUpdate) onDismiss() },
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
                onClick = onInstall
            ) {
                Text(if (downloadingUpdate) "Bezig..." else "Update installeren")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !downloadingUpdate,
                onClick = onDismiss
            ) {
                Text("Later", color = MutedZinc)
            }
        }
    )
}

@Composable
fun MicPermissionDialog(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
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
                text = "Mike Drop heeft toegang tot de microfoon nodig om audio-opnames te maken. Geef toestemming via de app-instellingen van Android.",
                fontSize = 13.sp,
                color = MutedZinc
            )
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                onClick = onOpenSettings
            ) {
                Text("Instellingen openen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuleren", color = MutedZinc)
            }
        }
    )
}

@Composable
fun FilesAndSettingsTab(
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
    onBackToRecord: () -> Unit,
    sharedImportManager: ImportManager? = null
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val importManager = sharedImportManager ?: rememberImportManager(
        archive = archive,
        onTriggerQueue = onTriggerQueue
    )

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
            ImportSectionCard(
                title = "Importeer audio (andere recorder)",
                subtitle = "Kies één of meerdere .m4a, .mp3, .wav, .ogg, .aac of .flac opnames (ook 1,6 GB+). Wordt in 64 KB blokken gestreamd met live voortgang.",
                buttonText = "Kies audiobestand(en)",
                icon = Icons.Default.FolderOpen,
                isImporting = importManager.isImporting,
                progress = importManager.progress,
                statusText = importManager.statusText,
                errorText = importManager.errorText,
                onButtonClick = { importManager.launchAudioPicker() }
            )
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
