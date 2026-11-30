package studio.arite.lunaris.display

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class DisplayActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var view: DisplayView
    private var twoFingerStart = 0L

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        val metrics = resources.displayMetrics
        Compositor.start(this, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)

        view = DisplayView(this)
        view.holder.addCallback(this)
        view.setOnTouchListener { _, event -> onPointer(event) }
        setContentView(view)
        view.requestFocus()
    }

    private fun onPointer(event: MotionEvent): Boolean {
        // A quick two-finger tap toggles the soft keyboard until Lunaris has its own toolbar.
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) twoFingerStart = event.eventTime
            MotionEvent.ACTION_POINTER_UP -> if (twoFingerStart != 0L &&
                event.eventTime - twoFingerStart < ViewConfiguration.getTapTimeout() * 2
            ) {
                twoFingerStart = 0L
                toggleKeyboard()
            }
            MotionEvent.ACTION_DOWN -> twoFingerStart = 0L
        }
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> Compositor.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> Compositor.POINTER_MOVE
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Compositor.POINTER_UP
            else -> return true
        }
        Compositor.pointer(action, event.x, event.y)
        return true
    }

    private fun toggleKeyboard() {
        val controller = WindowCompat.getInsetsController(window, view)
        val shown = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (!shown) {
            view.requestFocus()
            controller.show(WindowInsetsCompat.Type.ime())
        } else {
            controller.hide(WindowInsetsCompat.Type.ime())
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.isSystem) return super.dispatchKeyEvent(event)
        val key = Keys.translate(event) ?: return super.dispatchKeyEvent(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                if (key.shifted) Compositor.key(Keys.LEFT_SHIFT, true)
                Compositor.key(key.code, true)
            }
            KeyEvent.ACTION_UP -> {
                Compositor.key(key.code, false)
                if (key.shifted) Compositor.key(Keys.LEFT_SHIFT, false)
            }
            KeyEvent.ACTION_MULTIPLE -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        Compositor.setSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Compositor.setSurface(null)
    }
}
