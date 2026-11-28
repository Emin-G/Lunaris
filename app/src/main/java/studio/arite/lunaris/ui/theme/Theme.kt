package studio.arite.lunaris.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LunarisColors = darkColorScheme(
    primary = Color(0xFFC9D6FF),
    onPrimary = Color(0xFF0B1024),
    background = Color(0xFF070A16),
    onBackground = Color(0xFFE6E9F5),
    surface = Color(0xFF0E1328),
    onSurface = Color(0xFFE6E9F5),
)

@Composable
fun LunarisTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LunarisColors, content = content)
}
