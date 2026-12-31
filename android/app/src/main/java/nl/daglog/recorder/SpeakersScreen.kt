package nl.daglog.recorder

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SpeakerAvatarCircle(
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
fun SpeakersTab(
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
fun SpeakerInfoCardBox(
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
fun InfoFicheRow(label: String, value: String) {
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
