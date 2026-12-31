package nl.daglog.recorder

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AudioLevelWaveform(
    isRecording: Boolean,
    level: Float,
    currentDb: Int,
    peakDb: Int,
    bars: List<Float>
) {
    val quietGray = Color(0x47FFFFFF)
    val softBlue = Color(0xFF5AC8FA)
    val loudRed = RecordRed

    val levelLabel = when {
        !isRecording -> "Geen microfoon actief"
        level < 0.08f -> "Stil"
        level < 0.30f -> "Zacht geluid"
        level < 0.65f -> "Normaal geluid"
        else -> "Hard geluid"
    }
    val levelColor = when {
        !isRecording -> MutedZinc
        level < 0.08f -> MutedZinc
        level < 0.30f -> softBlue
        level < 0.65f -> AccentBlue
        else -> loudRed
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(SurfaceInset)
                .border(1.dp, GlassBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            bars.forEach { value ->
                val clamped = if (isRecording) value.coerceIn(0.08f, 1f) else 0.08f
                val barColor = when {
                    !isRecording -> TrackColor
                    clamped < 0.12f -> quietGray
                    clamped < 0.35f -> softBlue
                    clamped < 0.68f -> AccentBlue
                    else -> loudRed
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height((4f + clamped * 32f).dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(barColor)
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(levelColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = levelLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = levelColor
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isRecording) "~$currentDb dB" else "-- dB",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkLight
                )
                if (peakDb > 0) {
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "(piek ~$peakDb)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MutedZinc
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(TrackColor)
                ) {
                    val fillWidth = (if (isRecording) level.coerceIn(0f, 1f) else 0f) * 64f
                    Box(
                        modifier = Modifier
                            .width(fillWidth.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(levelColor)
                    )
                }
            }
        }
    }
}
