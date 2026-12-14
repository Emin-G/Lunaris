package studio.arite.lunaris

import android.Manifest
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.lifecycle.lifecycleScope
import studio.arite.lunaris.display.Compositor
import studio.arite.lunaris.display.Departure
import studio.arite.lunaris.display.DisplayActivity
import studio.arite.lunaris.programs.ExeScanner
import studio.arite.lunaris.programs.Look
import studio.arite.lunaris.programs.Palette
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.programs.Programs
import studio.arite.lunaris.programs.ProgramIcons
import studio.arite.lunaris.programs.Recipes
import studio.arite.lunaris.programs.SharedStorage
import studio.arite.lunaris.runtime.DisplayScale
import studio.arite.lunaris.runtime.Links
import studio.arite.lunaris.runtime.WineRuntime
import studio.arite.lunaris.ui.add.AddProgram
import studio.arite.lunaris.ui.add.Installed
import studio.arite.lunaris.ui.home.HomeScreen
import studio.arite.lunaris.ui.home.TunedIcons
import studio.arite.lunaris.ui.launch.LaunchOverlay
import studio.arite.lunaris.ui.launch.LaunchRequest
import studio.arite.lunaris.ui.launch.ReturnOverlay
import studio.arite.lunaris.ui.theme.LunarisTheme
import studio.arite.lunaris.ui.theme.Sky
import studio.arite.lunaris.settings.LauncherSettings
import studio.arite.lunaris.ui.settings.Settings
import studio.arite.lunaris.ui.settings.SettingsTarget
import java.io.File
import java.util.UUID

/** How long a just-installed program waits for its icon before it opens anyway. */
private const val ICON_WAIT_MS = 3000L

/** How long it then waits for its new tile to grow in. */
private const val SETTLE_WAIT_MS = 3000L

class MainActivity : ComponentActivity() {
    private var launch by mutableStateOf<LaunchRequest?>(null)
    private var adding by mutableStateOf(false)
    /** A program's installer running, by the id its program will have. */
    private var installing by mutableStateOf<String?>(null)
    private var installed by mutableStateOf<Installed?>(null)
    private var installer by mutableStateOf<Program?>(null)
    private var settings by mutableStateOf<SettingsTarget?>(null)
    private var removeRequest by mutableStateOf<Program?>(null)
    /** A program is on screen over the home screen. */
    private var away by mutableStateOf(false)
    /** Bumped on every resume, so screens can recheck what the user may have changed in Settings. */
    private var resumes by mutableIntStateOf(0)
    /** A quit program's last frame on its way back into its icon. */
    private var returning by mutableStateOf<Returning?>(null)
    private var glint by mutableStateOf<String?>(null)
    /** Where each program's icon sits on screen, for animations to and from it. */
    private val icons = HashMap<String, Rect>()
    private val tiles = HashMap<String, LayoutCoordinates>()

    private class Returning(val program: Program, val frame: Bitmap, val icon: Rect) {
        /** The frame sits exactly on the icon: show the real icon beneath it as it fades. */
        var landed by mutableStateOf(false)
    }

