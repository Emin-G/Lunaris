package studio.arite.lunaris.display

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.annotation.Keep
import java.io.File

object Compositor {
    init {
        System.loadLibrary("lunaris_compositor")
    }

    const val POINTER_DOWN = 0
    const val POINTER_MOVE = 1
    const val POINTER_UP = 2

    const val BUTTON_LEFT = 0x110
    const val BUTTON_RIGHT = 0x111
    const val BUTTON_MIDDLE = 0x112

    fun socket(context: Context): File = File(context.filesDir, "run/wayland-0")

    fun start(context: Context, width: Int, height: Int, dpi: Int): Boolean {
        val socket = socket(context)
        socket.parentFile?.apply {
            mkdirs()
            setReadable(false, false)
            setWritable(false, false)
            setExecutable(false, false)
            setReadable(true, true)
            setWritable(true, true)
            setExecutable(true, true)
        }
        return nativeStart(socket.path, width, height, dpi)
    }

    private var surface: Surface? = null

    fun setSurface(surface: Surface) {
        this.surface = surface
        nativeSetSurface(surface)
    }

    /** Detaches [surface] unless another one has replaced it meanwhile. */
    fun releaseSurface(surface: Surface) {
        if (this.surface !== surface) return
        this.surface = null
        nativeSetSurface(null)
    }

    fun pointer(action: Int, x: Float, y: Float, button: Int = BUTTON_LEFT) = nativePointer(action, x, y, button)

    /** Wheel motion in notches, positive right and down. */
    fun scroll(dx: Float, dy: Float) = nativeScroll(dx, dy)

    fun key(evdevCode: Int, pressed: Boolean) = nativeKey(evdevCode, pressed)

    /** Puts the windows of programs running in [prefix] on screen and hides the rest; null shows all. */
    fun showPrefix(prefix: File?) = nativeShowPrefix(prefix?.path?.toByteArray())

    /**
     * A program is starting in [prefix] (null cancels): [windowReadyListener] hears once its first
     * window can be seen, which with [maximize] means its main window already fills the screen.
     */
    fun expectWindow(prefix: File?, maximize: Boolean) = nativeExpectWindow(prefix?.path?.toByteArray(), maximize)

    /** Called on the main thread with the prefix given to [expectWindow]. */
    @Volatile
    var windowReadyListener: ((File) -> Unit)? = null

    @Keep
    @JvmStatic
    private fun onWindowReady(prefix: String) {
        main.post { windowReadyListener?.invoke(File(prefix)) }
    }

    /** Finished text, then the new composition (empty clears it), applied by Wine in one step. */
    fun text(commit: String, preedit: String) = nativeText(commit.toByteArray(), preedit.toByteArray())

    /** Whether the focused Wine window takes text, and its caret in display pixels (empty when unknown). */
    data class TextInput(val enabled: Boolean, val caret: Rect)

    private val main = Handler(Looper.getMainLooper())

    /** Called on the main thread. */
    @Volatile
    var textInputListener: ((TextInput) -> Unit)? = null

    @Keep
    @JvmStatic
    private fun onTextInput(enabled: Boolean, x: Int, y: Int, width: Int, height: Int) {
        val state = TextInput(enabled, Rect(x, y, x + width, y + height))
        main.post { textInputListener?.invoke(state) }
    }

    @JvmStatic
    private external fun nativeStart(socket: String, width: Int, height: Int, dpi: Int): Boolean

    @JvmStatic
    private external fun nativeSetSurface(surface: Surface?)

    @JvmStatic
    private external fun nativePointer(action: Int, x: Float, y: Float, button: Int)

    @JvmStatic
    private external fun nativeKey(code: Int, pressed: Boolean)

    @JvmStatic
    private external fun nativeScroll(dx: Float, dy: Float)

    @JvmStatic
    private external fun nativeText(commit: ByteArray, preedit: ByteArray)

    @JvmStatic
    private external fun nativeShowPrefix(prefix: ByteArray?)

    @JvmStatic
    private external fun nativeExpectWindow(prefix: ByteArray?, maximize: Boolean)
}
