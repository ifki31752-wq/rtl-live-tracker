package mv.rtltracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Purple = Color(0xFF8B5CF6)
val Blue = Color(0xFF3B82F6)
val Warning = Color(0xFFFBBF24)

private val Colors = darkColorScheme(
    primary = Purple,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2E2154),
    onPrimaryContainer = Color(0xFFE9DDFF),
    secondary = Blue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF172A4D),
    onSecondaryContainer = Color(0xFFD6E4FF),
    background = Color.Black,
    onBackground = Color(0xFFEDEDF2),
    surface = Color(0xFF0B0B10),
    onSurface = Color(0xFFEDEDF2),
    surfaceVariant = Color(0xFF1A1A22),
    onSurfaceVariant = Color(0xFFA4A4B3),
    surfaceContainer = Color(0xFF111118),
    surfaceContainerHigh = Color(0xFF17171F),
    outline = Color(0xFF34343F),
)

@Composable
fun RtlTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)
