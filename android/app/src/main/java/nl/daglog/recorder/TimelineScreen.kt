package nl.daglog.recorder

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val SEARCH_CONNECTORS = setOf("en", "of", "&")
private val OPTIONAL_COMPANY_SUFFIXES = setOf("bv", "nv", "bvba", "vof", "cv", "cvba", "vzw")

private fun extractSearchTerms(query: String): List<String> {
    val raw = query.split(Regex("[\\s,;]+"))
        .map { it.trim('.', '!', '?', ' ') }
        .filter { it.isNotBlank() }
    if (raw.size <= 1) return raw
    val withoutConnectors = raw.filterNot { normalizeSearchText(it) in SEARCH_CONNECTORS }
    return withoutConnectors.ifEmpty { raw }
}

private fun normalizeSearchText(value: String): String {
    val decomposed = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
    return decomposed.replace(Regex("[\\u0300-\\u036f]"), "").lowercase()
}

private fun compactSearchText(value: String): String {
    return normalizeSearchText(value).replace(Regex("[\\s\\-_.']+"), "")
}

private fun damerauLevenshteinWithin(a: String, b: String, maxDist: Int): Boolean {
    if (kotlin.math.abs(a.length - b.length) > maxDist) return false
    val dp = Array(a.length + 1) { IntArray(b.length + 1) }
    for (i in 0..a.length) dp[i][0] = i
    for (j in 0..b.length) dp[0][j] = j
    for (i in 1..a.length) {
        var rowMin = maxDist + 1
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var value = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                value = minOf(value, dp[i - 2][j - 2] + 1)
            }
            dp[i][j] = value
            if (value < rowMin) rowMin = value
        }
        if (rowMin > maxDist) return false
    }
    return dp[a.length][b.length] <= maxDist
}

private fun termMatches(
    term: String,
    normHaystack: String,
    compactHaystack: String,
    words: List<String>
): Boolean {
    val normTerm = normalizeSearchText(term)
    if (normTerm.isBlank()) return true
    if (normHaystack.contains(normTerm)) return true

    val compTerm = compactSearchText(term)
    if (compTerm.length >= 4 && compactHaystack.contains(compTerm)) return true

    if (normTerm.length >= 5) {
        val maxDist = if (normTerm.length >= 8) 2 else 1
        for (w in words) {
            if (w.length >= 4 && damerauLevenshteinWithin(normTerm, w, maxDist)) return true
            if (w.length >= normTerm.length) {
                val prefixLen = (normTerm.length - 2).coerceAtLeast(4)
                if (w.startsWith(normTerm.substring(0, prefixLen)) &&
                    damerauLevenshteinWithin(normTerm, w.substring(0, normTerm.length), maxDist)
                ) return true
            }
        }
    }
    return false
}

private fun highlightFluo(text: String, query: String): AnnotatedString {
    val terms = extractSearchTerms(query)
        .distinctBy { normalizeSearchText(it) }
    if (terms.isEmpty() || text.isEmpty()) return AnnotatedString(text)

    val normText = normalizeSearchText(text)
    val ranges = mutableListOf<IntRange>()
    val wordRegex = Regex("[\\p{L}\\p{N}]+")

    for (rawTerm in terms) {
        val normTerm = normalizeSearchText(rawTerm)
        if (normTerm.isBlank()) continue

        val flexPattern = if (normTerm.length >= 4) {
            normTerm.replace(Regex("[\\s\\-_.'']+"), "")
                .map { Regex.escape(it.toString()) }
                .joinToString("[\\s\\-]*")
        } else {
            Regex.escape(normTerm)
        }
        runCatching {
            Regex(flexPattern, RegexOption.IGNORE_CASE).findAll(normText).forEach { match ->
                if (match.range.first <= match.range.last) {
                    ranges.add(match.range)
                }
            }
        }

        if (normTerm.length >= 5) {
            val maxDist = if (normTerm.length >= 8) 2 else 1
            wordRegex.findAll(normText).forEach { wm ->
                val word = wm.value
                if (word.length >= 4 && damerauLevenshteinWithin(normTerm, word, maxDist)) {
                    ranges.add(wm.range)
                }
            }
        }
    }

    if (ranges.isEmpty()) return AnnotatedString(text)

    val fluoStyle = SpanStyle(
        background = Color(0xFFE6FF00),
        color = Color(0xFF000000),
        fontWeight = FontWeight.Medium
    )
    return buildAnnotatedString {
        append(text)
        for (r in ranges) {
            addStyle(
                style = fluoStyle,
                start = r.first.coerceIn(0, text.length),
                end = (r.last + 1).coerceIn(0, text.length)
            )
        }
    }
}

