package studio.arite.lunaris.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import studio.arite.lunaris.programs.Drive

/** Light needs a font with thin weights; the system font has none, so it waits for a bundled one. */
enum class ClockStyle { Bold, Wide, Light }

/** ARM64 runs the browser natively; x64 runs it emulated and stays as a fallback. */
enum class WebView2Build { Arm64, X64 }

/** The launcher's own preferences, observable from Compose and kept in SharedPreferences. */
object LauncherSettings {
    private lateinit var prefs: SharedPreferences

    private val skyState = mutableStateOf("midnight")
    private val clockState = mutableStateOf(true)
    private val clockStyleState = mutableStateOf(ClockStyle.Bold)
    private val hours24State = mutableStateOf<Boolean?>(null)
    private val moonState = mutableStateOf(true)
    private val autoKeyboardState = mutableStateOf(true)
    private val holdState = mutableStateOf(true)
    private val drivesState = mutableStateOf<List<Drive>>(emptyList())
    private val webView2State = mutableStateOf(WebView2Build.Arm64)

    val sky: String get() = skyState.value
    val clock: Boolean get() = clockState.value
    val clockStyle: ClockStyle get() = clockStyleState.value
    /** null follows the system's 24-hour setting. */
    val hours24: Boolean? get() = hours24State.value
    val moon: Boolean get() = moonState.value
    val autoKeyboard: Boolean get() = autoKeyboardState.value
    val holdForRightClick: Boolean get() = holdState.value
    /** Folders every program sees as drives. */
    val drives: List<Drive> get() = drivesState.value
    val webView2: WebView2Build get() = webView2State.value

    fun load(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        skyState.value = prefs.getString("sky", sky)!!
        clockState.value = prefs.getBoolean("clock", clock)
        clockStyleState.value = runCatching { ClockStyle.valueOf(prefs.getString("clock_style", null)!!) }.getOrDefault(clockStyle)
            .let { if (it == ClockStyle.Light) ClockStyle.Bold else it }
        hours24State.value = if (prefs.contains("hours24")) prefs.getBoolean("hours24", false) else null
        moonState.value = prefs.getBoolean("moon", moon)
        autoKeyboardState.value = prefs.getBoolean("auto_keyboard", autoKeyboard)
        holdState.value = prefs.getBoolean("hold_right_click", holdForRightClick)
        drivesState.value = runCatching { Drive.fromJson(JSONArray(prefs.getString("drives", "[]"))) }.getOrDefault(emptyList())
        webView2State.value = runCatching { WebView2Build.valueOf(prefs.getString("webview2", null)!!) }.getOrDefault(webView2)
    }

    fun setSky(value: String) { skyState.value = value; prefs.edit().putString("sky", value).apply() }
    fun setClock(value: Boolean) { clockState.value = value; prefs.edit().putBoolean("clock", value).apply() }
    fun setClockStyle(value: ClockStyle) { clockStyleState.value = value; prefs.edit().putString("clock_style", value.name).apply() }
    fun setHours24(value: Boolean) { hours24State.value = value; prefs.edit().putBoolean("hours24", value).apply() }
    fun setMoon(value: Boolean) { moonState.value = value; prefs.edit().putBoolean("moon", value).apply() }
    fun setAutoKeyboard(value: Boolean) { autoKeyboardState.value = value; prefs.edit().putBoolean("auto_keyboard", value).apply() }
    fun setHoldForRightClick(value: Boolean) { holdState.value = value; prefs.edit().putBoolean("hold_right_click", value).apply() }
    fun setWebView2(value: WebView2Build) { webView2State.value = value; prefs.edit().putString("webview2", value.name).apply() }
    fun setDrives(value: List<Drive>) { drivesState.value = value; prefs.edit().putString("drives", Drive.toJson(value).toString()).apply() }
}
