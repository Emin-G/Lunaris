package studio.arite.lunaris.runtime

import android.content.Context
import android.content.res.AssetManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import studio.arite.lunaris.BuildConfig
import studio.arite.lunaris.audio.AudioOutput
import studio.arite.lunaris.display.Compositor
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import studio.arite.lunaris.programs.ExeScanner
import studio.arite.lunaris.settings.WebView2Build
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Starts Windows programs under Wine, inside the app process' sandbox. */
object WineRuntime {
    private const val TAG = "LunarisWine"
    private const val LOG_LIMIT = 4L shl 20
    private const val EARLY_EXIT_MS = 1500L
    private const val SETTLE_MS = 500L
    private const val POLL_MS = 1000L
    private const val PROGRAM_DRIVE = 'd'
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "wine-launcher") }

    internal class Paths(context: Context) {
        val home: File = context.filesDir
        private val native = File(context.applicationInfo.nativeLibraryDir)
        /** glibc's dynamic loader, which runs every glibc program here (data files can't be exec'd). */
        val loader = File(native, "libld_linux_aarch64.so")
        val execHook = File(native, "liblunaris_exec_hook.so")
        val libraries = File(home, "spike/lib244")
        /** Where glibc programs find their libraries, PulseAudio's client included. */
        val libraryPath = listOf(libraries, File(home, "pulse/lib"), File(home, "pulse/lib/pulseaudio")).joinToString(":")
        val wine = File(home, "wine/bin/wine")
        val server = File(home, "wine/bin/wineserver")
        val dlls = File(home, "wine/lib/wine")
        /** The shared prefix the debug bridge uses; programs on the home screen each have their own. */
        val prefix = File(home, "prefix")
        val prefixes = File(home, "prefixes")
        val dxvk = File(home, "dxvk")
        val xkb = File(home, "xkb")
        val log = File(home, "logs/wine.log")
    }

    enum class Stage { Preparing, Starting, Started, Failed }

    /** What preparing a program is busy with right now, for its launch screen. */
    sealed interface Task {
        data class Downloading(val name: String, val done: Float) : Task
        data class Unpacking(val name: String, val done: Float) : Task
        data class Installing(val name: String) : Task
        /** A new prefix: Wine writes its registry and folders, the slowest step. */
        data object CreatingPrefix : Task
        /** The x86 emulators and DXVK go into system32. */
        data object LinkingEmulation : Task
        data object RegisteringFonts : Task
        /** Display scale, fonts, DLL choices and the like go into the registry. */
        data object WritingSettings : Task
        data object SystemFiles : Task
    }

    private val main = Handler(Looper.getMainLooper())

    /** Home-screen programs whose Wine is up, by program id. Changed on the main thread. */
    val running: SnapshotStateMap<String, Boolean> = mutableStateMapOf()

    fun prefixOf(context: Context, programId: String) = File(Paths(context).prefixes, programId)

    fun environment(context: Context, prefix: File = Paths(context).prefix): Map<String, String> {
        val paths = Paths(context)
        Dns.watch(context)
        val socket = Compositor.socket(context)
        return mapOf(
            "HOME" to paths.home.path,
            "TMPDIR" to context.cacheDir.path,
            "LUNARIS_LD_SO" to paths.loader.path,
            "LUNARIS_LD_LIBRARY_PATH" to paths.libraryPath,
            "LUNARIS_EXEC_HOOK" to paths.execHook.path,
            "WINELOADER" to paths.wine.path,
            "WINESERVER" to paths.server.path,
            "WINEPREFIX" to prefix.path,
            "WINEDLLPATH" to paths.dlls.path,
            "LUNARIS_RESOLV_CONF" to Dns.conf(context).path,
            // Debug builds take Wine debug channels from files/winedebug.
            "WINEDEBUG" to (File(paths.home, "winedebug").takeIf { BuildConfig.DEBUG && it.isFile }?.readText()?.trim() ?: "-all"),
            // No Mono or Gecko: Wine would offer to download them.
            "WINEDLLOVERRIDES" to "mscoree,mshtml=",
            "WAYLAND_DISPLAY" to socket.path,
            "XDG_RUNTIME_DIR" to socket.parent!!,
            "XKB_CONFIG_ROOT" to paths.xkb.path,
            "VK_DRIVER_FILES" to File(paths.libraries, "freedreno_icd.json").path,
            // Turnip copies frames into shared memory until the compositor takes GPU buffers.
            "MESA_VK_WSI_DEBUG" to "sw",
            // Android has no DRM device for Mesa's EGL; OpenGL runs on Zink over Turnip.
            "MESA_LOADER_DRIVER_OVERRIDE" to "zink",
            // DXVK's d3d9 makes the process DPI aware once a program's windows already exist, which
            // leaves it measuring in two scales at once (MMD's 3D view flickered and took no clicks).
            "DXVK_CONFIG" to "d3d9.dpiAware = False",
        ) + AudioOutput.environment(context) + debugEnvironment(paths)
    }

    // Debug builds add KEY=VALUE lines from files/debug.env, for trying driver options.
    private fun debugEnvironment(paths: Paths): Map<String, String> {
        val file = File(paths.home, "debug.env").takeIf { BuildConfig.DEBUG && it.isFile } ?: return emptyMap()
        return file.readLines().mapNotNull { line ->
            line.trim().takeIf { it.isNotEmpty() && !it.startsWith("#") }?.split('=', limit = 2)
                ?.takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
        }.toMap()
    }

    /** Runs `wine args` in the shared prefix, in the background once it is set up. */
    fun launch(context: Context, args: List<String>) {
        val app = context.applicationContext
        val prefix = Paths(app).prefix
        Compositor.showPrefix(prefix)
        worker.execute {
            try {
                prepare(app, prefix, DisplayScale.get(app))
                start(app, Paths(app).wine, args, prefix)
            } catch (e: Exception) {
                Log.e(TAG, "cannot start $args", e)
            }
        }
    }

    /**
     * Starts a home-screen program in its own prefix, from its folder, reporting how far it got.
     * Windows sees [root] (or the exe's folder) as D:, [drives] as theirs, and nothing else of the device.
     */
    fun launch(
        context: Context, programId: String, exe: File, args: List<String>, scale: Int, maximized: Boolean,
        root: File?, drives: Map<Char, File>, runtimes: List<String>, webView2Build: WebView2Build,
        onStage: (Stage) -> Unit, onTask: (Task?) -> Unit,
    ) {
        val app = context.applicationContext
        val prefix = prefixOf(app, programId)
        // Wine's own programs (notepad) are run by name and need no drive; installed ones live on C:.
        val folder = exe.parentFile?.takeIf { exe.isAbsolute }
        val cDrive = File(prefix, "drive_c")
        val installed = exe.path.startsWith(cDrive.path + "/")
        val top = if (installed) null else root?.takeIf { folder != null && exe.path.startsWith(it.path + "/") } ?: folder
        val mapped = when {
            installed -> drives.filterKeys { it != 'c' }
            top != null -> drives.filterKeys { it != 'c' && it != PROGRAM_DRIVE } + (PROGRAM_DRIVE to top)
            else -> emptyMap()
        }
        val path = when {
            installed -> "C:\\" + exe.path.removePrefix(cDrive.path + "/").replace('/', '\\')
            top != null -> "${PROGRAM_DRIVE.uppercaseChar()}:\\" + exe.path.removePrefix(top.path + "/").replace('/', '\\')
            else -> exe.path
        }
        // `start /max` passes SW_SHOWMAXIMIZED to the program, as a maximised shortcut does; /wait
        // keeps start.exe around for as long as the program runs.
        val command = when {
            exe.extension.equals("msi", ignoreCase = true) -> listOf("msiexec", "/i", path)
            maximized -> listOf("start", "/wait", "/max", path)
            else -> listOf(path)
        } + args
        worker.execute {
            try {
                onStage(Stage.Preparing)
                val webView2 = getsWebView2(app, programId, exe, runtimes)
                val webView2Folder = if (webView2) WebView2.install(app, webView2Build, onTask) else null
                prepare(app, prefix, scale, mapped, runtimes - WebView2.ID - MojangJava.ID, webView2Folder, onTask)
                MsRuntimes.install(app, runtimes, prefix, onTask)
                if (MojangJava.ID in runtimes) {
                    runCatching { MojangJava.tune(app, prefix, onTask) }.onFailure { Log.w(TAG, "cannot tune Minecraft's Java", it) }
                }
                onTask(null)
                onStage(Stage.Starting)
                val process = start(app, Paths(app).wine, command, prefix, folder)
                // Wine gives up within moments when the program can't be loaded at all. A launcher
                // that hands over to another process and exits leaves that one running instead.
                if (process.waitFor(EARLY_EXIT_MS, TimeUnit.MILLISECONDS)) {
                    Thread.sleep(SETTLE_MS)
                    if (!busy(prefix)) {
                        Log.w(TAG, "$exe exited at once with ${process.exitValue()}")
                        onStage(Stage.Failed)
                        return@execute
                    }
                }
                main.post { running[programId] = true }
                Thread({ watch(programId, process, prefix) }, "wine-$programId").apply { isDaemon = true }.start()
                onStage(Stage.Started)
            } catch (e: Exception) {
                Log.e(TAG, "cannot start $exe", e)
                onStage(Stage.Failed)
            }
        }
    }

    /**
     * A program has ended once nothing of its own runs in its prefix any more, not when the process
     * we started exits: updaters restart programs, and programs hand work to other processes.
     */
    private fun watch(programId: String, process: Process, prefix: File) {
        var idle = 0
        while (idle < 2) {
            Thread.sleep(POLL_MS)
            idle = if (process.isAlive || busy(prefix)) 0 else idle + 1
        }
        Log.i(TAG, "$programId has ended")
        main.post { running.remove(programId) }
    }

    /** Wine's own background processes, which stay up for a while after programs end. */
    private val system = listOf(
        "services.exe", "winedevice.exe", "explorer.exe", "plugplay.exe", "svchost.exe", "rpcss.exe",
        "conhost.exe", "winemenubuilder", "wineboot.exe", "start.exe", "wineserver",
    )

    /** Whether any program other than Wine's own runs in [prefix]. Our processes' environments are readable. */
    private fun busy(prefix: File): Boolean {
        val wanted = "WINEPREFIX=${prefix.path}"
        return File("/proc").listFiles().orEmpty().any { dir ->
            dir.name.all(Char::isDigit) && runCatching {
                val name = File(dir, "comm").readText().trim()
                val command = File(dir, "cmdline").readText()
                if (system.any { name.startsWith(it.take(15)) } || command.contains("/wineserver")) return@runCatching false
                File(dir, "environ").readText().split('\u0000').any { it == wanted }
            }.getOrDefault(false)
        }
    }

    /** Programs the user ended, until whoever waits on them has seen it. */
    private val ended = ConcurrentHashMap.newKeySet<String>()

    /** Ends every process in a program's prefix, as if it were shut down. */
    fun stop(context: Context, programId: String?) {
        val app = context.applicationContext
        programId?.let { ended += it }
        val prefix = programId?.let { prefixOf(app, it) } ?: Paths(app).prefix
        worker.execute { runCatching { run(app, Paths(app).server, listOf("-k"), prefix) } }
    }

    /** Where installed programs live; installers and their helpers run from anywhere else. */
    private val installedPlaces = listOf("c:\\program files\\", "c:\\program files (x86)\\")

    /**
     * Waits while an installer works in [programId]'s prefix: it may hand over to other installers
     * (setup.tmp, msiexec) on the way, and may start what it installed at the end. Returns false
     * when the user ended it first. Blocks.
     */
    fun awaitInstall(context: Context, programId: String): Boolean {
        val prefix = prefixOf(context.applicationContext, programId)
        ended -= programId
        var calm = 0
        // Installers handing over can leave a moment with nothing running.
        while (calm < 2) {
            Thread.sleep(POLL_MS)
            if (ended.remove(programId)) return false
            calm = if (programs(prefix).any(::installing)) 0 else calm + 1
        }
        return true
    }

    /** Ends what an installer left running, the program it installed most likely. Blocks. */
    fun end(context: Context, programId: String) {
        val app = context.applicationContext
        run(app, Paths(app).server, listOf("-k"), prefixOf(app, programId))
    }

    private fun installing(program: String): Boolean {
        val path = program.lowercase()
        val name = path.substringAfterLast('\\').substringAfterLast('/')
        val installed = installedPlaces.any { path.startsWith(it) } || "\\appdata\\local\\programs\\" in path
        return !installed || ExeScanner.helper.containsMatchIn(name)
    }

    /** The Windows programs running in [prefix] as Wine was asked to start them, Wine's own left out. */
    private fun programs(prefix: File): List<String> {
        val wanted = "WINEPREFIX=${prefix.path}"
        return File("/proc").listFiles().orEmpty().mapNotNull { dir ->
            if (!dir.name.all(Char::isDigit)) return@mapNotNull null
            runCatching {
                val args = File(dir, "cmdline").readText().split('\u0000')
                if (!File(dir, "environ").readText().split('\u0000').contains(wanted)) return@runCatching null
                val loader = args.indexOfLast { it.endsWith("/wine") }
                val program = args.getOrNull(loader + 1)?.takeIf { loader >= 0 && it.isNotEmpty() } ?: return@runCatching null
                val name = program.substringAfterLast('\\').substringAfterLast('/').lowercase().removeSuffix(".exe")
                program.takeIf { system.none { it.removeSuffix(".exe") == name } }
            }.getOrNull()
        }
    }

    /** Deletes prefixes no program owns, left by installs the app didn't see to the end. */
    fun forgetOthers(context: Context, keep: Collection<String>) {
        Paths(context).prefixes.listFiles().orEmpty().filter { it.isDirectory && it.name !in keep }.forEach {
            Log.i(TAG, "deleting the unowned prefix ${it.name}")
            forget(context, it.name)
        }
    }

    /** Stops a program's Wine and deletes its prefix, leaving the program's own files alone. */
    fun forget(context: Context, programId: String) {
        val app = context.applicationContext
        val prefix = prefixOf(app, programId)
        worker.execute {
            if (!prefix.isDirectory) return@execute
            runCatching { run(app, Paths(app).server, listOf("-k"), prefix) }
            runCatching { deleteTree(prefix) }.onFailure { Log.e(TAG, "cannot delete $prefix", it) }
        }
    }

    internal fun run(context: Context, program: File, args: List<String>, prefix: File, extra: Map<String, String> = emptyMap()): Int =
        start(context, program, args, prefix, extra = extra).waitFor()

    internal fun start(context: Context, program: File, args: List<String>, prefix: File, directory: File? = null, extra: Map<String, String> = emptyMap()): Process {
        val paths = Paths(context)
        paths.log.parentFile?.mkdirs()
        if (paths.log.length() > LOG_LIMIT) paths.log.delete()
        // Links can carry sign-in codes: their queries stay out of the log.
        Log.i(TAG, "starting ${program.name} ${args.map { if ("://" in it) it.substringBefore('?') else it }} in ${prefix.name}")
        return ProcessBuilder(listOf(paths.loader.path, "--library-path", paths.libraryPath, program.path) + args)
            .directory(directory?.takeIf { it.isDirectory } ?: paths.home)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(paths.log))
            .apply { environment().putAll(environment(context, prefix)); environment().putAll(extra) }
            .start()
    }

    /** [drives] replace every drive but C:; null leaves them as they are. */
    private fun prepare(
        context: Context, prefix: File, scale: Int, drives: Map<Char, File>? = null, runtimes: List<String> = emptyList(),
        webView2: File? = null, onTask: (Task?) -> Unit = {},
    ) {
        installAssets(context, "xkb", Paths(context).xkb)
        AudioOutput.ensure(context)
        Prefix.ensure(context, prefix, scale, runtimes, webView2, onTask)
        drives?.let { Prefix.mapDrives(prefix, it) }
    }

    /** Whether [exe] loads WebView2, remembered in its prefix until the exe changes. */
    /** Whether a home-screen program gets WebView2 when it starts. The first answer for an exe reads all of it. */
    fun getsWebView2(context: Context, programId: String, exe: File, runtimes: List<String>): Boolean =
        WebView2.ID in runtimes || usesWebView2(prefixOf(context, programId), exe)

    private fun usesWebView2(prefix: File, exe: File): Boolean {
        val cache = File(prefix, ".webview2")
        val key = "${exe.path}\n${exe.length()}\n${exe.lastModified()}"
        cache.takeIf { it.isFile }?.readText()?.let { if (it.substringBeforeLast('\n') == key) return it.endsWith("\ntrue") }
        val uses = runCatching { WebView2.usedBy(exe) }.getOrDefault(false)
        runCatching { prefix.mkdirs(); cache.writeText("$key\n$uses") }
        return uses
    }

    /**
     * Deletes a directory without following symbolic links: a prefix links drive z: to the root
     * and fonts and DLLs into the app and system, none of which may be touched.
     */
    private fun deleteTree(dir: File) {
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Copies an asset directory out of the APK once per app update. */
    private fun installAssets(context: Context, dir: String, target: File) {
        val stamp = File(target, ".installed")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (stamp.isFile && stamp.readText() == version) return
        target.deleteRecursively()
        copyAsset(context.assets, dir, target)
        stamp.writeText(version)
    }

    private fun copyAsset(assets: AssetManager, path: String, target: File) {
        val children = assets.list(path)
        if (children.isNullOrEmpty()) {
            target.parentFile?.mkdirs()
            assets.open(path).use { input -> target.outputStream().use(input::copyTo) }
        } else {
            children.forEach { copyAsset(assets, "$path/$it", File(target, it)) }
        }
    }
}