@Composable
fun FilterTabButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) AccentBlue else SurfaceCard,
        border = if (selected) null else GlassStroke,
        modifier = Modifier.height(36.dp)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = if (selected) Color.White else InkLight,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeToDismissBackground(state: androidx.compose.material3.SwipeToDismissBoxState) {
    val direction = state.dismissDirection
    val color by animateColorAsState(
        targetValue = when (direction) {
            SwipeToDismissBoxValue.EndToStart -> Color(0xFFD32F2F)
            SwipeToDismissBoxValue.StartToEnd -> Color(0xFF1976D2)
            else -> Color.Transparent
        },
        label = "swipeBgColor"
    )
    val alignment = when (direction) {
        SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
        SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
        else -> Alignment.Center
    }
    val icon = when (direction) {
        SwipeToDismissBoxValue.EndToStart -> Icons.Default.Delete
        SwipeToDismissBoxValue.StartToEnd -> Icons.Default.Visibility
        else -> null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(color)
            .padding(horizontal = 20.dp),
        contentAlignment = alignment
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeableTimelineItemWrapper(
    itemId: String,
    isBlurred: Boolean,
    onDelete: (String) -> Unit,
    content: @Composable (currentlyBlurred: Boolean) -> Unit
) {
    var unblurredUntil by remember(itemId) { mutableStateOf(0L) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(unblurredUntil) {
        while (unblurredUntil > System.currentTimeMillis()) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(500L)
        }
        now = System.currentTimeMillis()
    }

    val currentlyBlurred = isBlurred && (now >= unblurredUntil)

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { targetValue ->
            when (targetValue) {
                SwipeToDismissBoxValue.EndToStart -> {
                    onDelete(itemId)
                    true
                }
                SwipeToDismissBoxValue.StartToEnd -> {
                    if (isBlurred) {
                        unblurredUntil = System.currentTimeMillis() + 10_000L
                        now = System.currentTimeMillis()
                    }
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        },
        positionalThreshold = { totalDistance -> totalDistance * 0.25f }
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromEndToStart = true,
        enableDismissFromStartToEnd = isBlurred,
        backgroundContent = {
            SwipeToDismissBackground(dismissState)
        }
    ) {
        content(currentlyBlurred)
    }
}

@Composable
fun TimelineFlipCard(
    entry: TranscriptEntry,
    speaker: SpeakerInfo?,
    avatarFile: File?,
    searchQuery: String,
    hasAudio: Boolean,
    isCurrentAudio: Boolean,
    isPlaying: Boolean,
    onPlayEntry: () -> Unit,
    onEditSpeaker: () -> Unit,
    onEditNote: () -> Unit,
    onToggleBlur: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    var isFlipped by remember(entry.id) { mutableStateOf(false) }
    val rotation by animateFloatAsState(
        targetValue = if (isFlipped) 180f else 0f,
        animationSpec = tween(durationMillis = 450),
        label = "timelineCardFlip"
    )
    val hasCoords = entry.latitude != null && entry.longitude != null
    val hasLocation = entry.locationLabel.isNotBlank() || hasCoords
    val clockTime = LocalArchive.formatClockHm(entry.startTimeIso)
    val endClock = if (entry.endTimeIso.isNotBlank()) LocalArchive.formatClockHm(entry.endTimeIso) else ""
    val isCall = entry.entryType == "call"

    var mapBitmap by remember(entry.id, entry.latitude, entry.longitude) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    var mapLoadFailed by remember(entry.id) { mutableStateOf(false) }

    LaunchedEffect(isFlipped, entry.latitude, entry.longitude) {
        if (isFlipped && hasCoords && mapBitmap == null && !mapLoadFailed) {
            val loaded = withContext(Dispatchers.IO) {
                LocationHelper.loadPinnedMapBitmap(entry.latitude!!, entry.longitude!!)
            }
            if (loaded != null) {
                mapBitmap = loaded
            } else {
                mapLoadFailed = true
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = SurfaceCard,
        border = GlassStroke,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                rotationY = rotation
                cameraDistance = 12f * density
            }
            .clickable { isFlipped = !isFlipped }
    ) {
        if (rotation <= 90f) {
            if (isCall) {
                val callTitle = when (entry.callDirection) {
                    "incoming" -> "Inkomend telefoongesprek"
                    "outgoing" -> "Uitgaand telefoongesprek"
                    "missed" -> "Gemist telefoongesprek"
                    else -> "Telefoongesprek"
                }
                val callPrep = when (entry.callDirection) {
                    "outgoing" -> "naar"
                    else -> "van"
                }
                val callNumber = entry.phoneNumber.ifBlank { "onbekend nummer" }
                val callIcon = when (entry.callDirection) {
                    "incoming" -> Icons.Default.CallReceived
                    "outgoing" -> Icons.Default.CallMade
                    else -> Icons.Default.Call
                }
                val callColor = when (entry.callDirection) {
                    "incoming" -> Color(0xFF30D158)
                    "outgoing" -> AccentBlue
                    "missed" -> RecordRed
                    else -> MutedZinc
                }
                val timeRangeLabel = if (endClock.isNotBlank()) {
                    "Start: $clockTime · Stop: $endClock"
                } else {
                    "Start: $clockTime"
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(callColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = callIcon,
                            contentDescription = callTitle,
                            tint = callColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = highlightFluo(callTitle, searchQuery),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = InkLight
                            )
                            if (hasLocation) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = "Locatie beschikbaar",
                                    tint = AccentBlue.copy(alpha = 0.8f),
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = highlightFluo("$callPrep $callNumber", searchQuery),
                            fontSize = 14.sp,
                            color = InkLight
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = timeRangeLabel,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                        if (entry.notes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = highlightFluo("Notitie: ${entry.notes}", searchQuery),
                                fontSize = 12.sp,
                                color = AccentBlue,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (avatarFile != null && avatarFile.exists()) {
                                SpeakerAvatarCircle(
                                    avatarFile = avatarFile,
                                    name = speaker?.name ?: entry.speakerId,
                                    colorHex = speaker?.colorHex ?: 0xFF71717A,
                                    size = 22.dp
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(speaker?.colorHex ?: 0xFF71717A))
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = highlightFluo(speaker?.name ?: entry.speakerId, searchQuery),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = InkLight
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = clockTime,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MutedZinc
                            )
                            if (hasLocation) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = "Locatie beschikbaar",
                                    tint = AccentBlue.copy(alpha = 0.8f),
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = highlightFluo(entry.text, searchQuery),
                            fontSize = 14.sp,
                            color = InkLight
                        )
                    }

                    if (hasAudio) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            onClick = onPlayEntry,
                            shape = CircleShape,
                            color = if (isCurrentAudio) AccentBlue else SurfaceInset,
                            border = if (isCurrentAudio) null else GlassStroke,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Pauzeer fragment" else "Luister fragment",
                                    tint = if (isCurrentAudio) Color.White else InkLight,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { rotationY = 180f }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (entry.locationLabel.isNotBlank()) {
                                highlightFluo(entry.locationLabel, searchQuery)
                            } else {
                                AnnotatedString("Opnamelocatie")
                            },
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = InkLight
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!isCall) {
                            Surface(
                                onClick = onEditSpeaker,
                                shape = RoundedCornerShape(10.dp),
                                color = AccentBlue.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Spreker wijzigen",
                                        tint = AccentBlue,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "Spreker",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = InkLight
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = onEditNote,
                            shape = RoundedCornerShape(10.dp),
                            color = AccentBlue.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Description,
                                    contentDescription = "Notitie toevoegen",
                                    tint = AccentBlue,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Notitie",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkLight
                                )
                            }
                        }
                        Surface(
                            onClick = onToggleBlur,
                            shape = RoundedCornerShape(10.dp),
                            color = (if (entry.isBlurred) Color(0xFF1976D2) else AccentBlue).copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, (if (entry.isBlurred) Color(0xFF1976D2) else AccentBlue).copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = "Privacy blur",
                                    tint = if (entry.isBlurred) Color(0xFF1976D2) else AccentBlue,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (entry.isBlurred) "Geblurd" else "Blur",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkLight
                                )
                            }
                        }
                        Surface(
                            onClick = { isFlipped = false },
                            shape = RoundedCornerShape(10.dp),
                            color = SurfaceInset,
                            border = GlassStroke
                        ) {
                            Text(
                                text = "Terug",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = InkLight,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                if (hasCoords) {
                    val lat = entry.latitude!!
                    val lon = entry.longitude!!
                    val coordText = String.format(java.util.Locale.US, "%.4f, %.4f", lat, lon)
                    val bmp = mapBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Kaart van opnamelocatie",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, GlassBorder, RoundedCornerShape(14.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(SurfaceInset)
                                .border(1.dp, GlassBorder, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (mapLoadFailed) "Kaartvoorbeeld offline niet beschikbaar" else "Kaart laden...",
                                fontSize = 12.sp,
                                color = MutedZinc
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isCall && endClock.isNotBlank()) "$coordText · $clockTime–$endClock" else "$coordText · $clockTime",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                        TextButton(onClick = {
                            val labelEnc = Uri.encode(entry.locationLabel.ifBlank { "Mike Drop opname" })
                            val geoUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($labelEnc)")
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, geoUri))
                            }
                        }) {
                            Text("Open in kaart", fontSize = 12.sp, color = AccentBlue)
                        }
                    }
                } else if (hasLocation) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isCall && endClock.isNotBlank()) {
                                "Gesprek: $clockTime–$endClock"
                            } else {
                                "Opgenomen om $clockTime"
                            },
                            fontSize = 12.sp,
                            color = MutedZinc
                        )
                        TextButton(onClick = {
                            val query = Uri.encode(entry.locationLabel)
                            val geoUri = Uri.parse("geo:0,0?q=$query")
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, geoUri))
                            }
                        }) {
                            Text("Open in kaart", fontSize = 12.sp, color = AccentBlue)
                        }
                    }
                } else {
                    Text(
                        text = "Geen locatie opgeslagen voor dit fragment. Tik om terug te draaien.",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )
                }
            }
        }
    }
}

