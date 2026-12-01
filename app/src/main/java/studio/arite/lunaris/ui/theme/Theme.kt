package studio.arite.lunaris.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Lunaris' own look: night-sky navy, glass panels and soft light, rather than stock Material. */
@Immutable
class LunarisColors(
    val text: Color = Color.White,
    val textSecondary: Color = Color(0xB8E1E8FF),
    val textTertiary: Color = Color(0x94FFFFFF),
    val glass: Color = Color(0x80121834),
    val glassStrong: Color = Color(0xE00B1021),
    val glassBorder: Color = Color(0x1FFFFFFF),
    val hover: Color = Color(0x17FFFFFF),
    val divider: Color = Color(0x0FFFFFFF),
    val primary: Color = Color(0xFFE3E8F8),
    val onPrimary: Color = Color(0xFF0B1228),
    val accent: Color = Color(0xFF7488CF),
    val accentSoft: Color = Color(0xFFB4C3F5),
    val selection: Color = Color(0x24A0B2F0),
    val danger: Color = Color(0xFFBE123C),
    val dangerSoft: Color = Color(0x1FFB7185),
    val dangerText: Color = Color(0xFFFECDD3),
    val scrim: Color = Color(0x6B02040C),
)

object LunarisType {
    val title = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.02).em)
    val heading = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em)
    val body = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.01).em)
    val bodyStrong = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em)
    val caption = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal)
    val label = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.01).em, lineHeight = 19.sp)
}

object LunarisMotion {
    val emphasized = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    val overshoot = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.25f)
    val spring = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    val accelerate = CubicBezierEasing(0.4f, 0f, 1f, 1f)
}

val LocalLunarisColors = staticCompositionLocalOf { LunarisColors() }

object Lunaris {
    val colors: LunarisColors
        @Composable get() = LocalLunarisColors.current
}

private val MaterialBase = darkColorScheme(
    primary = Color(0xFFE3E8F8),
    onPrimary = Color(0xFF0B1228),
    background = Color(0xFF050913),
    onBackground = Color.White,
    surface = Color(0xFF0B1021),
    onSurface = Color.White,
)

@Composable
fun LunarisTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLunarisColors provides LunarisColors()) {
        MaterialTheme(colorScheme = MaterialBase, content = content)
    }
}
