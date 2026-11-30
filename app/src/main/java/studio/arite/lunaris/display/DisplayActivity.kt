package studio.arite.lunaris.display

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class DisplayActivity : ComponentActivity(), SurfaceHolder.Callback {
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

        val view = SurfaceView(this)
        view.holder.addCallback(this)
        view.setOnTouchListener { _, event -> onPointer(event) }
        setContentView(view)
    }

    private fun onPointer(event: MotionEvent): Boolean {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> Compositor.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> Compositor.POINTER_MOVE
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Compositor.POINTER_UP
            else -> return true
        }
        Compositor.pointer(action, event.x, event.y)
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
