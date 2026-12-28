package mv.rtltracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Teal = Color(0xFF14D3C0)
val Coral = Color(0xFFFF7A66)
val Sand = Color(0xFFF5C97B)
val Lagoon = Color(0xFF0E7490)
val DeepSea = Color(0xFF04141C)
val Warning = Color(0xFFFFC857)

private val Colors = darkColorScheme(
    primary = Teal,
    onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0xFF0B4A47),
    onPrimaryContainer = Color(0xFFB8FFF5),
    secondary = Coral,
    onSecondary = Color(0xFF2B0A05),
    secondaryContainer = Color(0xFF123C4A),
    onSecondaryContainer = Color(0xFFCFF4FF),
    tertiary = Sand,
    background = DeepSea,
    onBackground = Color(0xFFEAF6F6),
    surface = Color(0xFF061A23),
    onSurface = Color(0xFFEAF6F6),
    surfaceVariant = Color(0xFF0F2A35),
    onSurfaceVariant = Color(0xFF9BB8BE),
    surfaceContainer = Color(0xFF0A222C),
    surfaceContainerHigh = Color(0xFF0E2A36),
    surfaceContainerHighest = Color(0xFF12323F),
    outline = Color(0xFF2C4C57),
)

@Composable
fun RtlTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)
