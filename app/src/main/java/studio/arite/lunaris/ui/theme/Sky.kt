package studio.arite.lunaris.ui.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import studio.arite.lunaris.R

/** A home-screen night sky: a vertical wash, a moonlight glow and three drifting nebulae. */
@Immutable
data class Sky(
    val key: String,
    @StringRes val label: Int,
    val top: Color,
    val middle: Color,
    val bottom: Color,
    val glow: Color,
    val nebulae: List<Color>,
) {
    companion object {
        val Midnight = Sky(
            "midnight", R.string.sky_midnight,
            Color(0xFF050913), Color(0xFF091124), Color(0xFF0C1630), Color(0x295A6EB4),
            listOf(Color(0x801E3A8A), Color(0x80312E81), Color(0x80164E63)),
        )
        val Dusk = Sky(
            "dusk", R.string.sky_dusk,
            Color(0xFF07070F), Color(0xFF100F27), Color(0xFF191536), Color(0x248C6EBE),
            listOf(Color(0x803B2A6B), Color(0x801E3A8A), Color(0x804A1D4F)),
        )
        val Moonlight = Sky(
            "moonlight", R.string.sky_moonlight,
            Color(0xFF04060B), Color(0xFF0A0F1A), Color(0xFF101826), Color(0x24AAB9D7),
            listOf(Color(0x8C334155), Color(0x8C1E3A5F), Color(0x8C1E293B)),
        )
        val all = listOf(Midnight, Dusk, Moonlight)

        fun of(key: String?) = all.firstOrNull { it.key == key } ?: Midnight
    }
}
