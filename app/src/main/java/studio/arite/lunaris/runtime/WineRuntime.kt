package studio.arite.lunaris.runtime

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import studio.arite.lunaris.display.Compositor
import java.io.File
import java.util.concurrent.Executors

/** Starts Windows programs under Wine, inside the app process' sandbox. */
object WineRuntime {
    private const val TAG = "LunarisWine"
    private const val LOG_LIMIT = 4L shl 20
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "wine-launcher") }

    internal class Paths(context: Context) {
        val home: File = context.filesDir
        private val native = File(context.applicationInfo.nativeLibraryDir)
        /** glibc's dynamic loader, which runs every glibc program here (data files can't be exec'd). */
        val loader = File(native, "libld_linux_aarch64.so")
        val execHook = File(native, "liblunaris_exec_hook.so")
        val libraries = File(home, "spike/lib244")
        val wine = File(home, "wine/bin/wine")
        val server = File(home, "wine/bin/wineserver")
        val dlls = File(home, "wine/lib/wine")
        val prefix = File(home, "prefix")
        val dxvk = File(home, "dxvk")
        val xkb = File(home, "xkb")
        val log = File(home, "logs/wine.log")
    }

    fun environment(context: Context): Map<String, String> {
        val paths = Paths(context)
        val socket = Compositor.socket(context)
        return mapOf(
            "HOME" to paths.home.path,
            "TMPDIR" to context.cacheDir.path,
            "LUNARIS_LD_SO" to paths.loader.path,
            "LUNARIS_LD_LIBRARY_PATH" to paths.libraries.path,
            "LUNARIS_EXEC_HOOK" to paths.execHook.path,
            "WINELOADER" to paths.wine.path,
            "WINESERVER" to paths.server.path,
            "WINEPREFIX" to paths.prefix.path,
            "WINEDLLPATH" to paths.dlls.path,
            "WINEDEBUG" to "-all",
            // No Mono or Gecko: Wine would offer to download them.
            "WINEDLLOVERRIDES" to "mscoree,mshtml=",
            "WAYLAND_DISPLAY" to socket.path,
            "XDG_RUNTIME_DIR" to socket.parent!!,
            "XKB_CONFIG_ROOT" to paths.xkb.path,
            "VK_DRIVER_FILES" to File(paths.libraries, "freedreno_icd.json").path,
            // Turnip copies frames into shared memory until the compositor takes GPU buffers.
            "MESA_VK_WSI_DEBUG" to "sw",
        )
    }

    /** Runs `wine args` in the background once the prefix is set up. */
    fun launch(context: Context, args: List<String>) {
        val app = context.applicationContext
        worker.execute {
            try {
                prepare(app)
                start(app, Paths(app).wine, args)
            } catch (e: Exception) {
                Log.e(TAG, "cannot start $args", e)
            }
        }
    }

    internal fun run(context: Context, program: File, args: List<String>): Int =
        start(context, program, args).waitFor()

    internal fun start(context: Context, program: File, args: List<String>): Process {
        val paths = Paths(context)
        paths.log.parentFile?.mkdirs()
        if (paths.log.length() > LOG_LIMIT) paths.log.delete()
        Log.i(TAG, "starting ${program.name} $args")
        return ProcessBuilder(listOf(paths.loader.path, "--library-path", paths.libraries.path, program.path) + args)
            .directory(paths.home)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(paths.log))
            .apply { environment().putAll(environment(context)) }
            .start()
    }

    private fun prepare(context: Context) {
        installAssets(context, "xkb", Paths(context).xkb)
        Prefix.ensure(context)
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
