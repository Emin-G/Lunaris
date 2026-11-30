package studio.arite.lunaris.display

import android.content.Context
import android.view.Surface
import java.io.File

object Compositor {
    init {
        System.loadLibrary("lunaris_compositor")
    }

    const val POINTER_DOWN = 0
    const val POINTER_MOVE = 1
    const val POINTER_UP = 2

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

    fun setSurface(surface: Surface?) = nativeSetSurface(surface)

    fun pointer(action: Int, x: Float, y: Float) = nativePointer(action, x, y)

    fun key(evdevCode: Int, pressed: Boolean) = nativeKey(evdevCode, pressed)

    @JvmStatic
    private external fun nativeStart(socket: String, width: Int, height: Int, dpi: Int): Boolean

    @JvmStatic
    private external fun nativeSetSurface(surface: Surface?)

    @JvmStatic
    private external fun nativePointer(action: Int, x: Float, y: Float)

    @JvmStatic
    private external fun nativeKey(code: Int, pressed: Boolean)
}
