package studio.arite.lunaris.runtime

import android.content.Context
import android.util.Log
import studio.arite.lunaris.BuildConfig
import java.io.File
import java.io.IOException

/**
 * Microsoft Edge WebView2, which programs draw web pages with. Newer runtimes don't start under
 * Wine yet, so programs get 109 as a fixed version, unpacked from the runtime installer Microsoft
 * publishes in its Update Catalog.
 */
internal object WebView2 {
    private const val TAG = "LunarisWebView2"
    const val ID = "webview2"
    const val VERSION = "109.0.1518.78"
    private const val NAME = "Microsoft Edge WebView2"

    /** Where programs find it, under the prefix's C:\windows. */
    const val WINDOWS_FOLDER = "C:\\windows\\lunaris\\webview2"
    const val PREFIX_FOLDER = "drive_c/windows/lunaris/webview2"

    private const val CATALOG = "https://catalog.s.download.windowsupdate.com/c/msdownload/update/software/updt/2023/02/"

    /** Both builds carry the x64 client DLL programs load; the ARM64 one runs its browser without emulation. */
    private val installers = mapOf(
        "x64" to Download(
            "webview2-$VERSION-x64",
            CATALOG + "microsoftedgestandaloneinstallerx64_402402f6bb4b801ffdd039705423f20dbb347cd6.exe",
            150_603_688,
            "2b95f46a9cc69d4be099c9c825ca681dbb7051668ffae7bbb9f9eda0476afafb",
        ),
        "arm64" to Download(
            "webview2-$VERSION-arm64",
            CATALOG + "microsoftedgestandaloneinstallerarm64_1fd1d5099818d617a0ecf6683d8fa3b8912b9f5e.exe",
            148_320_168,
            "651ee4c1c43a81ee7ece6772bcbec1b18a08cc98016a06dd65ecf5452b64daf6",
        ),
    )

    /** x64 until the ARM64 build has proven itself; debug builds can pick it in files/webview2-arch. */
    private fun arch(context: Context): String =
        File(context.filesDir, "webview2-arch").takeIf { BuildConfig.DEBUG && it.isFile }?.readText()?.trim()
            ?.takeIf { it in installers } ?: "x64"

    private fun version(context: Context) = "$VERSION-${arch(context)}"

    /** The installer carries the whole Edge browser; these parts only the browser uses. */
    private val browserOnly = setOf(
        "BHO", "identity_proxy", "VisualElements", "msedge.exe", "msedge.exe.sig", "elevation_service.exe",
        "cookie_exporter.exe", "identity_helper.exe", "msedge_proxy.exe", "msedge_pwa_launcher.exe",
        "pwahelper.dll", "pwahelper.exe",
    )

    /** Names a program uses WebView2 by: the loader DLL, or the runtime DLL a statically linked loader asks for. */
    private val markers = listOf("WebView2Loader", "EmbeddedBrowserWebView").flatMap {
        listOf(it.toByteArray(Charsets.US_ASCII), it.toByteArray(Charsets.UTF_16LE))
    }

    fun folder(context: Context): File? = Components.folder(context, ID, version(context)).takeIf { it.isDirectory }

    /** Fetches and unpacks the runtime unless it is installed. Blocks, telling [onTask] how far it got. */
    fun install(context: Context, onTask: (WineRuntime.Task?) -> Unit): File {
        folder(context)?.let { return it }
        val work = File(context.cacheDir, "webview2").apply { deleteRecursively(); mkdirs() }
        try {
            val download = File(work, "installer.exe")
            Downloads.fetch(installers.getValue(arch(context)), download) { onTask(WineRuntime.Task.Downloading(NAME, it)) }
            // installer.exe: a program with a tar of updater files and the Edge package, itself a
            // self-extracting 7z holding MSEDGE.7z, which holds Chrome-bin\<version>. Decompressing
            // the package takes most of the time.
            fun unpacking(from: Float, to: Float) = { done: Float -> onTask(WineRuntime.Task.Unpacking(NAME, from + (to - from) * done)) }
            val pkg = File(work, "package.exe")
            Archives.extractFromTar(download, pkg, unpacking(0f, 0.1f)) { it.startsWith("MicrosoftEdge_") }
            download.delete()
            val outer = File(work, "outer")
            Archives.extract7z(pkg, outer, unpacking(0.1f, 0.8f))
            pkg.delete()
            val inner = File(work, "inner")
            Archives.extract7z(File(outer, "MSEDGE.7z"), inner, unpacking(0.8f, 1f))
            outer.deleteRecursively()
            val runtime = File(inner, "Chrome-bin/$VERSION")
            if (!File(runtime, "msedgewebview2.exe").isFile || !File(runtime, "EBWebView/x64/EmbeddedBrowserWebView.dll").isFile) {
                throw IOException("WebView2 $VERSION isn't where the package should have it")
            }
            onTask(WineRuntime.Task.Installing(NAME))
            return Components.install(context, ID, version(context)) { staging ->
                runtime.listFiles().orEmpty().filter { it.name !in browserOnly }.forEach {
                    if (!it.renameTo(File(staging, it.name))) throw IOException("cannot move ${it.name}")
                }
            }.also { Log.i(TAG, "installed WebView2 $VERSION") }
        } finally {
            work.deleteRecursively()
        }
    }

    /** Whether [exe] (or a DLL beside it) loads WebView2, judged by the names it carries. Packed programs hide them. */
    fun usedBy(exe: File): Boolean {
        if (File(exe.parentFile, "WebView2Loader.dll").isFile) return true
        if (!exe.isFile) return false
        val overlap = markers.maxOf { it.size } - 1
        val buffer = ByteArray((1 shl 20) + overlap)
        exe.inputStream().use { input ->
            var kept = 0
            while (true) {
                val n = input.read(buffer, kept, buffer.size - kept)
                if (n < 0) return false
                val end = kept + n
                if (markers.any { contains(buffer, end, it) }) return true
                kept = minOf(overlap, end)
                System.arraycopy(buffer, end - kept, buffer, 0, kept)
            }
        }
    }

    private fun contains(buffer: ByteArray, end: Int, needle: ByteArray): Boolean {
        val first = needle[0]
        for (i in 0..end - needle.size) {
            if (buffer[i] != first) continue
            if (needle.indices.all { buffer[i + it] == needle[it] }) return true
        }
        return false
    }
}
