package studio.arite.lunaris.display

import android.content.Context
import android.graphics.Bitmap
import studio.arite.lunaris.BuildConfig
import java.io.File

/** A program that was just quit, handed from its screen to the home screen to animate away. */
object Departure {
    class Pending(val program: String, val frame: Bitmap?)

    @Volatile
    var pending: Pending? = null

    /** Debug builds slow the quit animation down by the factor in files/slowmo, to study it. */
    fun slowdown(context: Context): Float =
        if (!BuildConfig.DEBUG) 1f
        else runCatching { File(context.filesDir, "slowmo").readText().trim().toFloat() }.getOrDefault(1f).coerceIn(1f, 30f)
}
