package nl.daglog.recorder

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val BgCanvas = Color(0xFF000000)
internal val SurfaceCard = Color(0xB81C1C1E)
internal val DialogSurface = Color(0xF01C1C1E)
internal val SurfaceInset = Color(0x14FFFFFF)
internal val GlassBorder = Color(0x21FFFFFF)
internal val TrackColor = Color(0x26FFFFFF)
internal val GlassStroke = BorderStroke(1.dp, GlassBorder)
internal val InkLight = Color(0xFFF5F5F7)
internal val AccentBlue = Color(0xFF0A84FF)
internal val RecordRed = Color(0xFFFF3B30)
internal val MutedZinc = Color(0x99EBEBF5)

@Composable
fun DaglogTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AccentBlue,
            secondary = AccentBlue,
            background = BgCanvas,
            surface = SurfaceCard,
            onBackground = InkLight,
            onSurface = InkLight,
            outline = GlassBorder
        ),
        content = content
    )
}