    private val legacyStorage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { resumes++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        Programs.load(this)
        // An install the app didn't live to see the end of leaves a prefix no program owns.
        if (savedInstanceState == null && installing == null) WineRuntime.forgetOthers(this, Programs.all.map { it.id })
        Links.watch(this)
        LauncherSettings.load(this)
        Compositor.windowReadyListener = { prefix ->
            launch?.takeIf { WineRuntime.prefixOf(this, it.program.id) == prefix }?.windowReady = true
        }
        setContent {
            LunarisTheme {
                Box(Modifier.fillMaxSize()) {
                    HomeScreen(
                        sky = Sky.of(LauncherSettings.sky),
                        onLaunch = ::start,
                        onAdd = { adding = true },
                        onSettings = { settings = SettingsTarget.Launcher },
                        onProgramSettings = { settings = SettingsTarget.ForProgram(it.id) },
                        onRemoved = {
                            WineRuntime.forget(this@MainActivity, it.id)
                            tiles.remove(it.id)
                            ProgramIcons.delete(this@MainActivity, it.icon)
                        },
                        onQuit = { WineRuntime.stop(this@MainActivity, it.id) },
                        running = WineRuntime.running,
                        launching = launch?.program?.id,
                        returning = returning?.takeIf { !it.landed }?.program?.id,
                        glint = glint,
                        // Only where icons rest: while a program is up, the home screen is shrunk away.
                        onIconBounds = { id, rect -> if (launch == null && !away && returning == null) icons[id] = rect },
                        onIconPlaced = { id, coordinates -> tiles[id] = coordinates },
                        receded = launch != null || away,
                        covered = adding || settings != null,
                        removeRequest = removeRequest,
                        onRemoveRequestSeen = { removeRequest = null },
                        installer = installer,
                    )
                    // Programs added, or from before icons existed, get the icon in their exe.
                    LaunchedEffect(Unit) {
                        snapshotFlow { Programs.all.filter { it.icon == null }.map { it.id to it.exe } }.collect { missing ->
                            missing.forEach { (id, exe) ->
                                // A tuned program wears the icon drawn for it instead.
                                Programs.all.firstOrNull { it.id == id && it.icon == null && TunedIcons.of(it.recipe) != null }?.let {
                                    Programs.update(it.withTunedIcon())
                                    return@forEach
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    File(exe).takeIf { it.isAbsolute && it.isFile }?.let { ProgramIcons.fromExe(this@MainActivity, it, id) }
                                }
                                Programs.all.firstOrNull { it.id == id && it.icon == null }?.let { Programs.update(it.withIcon(saved)) }
                            }
                        }
                    }
                    LaunchedEffect(glint) {
                        if (glint != null) {
                            delay(2200)
                            glint = null
                        }
                    }
                    Settings(
                        target = settings,
                        onDismiss = { settings = null },
                        onRemove = {
                            settings = null
                            removeRequest = it
                        },
                    )
                    AddProgram(
                        visible = adding,
                        resumes = resumes,
                        installed = installed,
                        onDismiss = {
                            adding = false
                            // An install left unadded takes its Wine environment with it.
                            installed?.let { WineRuntime.forget(this@MainActivity, it.id) }
                            installed = null
                        },
                        onAdd = {
                            adding = false
                            val justInstalled = installed != null
                            installed = null
                            Programs.add(it)
                            // A program just installed opens straight away, as its installer offered,
                            // once its icon is out of the exe, and from that icon so it returns there.
                            if (justInstalled) lifecycleScope.launch {
                                val id = it.id
                                withTimeoutOrNull(ICON_WAIT_MS) { snapshotFlow { Programs.all.firstOrNull { p -> p.id == id }?.icon }.first { icon -> icon != null } }
                                // Its tile is measured once it has grown in.
                                withTimeoutOrNull(SETTLE_WAIT_MS) { snapshotFlow { Programs.arrived == null && returning == null }.first { s -> s } }
                                // Opened by hand meanwhile, or another program up: it stays as it is.
                                if (launch != null || away || WineRuntime.running[id] == true) return@launch
                                settings = null
                                adding = false
                                val icon = tiles[id]?.takeIf { c -> c.isAttached }?.boundsInRoot()
                                Programs.all.firstOrNull { p -> p.id == id }?.let { p -> icon?.let { start(p, it) } ?: startCentered(p) }
                            }
                        },
                        onInstall = ::install,
                        onGrant = ::requestStorage,
                    )
                    // When an installer is done, what it installed is offered to add. Whatever the
                    // installer started at the end closes first: programs start properly from their icon.
                    LaunchedEffect(installing) {
                        val id = installing ?: return@LaunchedEffect
                        val request = launch?.takeIf { it.program.id == id }
                        val started = snapshotFlow {
                            when {
                                WineRuntime.running[id] == true -> true
                                request?.stage == WineRuntime.Stage.Failed -> false
                                else -> null
                            }
                        }.filterNotNull().first()
                        val finished = started && withContext(Dispatchers.IO) { WineRuntime.awaitInstall(this@MainActivity, id) }
                        if (!finished) {
                            installing = null
                            installer = null
                            WineRuntime.forget(this@MainActivity, id)
                            return@LaunchedEffect
                        }
                        val found = withContext(Dispatchers.IO) {
                            WineRuntime.end(this@MainActivity, id)
                            ExeScanner.scanInstalled(this@MainActivity, WineRuntime.prefixOf(this@MainActivity, id))
                        }
                        snapshotFlow { WineRuntime.running[id] == true }.first { !it }
                        installing = null
                        installer = null
                        installed = Installed(id, found)
                        adding = true
                    }
                    launch?.let { request ->
                        LaunchOverlay(
                            request,
                            onReveal = { showDisplay(request.program) },
                            onDone = { if (launch === request) launch = null },
                        )
                    }
                    returning?.let { r ->
                        ReturnOverlay(
                            r.frame, r.icon, r.program, Departure.slowdown(this@MainActivity),
                            onLanded = {
                                r.landed = true
                                glint = r.program.id
                            },
                            onDone = { if (returning === r) returning = null },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Lets the debug bridge open settings, or start a program as if its icon were tapped.
        intent.getStringExtra("debug.settings")?.takeIf { BuildConfig.DEBUG }?.let {
            settings = if (it == "launcher") SettingsTarget.Launcher else SettingsTarget.ForProgram(it)
        }
        val id = intent.getStringExtra("debug.launch")
        if (BuildConfig.DEBUG && id != null) {
            window.decorView.postDelayed({
                val program = Programs.all.firstOrNull { it.id == id }
                val icon = icons[id]
                if (program != null && icon != null) start(program, icon)
            }, 600)
        }
    }

    override fun onResume() {
        super.onResume()
        resumes++
        // Back from a program: the home screen comes forward again.
        if (launch == null) away = false
        // A program quit from its screen comes back into its icon; one with nothing to show just glints.
        Departure.pending?.let { departure ->
            Departure.pending = null
            val program = (Programs.all + listOfNotNull(installer)).firstOrNull { it.id == departure.program }
            val icon = icons[departure.program]
            returning = if (program != null && icon != null && departure.frame != null) Returning(program, departure.frame, icon) else null
            if (returning == null) glint = departure.program
        }
    }

    private fun requestStorage() {
        val intent = SharedStorage.settingsIntent(this)
        if (intent != null) startActivity(intent) else legacyStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    /** Runs [installer] in a Wine environment of its own, which the program it installs keeps. */
    private fun install(installer: File) {
        adding = false
        val id = UUID.randomUUID().toString().take(8)
        installing = id
        val program = Program(id, installer.nameWithoutExtension, installer.path, null, Palette.forName(installer.name), maximized = false, icon = "")
        this.installer = program
        startCentered(program)
    }

    /** Starts [program] as if from an icon in the middle of the screen. */
    private fun startCentered(program: Program) {
        val metrics = resources.displayMetrics
        val size = 104 * metrics.density
        val center = androidx.compose.ui.geometry.Offset(metrics.widthPixels / 2f, metrics.heightPixels / 2f)
        start(program, Rect(center.x - size / 2, center.y - size / 2, center.x + size / 2, center.y + size / 2))
    }

    private fun start(program: Program, icon: Rect) {
        if (launch != null) return
        icons[program.id] = icon
        // Wine looks for the compositor as soon as it starts.
        val metrics = resources.displayMetrics
        Compositor.start(this, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        Compositor.showPrefix(WineRuntime.prefixOf(this, program.id))
        if (WineRuntime.running[program.id] == true) {
            showDisplay(program)
            return
        }
        val recipe = Recipes.byId(this, program.recipe)
        val request = LaunchRequest(program, icon, recipe?.look ?: Look.Default, recipe?.short)
        launch = request
        Compositor.expectWindow(WineRuntime.prefixOf(this, program.id), program.maximized)
        val args = program.args.split(' ').filter { it.isNotBlank() }
        val scale = program.scale ?: DisplayScale.get(this)
        // A program's own drives win over the launcher's on the same letter.
        val drives = (LauncherSettings.drives + program.drives).associate { it.letter to File(it.path) }
        WineRuntime.launch(
            this, program.id, File(program.exe), args, scale, program.maximized, program.folder?.let(::File), drives,
            // Programs added before their tuning existed still get what it says they need.
            (recipe ?: Recipes.match(this, File(program.exe)))?.runtimes.orEmpty(),
            program.webView2 ?: LauncherSettings.webView2,
            onStage = { stage -> runOnUiThread { request.stage = stage } },
            onTask = { task -> runOnUiThread { request.task = task } },
        )
    }

    private fun showDisplay(program: Program) {
        away = true
        val options = ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out)
        startActivity(Intent(this, DisplayActivity::class.java).putExtra(DisplayActivity.EXTRA_PROGRAM, program.id), options.toBundle())
    }
}
