package studio.arite.lunaris.display

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceHolder
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import studio.arite.lunaris.BuildConfig
import studio.arite.lunaris.R
import studio.arite.lunaris.runtime.WineRuntime
import studio.arite.lunaris.settings.LauncherSettings
import studio.arite.lunaris.ui.theme.LunarisTheme
import kotlin.math.abs
import kotlin.math.hypot

class DisplayActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var view: DisplayView
    /** The home-screen program on screen; null for programs started some other way. */
    private var program by mutableStateOf<String?>(null)
    private var quickOpen by mutableStateOf(false)
    private var dismissing = false
    private var quitting by mutableStateOf(false)
    private lateinit var root: FrameLayout
    private var twoFingerStart = 0L
    private var consumedKey = 0
    private var singleTap = false
    private var tapX = 0f
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var lastTapTime = 0L
    private var tapY = 0f
    private var tapDecision = Runnable {}
    private var textInput = Compositor.TextInput(false, Rect())
    private var pressPending = false
    private var leftDown = false
    private var rightClicked = false
    private val rightClick = Runnable {
        if (!pressPending) return@Runnable
        pressPending = false
        rightClicked = true
        Compositor.pointer(Compositor.POINTER_DOWN, tapX, tapY, Compositor.BUTTON_RIGHT)
        Compositor.pointer(Compositor.POINTER_UP, tapX, tapY, Compositor.BUTTON_RIGHT)
    }
    private val touchSlop by lazy { ViewConfiguration.get(this).scaledTouchSlop }
    private val doubleTapSlop by lazy { ViewConfiguration.get(this).scaledDoubleTapSlop }
    private val caretReach by lazy { (CARET_REACH_DP * resources.displayMetrics.density).toInt() }
    private val keyboardMinHeight by lazy { (KEYBOARD_MIN_DP * resources.displayMetrics.density).toInt() }
    private val imm by lazy { getSystemService(InputMethodManager::class.java) }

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
        LauncherSettings.load(this)

        program = intent.getStringExtra(EXTRA_PROGRAM)
        view = DisplayView(this)
        view.holder.addCallback(this)
        view.setOnTouchListener { _, event ->
            when {
                dismissQuickBar(event) -> true
                event.isFromSource(InputDevice.SOURCE_MOUSE) -> onMouse(event)
                else -> onPointer(event)
            }
        }
        view.setOnGenericMotionListener { _, event -> event.isFromSource(InputDevice.SOURCE_MOUSE) && onMouse(event) }
        val quick = ComposeView(this).apply {
            setContent {
                LunarisTheme {
                    QuickBar(
                        open = quickOpen,
                        onToggle = { quickOpen = !quickOpen },
                        onHome = ::goHome,
                        onKeyboard = {
                            quickOpen = false
                            toggleKeyboard()
                        },
                        onQuit = { quit() },
                    )
                    CloseWhenGone()
                }
            }
        }
        root = FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(quick, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        setContentView(root)
        view.requestFocus()
        // Back must not drop the user out of a program by accident: it opens the quick bar instead.
        onBackPressedDispatcher.addCallback(this) {
            quickOpen = !quickOpen
            if (!quickOpen) view.requestFocus()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        program = intent.getStringExtra(EXTRA_PROGRAM) ?: program
        quickOpen = false
        // Lets the debug bridge play the quit animation without touching the screen.
        if (BuildConfig.DEBUG && intent.getStringExtra("debug.quit") != null) quit()
    }

    /** Back to the home screen, leaving the program running. */
    private fun goHome() = close()

    /**
     * Quits the program. Its last frame is handed to the home screen, which shrinks it back into
     * the program's icon; a program that already ended has no frame left to hand over.
     */
    private fun quit(ended: Boolean = false) {
        if (quitting) return
        quitting = true
        quickOpen = false
        val id = program
        val leave = { frame: Bitmap? ->
            if (!ended) WineRuntime.stop(this, id)
            if (id == null) {
                close()
            } else {
                Departure.pending = Departure.Pending(id, frame)
                close(animate = false)
            }
        }
        if (ended || id == null || view.width == 0 || view.height == 0) return leave(null)
        val frame = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(view, frame, { result ->
            leave(if (result == PixelCopy.SUCCESS) frame else null)
        }, Handler(Looper.getMainLooper()))
    }

    private fun close(animate: Boolean = true) {
        quickOpen = false
        finish()
        val exit = if (animate) android.R.anim.fade_out else 0
        val enter = if (animate) R.anim.hold else 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, enter, exit)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(enter, exit)
        }
    }

    /** When the program ends by itself, its screen goes away as if it were quit. */
    @Composable
    private fun CloseWhenGone() {
        val id = program ?: return
        val alive = WineRuntime.running[id] == true
        var seen by remember(id) { mutableStateOf(false) }
        LaunchedEffect(id, alive) {
            if (alive) seen = true else if (seen && !quitting && !isFinishing) quit(ended = true)
        }
    }

    override fun onStart() {
        super.onStart()
        Compositor.textInputListener = { state ->
            textInput = state
            if (!state.enabled) showKeyboard(false)
        }
    }

    override fun onStop() {
        Compositor.textInputListener = null
        super.onStop()
    }

    /**
     * One finger is the mouse: the button goes down once the finger moves (a drag) or lifts (a click),
     * and holding still is a right click, as on Windows tablets. A quick two-finger tap toggles the
     * soft keyboard until Lunaris has its own toolbar.
     */
    private fun onPointer(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                view.finishComposition()
                twoFingerStart = 0L
                singleTap = true
                tapX = event.x
                tapY = event.y
                pressPending = true
                rightClicked = false
                Compositor.pointer(Compositor.POINTER_MOVE, event.x, event.y)
                if (LauncherSettings.holdForRightClick) view.postDelayed(rightClick, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                singleTap = false
                cancelPress()
                if (event.pointerCount == 2) twoFingerStart = event.eventTime
            }
            MotionEvent.ACTION_POINTER_UP -> if (twoFingerStart != 0L &&
                event.eventTime - twoFingerStart < ViewConfiguration.getTapTimeout() * 2
            ) {
                twoFingerStart = 0L
                toggleKeyboard()
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - tapX) > touchSlop || abs(event.y - tapY) > touchSlop) {
                    singleTap = false
                    if (pressPending) {
                        cancelPress()
                        Compositor.pointer(Compositor.POINTER_DOWN, tapX, tapY)
                        leftDown = true
                    }
                }
                if (leftDown) Compositor.pointer(Compositor.POINTER_MOVE, event.x, event.y)
            }
            MotionEvent.ACTION_UP -> {
                var x = event.x
                var y = event.y
                if (pressPending) {
                    cancelPress()
                    // Windows only counts a double-click within a few pixels: a finger never lands
                    // twice on the same one, and a near miss renames the file it meant to open.
                    if (event.eventTime - lastTapTime < DOUBLE_CLICK_MS &&
                        hypot(x - lastTapX, y - lastTapY) < doubleTapSlop
                    ) {
                        x = lastTapX
                        y = lastTapY
                    }
                    lastTapX = x
                    lastTapY = y
                    lastTapTime = event.eventTime
                    Compositor.pointer(Compositor.POINTER_DOWN, x, y)
                    leftDown = true
                }
                if (leftDown) Compositor.pointer(Compositor.POINTER_UP, x, y)
                leftDown = false
                if (singleTap && !rightClicked) onTap(event.x.toInt(), event.y.toInt())
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelPress()
                if (leftDown) Compositor.pointer(Compositor.POINTER_UP, event.x, event.y)
                leftDown = false
            }
        }
        return true
    }

    /**
     * A mouse goes straight through: buttons arrive as button events (unhandled, Android turns a
     * right click into Back), movement with or without a button held, and the wheel.
     */
    private fun onMouse(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE ->
                Compositor.pointer(Compositor.POINTER_MOVE, event.x, event.y)
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val button = mouseButton(event.actionButton) ?: return false
                if (button == Compositor.BUTTON_LEFT) view.finishComposition()
                Compositor.pointer(Compositor.POINTER_DOWN, event.x, event.y, button)
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val button = mouseButton(event.actionButton) ?: return false
                Compositor.pointer(Compositor.POINTER_UP, event.x, event.y, button)
            }
            MotionEvent.ACTION_SCROLL ->
                Compositor.scroll(event.getAxisValue(MotionEvent.AXIS_HSCROLL), -event.getAxisValue(MotionEvent.AXIS_VSCROLL))
            // Down and up repeat the button events for the primary button.
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_EXIT, MotionEvent.ACTION_CANCEL -> Unit
            else -> return false
        }
        return true
    }

    private fun mouseButton(button: Int) = when (button) {
        MotionEvent.BUTTON_PRIMARY -> Compositor.BUTTON_LEFT
        MotionEvent.BUTTON_SECONDARY -> Compositor.BUTTON_RIGHT
        MotionEvent.BUTTON_TERTIARY -> Compositor.BUTTON_MIDDLE
        else -> null
    }

    // A touch anywhere else closes an open quick bar, and that whole touch stays away from the program.
    private fun dismissQuickBar(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && quickOpen) {
            quickOpen = false
            dismissing = true
        }
        val swallow = dismissing
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) dismissing = false
        return swallow
    }

    private fun cancelPress() {
        pressPending = false
        view.removeCallbacks(rightClick)
    }

    /**
     * Windows programs don't say when a text field is focused, but Wine reports where text goes:
     * a caret, or the whole edit area. Shortly after a tap, that spot being at the tap means a text
     * field was hit; being elsewhere means not. Programs that report nothing keep whatever the user
     * chose by hand.
     */
    private fun onTap(x: Int, y: Int) {
        if (!LauncherSettings.autoKeyboard) return
        view.removeCallbacks(tapDecision)
        tapDecision = Runnable {
            val target = Rect(textInput.caret)
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "tap $x,$y text=${textInput.enabled} caret=$target keyboards=${externalKeyboards()} shown=${keyboardShown()}")
            }
            if (!textInput.enabled || target.isEmpty) return@Runnable
            // A caret is a sliver in a text field of unknown size: reach sideways along its line,
            // but barely above or below it, where lists and other controls usually sit.
            if (target.width() < caretReach && target.height() < caretReach) {
                target.inset(-caretReach, -maxOf(target.height() / 2, caretReach / 4))
            }
            showKeyboard(target.contains(x, y))
        }
        view.postDelayed(tapDecision, CARET_SETTLE_MS)
    }

    // With a hardware keyboard attached, IMEs keep a slim toolbar up that also counts as the IME
    // being visible; only something keyboard-sized counts as shown.
    private fun keyboardShown(): Boolean {
        val insets = ViewCompat.getRootWindowInsets(view) ?: return false
        return insets.isVisible(WindowInsetsCompat.Type.ime()) &&
            insets.getInsets(WindowInsetsCompat.Type.ime()).bottom > keyboardMinHeight
    }

    private fun toggleKeyboard() = showKeyboard(!keyboardShown())

    private fun externalKeyboards() = InputDevice.getDeviceIds().asList().mapNotNull { id ->
        InputDevice.getDevice(id)?.takeIf {
            !it.isVirtual && it.isExternal && it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
        }?.name
    }

    // With a hardware keyboard attached, the IME itself decides to show only its toolbar.
    private fun showKeyboard(show: Boolean) {
        if (show) {
            view.requestFocus()
            WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.ime())
            imm.showSoftInput(view, 0)
        } else if (keyboardShown()) {
            WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.ime())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        val hardKeyboardChanged = newConfig.hardKeyboardHidden != resources.configuration.hardKeyboardHidden
        super.onConfigurationChanged(newConfig)
        if (hardKeyboardChanged) imm.restartInput(view)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.isSystem) return super.dispatchKeyEvent(event)
        val key = Keys.translate(event) ?: return super.dispatchKeyEvent(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                if (view.onKey(event.keyCode)) {
                    consumedKey = event.keyCode
                    return true
                }
                if (key.shifted) Compositor.key(Keys.LEFT_SHIFT, true)
                Compositor.key(key.code, true)
            } else {
                // Wine repeats the key itself; the IME's mirror can't follow, so start over.
                view.finishComposition()
            }
            KeyEvent.ACTION_UP -> {
                if (consumedKey == event.keyCode) {
                    consumedKey = 0
                    return true
                }
                Compositor.key(key.code, false)
                if (key.shifted) Compositor.key(Keys.LEFT_SHIFT, false)
            }
            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        Compositor.setSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Compositor.releaseSurface(holder.surface)
    }

    companion object {
        const val EXTRA_PROGRAM = "program"
        private const val TAG = "LunarisDisplay"
        private const val CARET_SETTLE_MS = 250L
        private const val CARET_REACH_DP = 48
        // Windows' default double-click time.
        private const val DOUBLE_CLICK_MS = 500L
        private const val KEYBOARD_MIN_DP = 120
    }
}
