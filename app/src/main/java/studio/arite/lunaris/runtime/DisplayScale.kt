package studio.arite.lunaris.runtime

import android.content.Context
import kotlin.math.roundToInt

/** How large Windows programs draw, in percent of 96 DPI. */
object DisplayScale {
    const val MIN = 100
    const val MAX = 300
    const val STEP = 25
    private const val PREFS = "display"
    private const val KEY = "scale"

    fun get(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, default(context))

    fun set(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY, percent.coerceIn(MIN, MAX)).apply()
    }

    /** Matches Android's own sizing: 160 dpi is 100%. */
    fun default(context: Context): Int {
        val percent = context.resources.displayMetrics.densityDpi / 160f * 100
        return ((percent / STEP).roundToInt() * STEP).coerceIn(MIN, MAX)
    }
}
