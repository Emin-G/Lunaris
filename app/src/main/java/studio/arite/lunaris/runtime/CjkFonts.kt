package studio.arite.lunaris.runtime

import android.graphics.fonts.FontStyle
import android.graphics.fonts.SystemFonts
import android.util.Log
import studio.arite.lunaris.BuildConfig
import java.io.File
import java.util.Locale

/**
 * The device's CJK system font, lent to Wine for the scripts its own fonts lack. Every Android
 * build ships one (AOSP's is Noto Sans CJK), but vendors rename and replace it, so it is found by
 * what it can draw rather than by file name.
 */
internal class CjkFonts private constructor(
    val file: File,
    /** Family names by region (KR, JP, SC, TC, HK), most wanted first. */
    val families: List<String>,
    /** Monospaced families in the same order, if the file has them. */
    val monoFamilies: List<String>,
) {
    /** The best family for a region, falling back to the first. */
    fun family(region: String, mono: Boolean = false): String {
        val list = if (mono && monoFamilies.isNotEmpty()) monoFamilies else families
        return list.firstOrNull { it.endsWith(" $region") } ?: list.first()
    }

    companion object {
        private const val TAG = "LunarisFonts"
        private const val MIN_GLYPHS = 20000
        private val FONT_FILES = setOf("ttc", "otf", "ttf")
        private val REGION = Regex("""\b(KR|JP|SC|TC|HK)$""")

        fun find(locale: Locale = Locale.getDefault()): CjkFonts? {
            val order = regionOrder(locale)
            // Variable fonts are listed at whatever weights fonts.xml names, so don't filter on weight.
            // Vendors also drop AOSP's fonts from fonts.xml while keeping the files, so look there too.
            val listed = SystemFonts.getAvailableFonts()
                .filter { it.style.slant == FontStyle.FONT_SLANT_UPRIGHT }
                .mapNotNull { it.file }
            val shipped = File("/system/fonts").listFiles { f -> f.extension.lowercase() in FONT_FILES }.orEmpty()
            val candidates = (listed + shipped).distinct().sortedByDescending { "Sans" in it.name }
            for (file in candidates) {
                val covers = FontNames.covers(file, "한あ漢")
                // A real CJK font has tens of thousands of glyphs; supplements covering a few don't count.
                val glyphs = if (covers) FontNames.glyphCount(file) else 0
                if (BuildConfig.DEBUG && (covers || "CJK" in file.name)) {
                    Log.d(TAG, "CJK candidate $file: covers=$covers glyphs=$glyphs")
                }
                if (glyphs < MIN_GLYPHS) continue
                val names = FontNames.families(file) ?: continue
                val (mono, proportional) = names.distinct().partition { "Mono" in it }
                if (proportional.isEmpty()) continue
                return CjkFonts(file, sortByRegion(proportional, order), sortByRegion(mono, order))
            }
            return null
        }

        private fun regionOrder(locale: Locale): List<String> = when (locale.language) {
            "ja" -> listOf("JP", "KR", "SC", "TC", "HK")
            "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) {
                listOf("TC", "HK", "SC", "JP", "KR")
            } else {
                listOf("SC", "TC", "HK", "JP", "KR")
            }
            else -> listOf("KR", "JP", "SC", "TC", "HK")
        }

        private fun sortByRegion(names: List<String>, order: List<String>) = names.sortedBy { name ->
            REGION.find(name)?.value?.let(order::indexOf)?.takeIf { it >= 0 } ?: order.size
        }
    }
}
