package studio.arite.lunaris.programs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

/** Program icons as PNGs under files/icons: taken from the program's exe, or a picture the user chose. */
object ProgramIcons {
    /** Pictures are cropped square and kept at this size; exe icons keep their own. */
    private const val PICTURE_SIZE = 512

    private val cache = LruCache<String, ImageBitmap>(48)

    private fun dir(context: Context) = File(context.filesDir, "icons").apply { mkdirs() }

    fun cached(name: String): ImageBitmap? = cache.get(name)

    /** Blocks: call off the main thread. */
    fun load(context: Context, name: String): ImageBitmap? = cache.get(name)
        ?: BitmapFactory.decodeFile(File(dir(context), name).path)?.asImageBitmap()?.also { cache.put(name, it) }

    /** A saved icon, and the colours it suggests for its tile; null palette for a colourless icon. */
    class Saved(val name: String, val palette: Palette?)

    /** Saves the exe's own icon for program [id], or returns null if it has none. Blocks. */
    fun fromExe(context: Context, exe: File, id: String): Saved? {
        val bitmap = ExeIcon.read(exe) ?: return null
        return save(context, bitmap, id)
    }

    /** Saves a picture from the photo picker for program [id], cropped square. Blocks. */
    fun fromPicture(context: Context, uri: Uri, id: String): Saved? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val shortest = minOf(info.size.width, info.size.height)
            val scale = PICTURE_SIZE.toFloat() / shortest
            if (scale < 1f) decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val side = minOf(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        save(context, square, id)
    }.getOrNull()

    /** Removes an icon a program no longer uses. */
    fun delete(context: Context, name: String?) {
        if (name.isNullOrEmpty()) return
        cache.remove(name)
        File(dir(context), name).delete()
    }

    private fun save(context: Context, bitmap: Bitmap, id: String): Saved? {
        // A new name each time, so screens showing the old picture let go of it.
        val name = "$id-${System.currentTimeMillis()}.png"
        val file = File(dir(context), name)
        val ok = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (!ok) {
            file.delete()
            return null
        }
        cache.put(name, bitmap.asImageBitmap())
        return Saved(name, paletteOf(bitmap))
    }

    /**
     * The icon's dominant hue as a tile palette: light at the top left, deeper and slightly turned
     * at the bottom right. Greys and near-blacks suggest nothing.
     */
    private fun paletteOf(bitmap: Bitmap): Palette? {
        val small = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        val hsv = FloatArray(3)
        var x = 0.0
        var y = 0.0
        var weight = 0.0
        var saturation = 0.0
        for (py in 0 until small.height) for (px in 0 until small.width) {
            val pixel = small.getPixel(px, py)
            if (AndroidColor.alpha(pixel) < 128) continue
            AndroidColor.colorToHSV(pixel, hsv)
            val w = (hsv[1] * hsv[2]).toDouble()
            val angle = Math.toRadians(hsv[0].toDouble())
            x += cos(angle) * w
            y += sin(angle) * w
            weight += w
            saturation += hsv[1] * w
        }
        if (weight < 1.0 || saturation / weight < 0.18) return null
        val hue = ((Math.toDegrees(atan2(y, x)) + 360) % 360).toFloat()
        val s = (saturation / weight).toFloat().coerceIn(0.35f, 0.8f)
        return Palette(
            Color(AndroidColor.HSVToColor(floatArrayOf(hue, s * 0.8f, 0.92f))),
            Color(AndroidColor.HSVToColor(floatArrayOf((hue + 18f) % 360f, s, 0.42f))),
        )
    }
}