@Composable
fun TimelineTab(
    segments: List<TranscriptEntry>,
    speakers: List<SpeakerInfo>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    activePlaybackEntryId: String?,
    isPlaybackPlaying: Boolean,
    archive: LocalArchive,
    linkedBackupFolder: String,
    onLinkBackupFolder: () -> Unit,
    onPlayEntry: (TranscriptEntry) -> Unit,
    loadingHourKey: String?,
    onPlayHourGroup: (RawAudioHourGroup) -> Unit,
    onRenameOrMergeSpeaker: (speakerId: String, newName: String) -> Unit,
    onReassignSegmentSpeaker: (segmentId: String, targetName: String, explicitTargetId: String?) -> Unit,
    onArchiveUpdated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speakerMap = remember(speakers) { speakers.associateBy { it.id } }
    var editingSpeakerEntry by remember { mutableStateOf<TranscriptEntry?>(null) }
    var editingNoteEntry by remember { mutableStateOf<TranscriptEntry?>(null) }
    var showAuditDialog by remember { mutableStateOf(false) }
    var auditBusy by remember { mutableStateOf(false) }
    var auditProgressText by remember { mutableStateOf("") }
    var auditProgressFraction by remember { mutableStateOf<Float?>(null) }
    var auditError by remember { mutableStateOf<String?>(null) }
    var auditSummary by remember { mutableStateOf("") }
    var auditSuggestions by remember { mutableStateOf<List<SpeakerAuditSuggestion>>(emptyList()) }
    var selectedSuggestionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var auditDoneMessage by remember { mutableStateOf<String?>(null) }
    var sourceFilter by remember { mutableStateOf("all") }
    val sourceFilteredSegments = remember(segments, sourceFilter) {
        when (sourceFilter) {
            "live" -> segments.filter { it.source != "upload" }
            "upload" -> segments.filter { it.source == "upload" }
            else -> segments
        }
    }
    val filtered = remember(sourceFilteredSegments, searchQuery, speakerMap, speakers) {
        val terms = extractSearchTerms(searchQuery)
        if (terms.isEmpty()) sourceFilteredSegments
        else {
            val knownSpeakerNames = speakers.map { normalizeSearchText(it.name).trim() }
                .filter { it.isNotBlank() }
                .toSet()
            val speakerTerms = mutableListOf<String>()
            val otherTerms = mutableListOf<String>()
            for (term in terms) {
                val norm = normalizeSearchText(term)
                if (norm in knownSpeakerNames || norm == "ik") {
                    speakerTerms.add(term)
                } else {
                    otherTerms.add(term)
                }
            }
            val useSpeakerOr = speakerTerms.size >= 2
            val requiredOther = if (otherTerms.size > 1) {
                otherTerms.filterNot { normalizeSearchText(it) in OPTIONAL_COMPANY_SUFFIXES }
                    .ifEmpty { otherTerms }
            } else {
                otherTerms
            }

            segments.filter { entry ->
                val spName = speakerMap[entry.speakerId]?.name ?: entry.speakerId
                val callMeta = if (entry.entryType == "call") {
                    val dirLabel = when (entry.callDirection) {
                        "incoming" -> "inkomend telefoongesprek van"
                        "outgoing" -> "uitgaand telefoongesprek naar"
                        "missed" -> "gemist telefoongesprek van"
                        else -> "telefoongesprek"
                    }
                    "$dirLabel ${entry.phoneNumber}"
                } else {
                    ""
                }
                val rawHaystack = "${entry.text} $spName ${entry.topic} ${entry.locationLabel} $callMeta ${entry.notes}"
                val normHaystack = normalizeSearchText(rawHaystack)
                val compactHaystack = compactSearchText(rawHaystack)
                val words = normHaystack.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }

                if (useSpeakerOr) {
                    val normSp = normalizeSearchText(spName)
                    val speakerMatched = speakerTerms.any { st ->
                        val nst = normalizeSearchText(st)
                        normSp.contains(nst) || termMatches(st, normHaystack, compactHaystack, words)
                    }
                    speakerMatched && requiredOther.all { termMatches(it, normHaystack, compactHaystack, words) }
                } else {
                    (speakerTerms + requiredOther).all { termMatches(it, normHaystack, compactHaystack, words) }
                }
            }
        }
    }

    var rawHourGroups by remember { mutableStateOf<List<RawAudioHourGroup>>(emptyList()) }
    LaunchedEffect(segments) {
        rawHourGroups = withContext(Dispatchers.IO) { archive.listRawAudioHours() }
    }
    val rawHourByKey = remember(rawHourGroups) { rawHourGroups.associateBy { it.hourKey } }

    val groupedByHour = remember(filtered) {
        val hourChronoComparator = Comparator<String> { a, b ->
            val dateA = a.substringBefore("T")
            val dateB = b.substringBefore("T")
            val dateCmp = dateB.compareTo(dateA)
            if (dateCmp != 0) dateCmp else b.compareTo(a)
        }
        filtered
            .groupBy { LocalArchive.canonicalHourKey(it) }
            .toSortedMap(hourChronoComparator)
            .mapValues { (_, items) ->
                items.sortedWith(LocalArchive.segmentChronologicalComparator).reversed()
            }
    }

    val playableClipNames = remember(filtered) {
        filtered
            .filter { it.entryType != "call" && it.clipFileName.isNotBlank() && archive.hasPlayableAudio(it.clipFileName) }
            .sortedWith(LocalArchive.segmentChronologicalComparator)
            .reversed()
            .map { it.clipFileName }
            .distinct()
    }
    val transcriptEntries = remember(filtered) {
        filtered.filter { it.entryType != "call" }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterTabButton(
            text = "Alle Tijdlijn",
            selected = sourceFilter == "all",
            onClick = { sourceFilter = "all" }
        )
        FilterTabButton(
            text = "Live Opnames",
            selected = sourceFilter == "live",
            onClick = { sourceFilter = "live" }
        )
        FilterTabButton(
            text = "Geïmporteerde Bestanden",
            selected = sourceFilter == "upload",
            onClick = { sourceFilter = "upload" }
        )
    }
    Spacer(modifier = Modifier.height(8.dp))

    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Zoek op tekst, spreker of locatie (bv. aandelen, dorpsplein, brecht)...", color = MutedZinc) },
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
    if (transcriptEntries.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        Surface(
            onClick = {
                auditError = null
                auditDoneMessage = null
                showAuditDialog = true
            },
            shape = RoundedCornerShape(14.dp),
            color = SurfaceCard,
            border = GlassStroke,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.People,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = "Controleer sprekers in tijdlijn",
                            color = InkLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (playableClipNames.isNotEmpty()) {
                                "${transcriptEntries.size} regels · ${playableClipNames.size} audio-opnames beschikbaar"
                            } else {
                                "${transcriptEntries.size} regels controleren op fouten"
                            },
                            color = MutedZinc,
                            fontSize = 10.sp
                        )
                    }
                }
                Text(
                    text = "Scan",
                    color = AccentBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(12.dp))

    if (groupedByHour.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 24.dp)
            ) {
                Text(
                    text = if (segments.isEmpty()) "Nog geen opnames uitgeschreven" else "Geen resultaten gevonden",
                    color = MutedZinc,
                    fontSize = 14.sp
                )
                if (segments.isEmpty() && linkedBackupFolder.isBlank()) {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        border = GlassStroke,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Eerdere back-up terugzetten?",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = InkLight
                            )
                            Text(
                                text = "Kies één keer je Daglog-map om scripten en tijdlijn automatisch terug te laden.",
                                fontSize = 12.sp,
                                color = MutedZinc
                            )
                            Button(
                                onClick = onLinkBackupFolder,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentBlue,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Koppel & herstel")
                            }
                        }
                    }
                }
            }
        }
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        groupedByHour.forEach { (hourKey, entries) ->
            item(key = "hdr-$hourKey") {
                val rawHour = rawHourByKey[hourKey]
                val isHourBusy = loadingHourKey == hourKey
                val isHourPlaying = activePlaybackEntryId == "hour-$hourKey" && isPlaybackPlaying
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${hourKey.substringBefore("T")} · ${LocalArchive.formatHourRange(hourKey)} (${entries.size})",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = MutedZinc,
                        modifier = Modifier.weight(1f)
                    )
                    if (rawHour != null) {
                        Surface(
                            onClick = { if (!isHourBusy) onPlayHourGroup(rawHour) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isHourPlaying) AccentBlue else AccentBlue.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHourPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "Beluister volledig uur",
                                    tint = if (isHourPlaying) Color.White else AccentBlue,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (isHourBusy) "Laden..." else "Heel uur",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isHourPlaying) Color.White else InkLight
                                )
                            }
                        }
                    }
                }
            }
            itemsIndexed(entries, key = { idx, item -> "${hourKey}_${idx}_${item.id}" }) { _, entry ->
                val sp = speakerMap[entry.speakerId]
                val hasAudio = archive.hasPlayableAudio(entry.clipFileName)
                val isCurrentAudio = activePlaybackEntryId == entry.id
                val isPlaying = isCurrentAudio && isPlaybackPlaying

                SwipeableTimelineItemWrapper(
                    itemId = entry.id,
                    isBlurred = entry.isBlurred,
                    onDelete = { delId ->
                        val updated = segments.filter { it.id != delId }
                        archive.saveSegments(updated)
                        onArchiveUpdated()
                    }
                ) { currentlyBlurred ->
                    TimelineFlipCard(
                        entry = entry.copy(text = if (currentlyBlurred) "••••••••••••••••••••••••" else entry.text),
                        speaker = sp,
                        avatarFile = sp?.let { archive.getAvatarFile(it.avatarFileName) },
                        searchQuery = searchQuery,
                        hasAudio = hasAudio,
                        isCurrentAudio = isCurrentAudio,
                        isPlaying = isPlaying,
                        onPlayEntry = { onPlayEntry(entry) },
                        onEditSpeaker = { editingSpeakerEntry = entry },
                        onEditNote = { editingNoteEntry = entry },
                        onToggleBlur = {
                            archive.updateSegmentBlur(entry.id, !entry.isBlurred)
                            onArchiveUpdated()
                        }
                    )
                }
            }
        }
    }

    editingSpeakerEntry?.let { targetEntry ->
        val currentSpeaker = speakerMap[targetEntry.speakerId]
        val currentName = currentSpeaker?.name ?: targetEntry.speakerId
        val speakerSegmentCount = remember(segments, targetEntry.speakerId) {
            segments.count { it.speakerId == targetEntry.speakerId }
        }
        val otherSpeakers = remember(speakers, targetEntry.speakerId) {
            speakers.filter { it.id != targetEntry.speakerId }
        }
        var draftName by remember(targetEntry.id, currentName) { mutableStateOf(currentName) }
        var selectedExistingId by remember(targetEntry.id) { mutableStateOf<String?>(null) }
        var applyToAll by remember(targetEntry.id) { mutableStateOf(true) }

        val trimmedDraft = draftName.trim()
        val matchedOther = otherSpeakers.find {
            (selectedExistingId != null && it.id == selectedExistingId && it.name.equals(trimmedDraft, ignoreCase = true)) ||
                it.name.equals(trimmedDraft, ignoreCase = true)
        }

        AlertDialog(
            onDismissRequest = { editingSpeakerEntry = null },
            containerColor = DialogSurface,
            shape = RoundedCornerShape(26.dp),
            title = {
                Text(
                    text = "Spreker aanpassen",
                    fontWeight = FontWeight.SemiBold,
                    color = InkLight
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Huidige spreker: $currentName ($speakerSegmentCount ${if (speakerSegmentCount == 1) "fragment" else "fragmenten"})",
                        fontSize = 12.sp,
                        color = MutedZinc
                    )

                    OutlinedTextField(
                        value = draftName,
                        onValueChange = {
                            draftName = it
                            selectedExistingId = null
                        },
                        singleLine = true,
                        label = { Text("Naam van spreker") },
                        placeholder = { Text("bv. Stijn, Brecht...", color = MutedZinc) },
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

                    if (otherSpeakers.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Of kies een bekende spreker:",
                                fontSize = 11.sp,
                                color = MutedZinc
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                otherSpeakers.forEach { sp ->
                                    val isChosen = matchedOther?.id == sp.id
                                    Surface(
                                        onClick = {
                                            draftName = sp.name
                                            selectedExistingId = sp.id
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isChosen) AccentBlue else SurfaceInset,
                                        border = if (isChosen) null else GlassStroke
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isChosen) Color.White else Color(sp.colorHex))
                                            )
                                            Text(
                                                text = sp.name,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (isChosen) Color.White else InkLight
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Wat moet Mike Drop aanpassen?",
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = { applyToAll = true },
                                shape = RoundedCornerShape(12.dp),
                                color = if (applyToAll) AccentBlue else SurfaceInset,
                                border = if (applyToAll) null else GlassStroke,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
                                ) {
                                    Text(
                                        text = "Alles van spreker",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (applyToAll) Color.White else InkLight,
                                        maxLines = 1
                                    )
                                }
                            }
                            Surface(
                                onClick = { applyToAll = false },
                                shape = RoundedCornerShape(12.dp),
                                color = if (!applyToAll) AccentBlue else SurfaceInset,
                                border = if (!applyToAll) null else GlassStroke,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
                                ) {
                                    Text(
                                        text = "Alleen dit blok",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (!applyToAll) Color.White else InkLight,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        val hintText = when {
                            trimmedDraft.isEmpty() -> "Vul een naam in om op te slaan."
                            applyToAll && matchedOther != null ->
                                "Voegt alle $speakerSegmentCount fragmenten van '$currentName' samen met bestaande spreker '${matchedOther.name}' (incl. scripten & herkenning)."
                            applyToAll ->
                                "Past alle $speakerSegmentCount fragmenten van '$currentName', de scripten én toekomstige herkenning aan naar '$trimmedDraft'."
                            matchedOther != null ->
                                "Koppelt alleen dit fragment aan bestaande spreker '${matchedOther.name}'."
                            else ->
                                "Koppelt alleen dit fragment aan '$trimmedDraft'."
                        }
                        Text(
                            text = hintText,
                            fontSize = 11.sp,
                            color = MutedZinc
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = trimmedDraft.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    onClick = {
                        if (applyToAll) {
                            onRenameOrMergeSpeaker(targetEntry.speakerId, trimmedDraft)
                        } else {
                            onReassignSegmentSpeaker(targetEntry.id, trimmedDraft, matchedOther?.id)
                        }
                        editingSpeakerEntry = null
                    }
                ) {
                    Text("Opslaan")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSpeakerEntry = null }) {
                    Text("Annuleer", color = MutedZinc)
                }
            }
        )
    }

    editingNoteEntry?.let { target ->
        var noteDraft by remember(target.id) { mutableStateOf(target.notes) }
        AlertDialog(
            onDismissRequest = { editingNoteEntry = null },
            title = { Text("Notitie bij gesprekskaart", color = InkLight, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Schrijf of bewerk een persoonlijke notitie voor dit gesprek:", fontSize = 12.sp, color = MutedZinc)
                    OutlinedTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it },
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        placeholder = { Text("Bijv. Belangrijke afspraak / terugbellen...", color = MutedZinc) },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = GlassBorder,
                            focusedContainerColor = SurfaceInset,
                            unfocusedContainerColor = SurfaceInset,
                            focusedTextColor = InkLight,
                            unfocusedTextColor = InkLight
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    onClick = {
                        archive.updateSegmentNotes(target.id, noteDraft)
                        onArchiveUpdated()
                        editingNoteEntry = null
                    }
                ) {
                    Text("Opslaan")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteEntry = null }) {
                    Text("Annuleer", color = MutedZinc)
                }
            }
        )
    }

    if (showAuditDialog) {
        val entryById = remember(segments) { segments.associateBy { it.id } }

        fun runTextAudit() {
            val serverUrl = archive.serverUrl.trim()
            if (serverUrl.isBlank()) {
                auditError = "Stel eerst je Server-URL in bij Instellingen."
                return
            }
            val targets = transcriptEntries
                .sortedWith(LocalArchive.segmentChronologicalComparator)
                .takeLast(240)
            if (targets.isEmpty()) {
                auditError = "Geen tekstfragmenten gevonden om te controleren."
                return
            }
            auditBusy = true
            auditError = null
            auditDoneMessage = null
            auditSummary = ""
            auditSuggestions = emptyList()
            selectedSuggestionIds = emptySet()
            auditProgressFraction = null
            auditProgressText = "Tijdlijn controleren op foute sprekers..."

            scope.launch {
                try {
                    val batches = targets.chunked(120)
                    val allSuggestions = mutableListOf<SpeakerAuditSuggestion>()
                    var lastSummary = ""
                    val currentSpeakers = withContext(Dispatchers.IO) { archive.loadSpeakers() }

                    batches.forEachIndexed { idx, batch ->
                        auditProgressText = if (batches.size > 1) {
                            "Deel ${idx + 1} van ${batches.size} controleren (${batch.size} regels)..."
                        } else {
                            "${batch.size} tijdlijnregels controleren..."
                        }
                        auditProgressFraction = (idx.toFloat()) / batches.size.toFloat()
                        val res = withContext(Dispatchers.IO) {
                            DaglogApiClient.auditTimelineSpeakers(
                                serverUrl = serverUrl,
                                entries = batch,
                                knownSpeakers = currentSpeakers
                            )
                        }
                        allSuggestions.addAll(res.suggestions)
                        if (res.summary.isNotBlank()) lastSummary = res.summary
                    }

                    val deduped = allSuggestions.distinctBy { it.segmentId }
                    auditSuggestions = deduped
                    selectedSuggestionIds = deduped.map { it.segmentId }.toSet()
                    auditSummary = if (deduped.isEmpty()) {
                        lastSummary.ifBlank { "Geen duidelijke sprekerfouten gevonden in de gecontroleerde fragmenten." }
                    } else {
                        "${deduped.size} mogelijke aanpassing${if (deduped.size == 1) "" else "en"} gevonden. Vink aan wat je wilt toepassen."
                    }
                    auditProgressFraction = 1f
                } catch (e: Throwable) {
                    auditError = e.message ?: "Kon sprekers niet controleren."
                } finally {
                    auditBusy = false
                    auditProgressText = ""
                    auditProgressFraction = null
                }
            }
        }

        fun runAudioRediarize(clipLimit: Int) {
            val serverUrl = archive.serverUrl.trim()
            if (serverUrl.isBlank()) {
                auditError = "Stel eerst je Server-URL in bij Instellingen."
                return
            }
            val clipsToRun = playableClipNames.take(clipLimit)
            if (clipsToRun.isEmpty()) {
                auditError = "Geen opgeslagen audiobestanden gevonden bij deze tijdlijn."
                return
            }
            auditBusy = true
            auditError = null
            auditDoneMessage = null
            auditSummary = ""
            auditSuggestions = emptyList()
            selectedSuggestionIds = emptySet()

            scope.launch {
                var succeeded = 0
                var totalReplaced = 0
                var lastErr: String? = null
                try {
                    clipsToRun.forEachIndexed { idx, clipName ->
                        auditProgressText = "Audio ${idx + 1} van ${clipsToRun.size} opnieuw beluisteren..."
                        auditProgressFraction = idx.toFloat() / clipsToRun.size.toFloat()
                        try {
                            val file = archive.getAudioFile(clipName)
                            if (!file.exists() || file.length() < 1_000L) return@forEachIndexed
                            val durationSec = withContext(Dispatchers.IO) {
                                runCatching {
                                    val retriever = MediaMetadataRetriever()
                                    try {
                                        retriever.setDataSource(file.absolutePath)
                                        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                                        (durMs / 1000.0).coerceAtLeast(1.0)
                                    } finally {
                                        runCatching { retriever.release() }
                                    }
                                }.getOrDefault(60.0)
                            }
                            val currentSpeakers = withContext(Dispatchers.IO) { archive.loadSpeakers() }
                            val result = withContext(Dispatchers.IO) {
                                DaglogApiClient.transcribeClip(
                                    serverUrl = serverUrl,
                                    audioFile = file,
                                    durationSec = durationSec,
                                    knownSpeakers = currentSpeakers,
                                    languageHint = archive.languageHint
                                )
                            }
                            if (result.isSpeechDetected && result.segments.isNotEmpty()) {
                                val written = withContext(Dispatchers.IO) {
                                    archive.replaceClipTranscript(clipName, result)
                                }
                                if (written > 0) {
                                    succeeded++
                                    totalReplaced += written
                                    onArchiveUpdated()
                                }
                            }
                        } catch (clipErr: Throwable) {
                            lastErr = clipErr.message ?: clipErr.javaClass.simpleName
                        }
                    }

                    auditDoneMessage = if (succeeded > 0) {
                        "$succeeded opname${if (succeeded == 1) "" else "s"} opnieuw geanalyseerd op echte stemklank ($totalReplaced regels bijgewerkt)."
                    } else {
                        lastErr ?: "Kon geen opnames opnieuw analyseren."
                    }
                } finally {
                    auditBusy = false
                    auditProgressText = ""
                    auditProgressFraction = null
                }
            }
        }

        AlertDialog(
            onDismissRequest = { if (!auditBusy) showAuditDialog = false },
            containerColor = DialogSurface,
            title = {
                Text(
                    text = "Sprekers in tijdlijn controleren",
                    color = InkLight,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "Spoor verkeerd toegewezen sprekers op in bestaande gesprekken of laat opgeslagen audio opnieuw beluisteren met de nieuwe stemscheiding.",
                        color = MutedZinc,
                        fontSize = 12.sp
                    )

                    if (auditBusy) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = auditProgressText.ifBlank { "Bezig met controleren..." },
                                color = InkLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            val frac = auditProgressFraction
                            if (frac != null) {
                                LinearProgressIndicator(
                                    progress = { frac.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = AccentBlue,
                                    trackColor = TrackColor
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = AccentBlue,
                                    trackColor = TrackColor
                                )
                            }
                        }
                    } else {
                        Button(
                            onClick = { runTextAudit() },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.People,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Snelle controle (tekst & info-fiches)", fontSize = 12.sp)
                        }

                        if (playableClipNames.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = SurfaceInset,
                                border = GlassStroke,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Mic,
                                            contentDescription = null,
                                            tint = AccentBlue,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Herluister opgeslagen audio (stemklank)",
                                            color = InkLight,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = "Gebruikt echte stemscheiding op je opgeslagen .m4a-clips en zet meteen de tijdsvolgorde juist.",
                                        color = MutedZinc,
                                        fontSize = 11.sp
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val recentCount = minOf(5, playableClipNames.size)
                                        OutlinedButton(
                                            onClick = { runAudioRediarize(recentCount) },
                                            border = GlassStroke,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text("Laatste $recentCount", color = InkLight, fontSize = 11.sp)
                                        }
                                        if (playableClipNames.size > 5) {
                                            OutlinedButton(
                                                onClick = { runAudioRediarize(playableClipNames.size) },
                                                border = GlassStroke,
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Text("Alle ${playableClipNames.size}", color = AccentBlue, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    auditError?.let { err ->
                        Text(text = err, color = RecordRed, fontSize = 12.sp)
                    }

                    auditDoneMessage?.let { done ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x2630D158),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = done,
                                color = Color(0xFF30D158),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (auditSummary.isNotBlank()) {
                        Text(
                            text = auditSummary,
                            color = InkLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    if (auditSuggestions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            auditSuggestions.forEach { sug ->
                                val isChecked = sug.segmentId in selectedSuggestionIds
                                val seg = entryById[sug.segmentId]
                                val clock = seg?.startTimeIso?.substringAfter("T", "")?.take(5).orEmpty()
                                Surface(
                                    onClick = {
                                        selectedSuggestionIds = if (isChecked) {
                                            selectedSuggestionIds - sug.segmentId
                                        } else {
                                            selectedSuggestionIds + sug.segmentId
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isChecked) Color(0x240A84FF) else SurfaceInset,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isChecked) AccentBlue else GlassBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = 2.dp)
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .background(if (isChecked) AccentBlue else Color.Transparent)
                                                .border(1.5.dp, if (isChecked) AccentBlue else MutedZinc, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isChecked) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (clock.isNotBlank()) {
                                                    Text(
                                                        text = clock,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = MutedZinc,
                                                        fontSize = 10.sp
                                                    )
                                                }
                                                Text(
                                                    text = "${sug.currentSpeakerName} → ${sug.suggestedSpeakerLabel}",
                                                    color = InkLight,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                            if (seg != null) {
                                                Text(
                                                    text = "\"${seg.text.take(120)}${if (seg.text.length > 120) "…" else ""}\"",
                                                    color = MutedZinc,
                                                    fontSize = 11.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (sug.reason.isNotBlank()) {
                                                Text(
                                                    text = sug.reason,
                                                    color = AccentBlue,
                                                    fontSize = 10.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                val toApply = auditSuggestions.filter { it.segmentId in selectedSuggestionIds }
                if (toApply.isNotEmpty() && !auditBusy) {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                        onClick = {
                            scope.launch {
                                val changed = withContext(Dispatchers.IO) {
                                    archive.applySpeakerAuditSuggestions(toApply)
                                }
                                onArchiveUpdated()
                                auditSuggestions = emptyList()
                                selectedSuggestionIds = emptySet()
                                auditSummary = ""
                                auditDoneMessage = "$changed fragment${if (changed == 1) "" else "en"} aangepast (incl. scripten & back-up)."
                                Toast.makeText(
                                    context,
                                    "$changed spreker${if (changed == 1) "" else "s"} aangepast",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Text("Pas ${toApply.size} toe")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !auditBusy,
                    onClick = { showAuditDialog = false }
                ) {
                    Text("Sluiten", color = MutedZinc)
                }
            }
        )
    }
}
