package studio.arite.lunaris.runtime

import android.content.Context
import android.system.Os
import java.io.File
import java.util.Locale

/** Brings the Wine prefix in line with Lunaris' settings: x86 emulation, DXVK, fonts and display scale. */
internal object Prefix {
    /** Bump when what [registry] writes changes. */
    private const val VERSION = 11

    /** FEX's emulator DLL, which ARM64EC processes use for x86_64 code instead of Windows' xtajit64. */
    private const val X64_EMULATOR = "libarm64ecfex.dll"

    /** FEX's emulator DLL for 32-bit x86 programs, which WoW64 runs in plain ARM64 processes. */
    private const val X86_EMULATOR = "libwow64fex.dll"
    private const val REG_FILE = "lunaris.reg"

    private val FONT_KEYS = listOf(
        "HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows NT\\CurrentVersion\\Fonts",
        "HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows\\CurrentVersion\\Fonts",
    )

    /** Wine's own TrueType fonts, by the names Wine registers them under. */
    private val WINE_FONTS = mapOf(
        "tahoma.ttf" to "Tahoma", "tahomabd.ttf" to "Tahoma Bold", "marlett.ttf" to "Marlett",
        "symbol.ttf" to "Symbol", "webdings.ttf" to "Webdings", "wingding.ttf" to "Wingdings",
    )

    private const val SYSTEM_LINK ="HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows NT\\CurrentVersion\\FontLink\\SystemLink"
    private const val REPLACEMENTS = "HKEY_CURRENT_USER\\Software\\Wine\\Fonts\\Replacements"
    private const val ENVIRONMENT = "HKEY_CURRENT_USER\\Environment"
    private const val WEBVIEW2_POLICY = "HKEY_LOCAL_MACHINE\\Software\\Policies\\Microsoft\\Edge\\WebView2\\BrowserExecutableFolder"
    private const val WEBVIEW2_DEFAULTS = "HKEY_CURRENT_USER\\Software\\Wine\\AppDefaults\\msedgewebview2.exe"

    /** Fonts that fall back to the CJK font for characters they lack. */
    private val LINKED = listOf(
        "Tahoma", "Microsoft Sans Serif", "MS Sans Serif", "MS Shell Dlg", "MS Shell Dlg 2", "Segoe UI",
        "Arial", "Times New Roman", "Courier New", "Lucida Console", "Lucida Sans Unicode",
    )

    private class Replacement(val name: String, val region: String, val mono: Boolean = false)

    /** Windows fonts programs ask for by name; region "" is the most wanted one. */
    private val REPLACED = listOf(
        Replacement("Lucida Console", "", mono = true),
        Replacement("Courier New", "", mono = true),
        Replacement("Gulim", "KR"),
        Replacement("GulimChe", "KR", mono = true),
        Replacement("Dotum", "KR"),
        Replacement("DotumChe", "KR", mono = true),
        Replacement("Batang", "KR"),
        Replacement("Malgun Gothic", "KR"),
        Replacement("MS Gothic", "JP", mono = true),
        Replacement("MS PGothic", "JP"),
        Replacement("MS UI Gothic", "JP"),
        Replacement("MS Mincho", "JP", mono = true),
        Replacement("MS PMincho", "JP"),
        Replacement("Meiryo", "JP"),
        Replacement("Meiryo UI", "JP"),
        Replacement("Yu Gothic", "JP"),
        Replacement("Yu Gothic UI", "JP"),
        Replacement("SimSun", "SC"),
        Replacement("NSimSun", "SC", mono = true),
        Replacement("Microsoft YaHei", "SC"),
        Replacement("PMingLiU", "TC"),
        Replacement("MingLiU", "TC", mono = true),
        Replacement("Microsoft JhengHei", "TC"),
    )

    /**
     * [runtimes] are Microsoft DLLs (see MsRuntimes) the program prefers to Wine's own; [webView2] is
     * the WebView2 runtime, for programs that draw web pages.
     */
    fun ensure(
        context: Context, prefix: File, scale: Int, runtimes: List<String> = emptyList(), webView2: File? = null,
        onTask: (WineRuntime.Task?) -> Unit = {},
    ) {
        val paths = WineRuntime.Paths(context)
        val fonts = CjkFonts.find()
        val dxvk = paths.dxvk.listFiles { f -> f.extension == "dll" }.orEmpty().sortedBy { it.name }
        val marker = File(prefix, ".lunaris")
        val applied = marker.takeIf { it.isFile }?.readLines().orEmpty()
        val wine = wineBuild(paths)
        val state = listOf("$VERSION", "$scale", "${fonts?.file}", "${fonts?.families}", "${dxvk.map { it.name }}", "$runtimes", wine, "${webView2?.path}")
        if (applied != state) {
            val fresh = !File(prefix, "system.reg").isFile
            if (fresh) {
                onTask(WineRuntime.Task.CreatingPrefix)
                WineRuntime.run(context, paths.wine, listOf("wineboot", "--init"), prefix)
            }
            onTask(WineRuntime.Task.LinkingEmulation)
            linkDlls(paths, prefix, dxvk)
            onTask(WineRuntime.Task.RegisteringFonts)
            // Fonts sit in C:\windows\Fonts, registered by file name as on Windows: Wine's own paths
            // mean nothing to web views, which then find no font at all.
            val fontDir = File(prefix, "drive_c/windows/Fonts")
            val wineFonts = WINE_FONTS.keys.map { File(paths.dlls, "../../share/wine/fonts/$it").canonicalFile }.filter { it.isFile }
            wineFonts.forEach { link(it, fontDir) }
            fonts?.let { link(it.file, fontDir) }
            val registered = wineFonts.associate { WINE_FONTS.getValue(it.name) to it.name } +
                listOfNotNull(fonts?.let { it.families.first() to it.file.name })
            onTask(WineRuntime.Task.WritingSettings)
            File(prefix, "drive_c/$REG_FILE").writeBytes(
                registry(scale, fonts, registered, dxvk.map { it.nameWithoutExtension } + runtimes, Links.browser(context), webView2 != null),
            )
            WineRuntime.run(context, paths.wine, listOf("regedit", "/S", "C:\\$REG_FILE"), prefix)
            // 32-bit system files install once the x86 emulator is in place, and only in bootstrap
            // mode, as when Wine starts a prefix. A different Wine brings its own system files too.
            if (fresh || applied.getOrNull(6) != wine || applied.firstOrNull() != "$VERSION") {
                onTask(WineRuntime.Task.SystemFiles)
                WineRuntime.run(context, paths.server, listOf("-k"), prefix)
                WineRuntime.run(context, paths.wine, listOf("wineboot", "-u"), prefix, mapOf("WINEBOOTSTRAPMODE" to "1"))
            }
            // Each session reads the system DPI once; programs still open close here.
            if (applied.getOrNull(1) != "$scale") WineRuntime.run(context, paths.server, listOf("-k"), prefix)
            marker.writeText(state.joinToString("\n"))
            onTask(null)
        }
        linkDlls(paths, prefix, dxvk)
        val webView2Link = File(prefix, WebView2.PREFIX_FOLDER)
        if (webView2 != null) link(webView2, webView2Link.parentFile!!, webView2Link.name) else webView2Link.delete()
    }

    /**
     * The emulators and DXVK load from system32 as native DLLs: Wine's own DLL directory is for its
     * builtin DLLs only. DXVK's are ARM64X, serving ARM64 and ARM64EC processes alike.
     */
    private fun linkDlls(paths: WineRuntime.Paths, prefix: File, dxvk: List<File>) {
        val system32 = File(prefix, "drive_c/windows/system32")
        listOf(X64_EMULATOR, X86_EMULATOR).map { File(paths.dlls, "aarch64-windows/$it") }.filter { it.isFile }.forEach { link(it, system32) }
        dxvk.forEach { link(it, system32) }
    }

    /**
     * Windows sees C: and [drives] (letter to folder) and nothing else, Wine's Z: for the whole
     * device included.
     */
    fun mapDrives(prefix: File, drives: Map<Char, File>) {
        val dosdevices = File(prefix, "dosdevices")
        // "x:" is a drive's folder, "x::" its raw device.
        dosdevices.listFiles().orEmpty().forEach { f ->
            val letter = f.name.firstOrNull() ?: return@forEach
            val drive = f.name == "$letter:" || f.name == "$letter::"
            if (drive && letter != 'c' && letter !in drives) f.delete()
        }
        drives.forEach { (letter, dir) ->
            val link = File(dosdevices, "$letter:")
            if (runCatching { Os.readlink(link.path) }.getOrNull() == dir.path) return@forEach
            link.delete()
            Os.symlink(dir.path, link.path)
        }
    }

    /**
     * Tells Wine builds apart, until components carry versions: its core library changes with every
     * build, and the i386 directory says whether it runs 32-bit programs.
     */
    private fun wineBuild(paths: WineRuntime.Paths): String {
        val ntdll = File(paths.dlls, "aarch64-unix/ntdll.so")
        return "wine ${ntdll.length()} ${File(paths.dlls, "i386-windows").isDirectory}"
    }

    private fun link(file: File, dir: File, name: String = file.name) {
        dir.mkdirs()
        val link = File(dir, name)
        if (runCatching { Os.readlink(link.path) }.getOrNull() == file.path) return
        link.delete()
        Os.symlink(file.path, link.path)
    }

    private fun registry(
        scale: Int, fonts: CjkFonts?, fontFiles: Map<String, String>, nativeDlls: List<String>, browser: String,
        webView2: Boolean,
    ): ByteArray {
        val dpi = 96 * scale / 100
        val text = buildString {
            append("Windows Registry Editor Version 5.00\n")
            key("HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Wow64\\amd64")
            append("@=\"$X64_EMULATOR\"\n")
            key("HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Wow64\\x86")
            append("@=\"$X86_EMULATOR\"\n")
            key("HKEY_CURRENT_USER\\Software\\Wine\\DllOverrides")
            nativeDlls.forEach { string(it, "native,builtin") }
            key("HKEY_CURRENT_USER\\Software\\Wine\\WineBrowser")
            string("Browsers", browser)
            key("HKEY_CURRENT_USER\\Control Panel\\Desktop")
            dword("LogPixels", dpi)
            key("HKEY_LOCAL_MACHINE\\System\\CurrentControlSet\\Hardware Profiles\\Current\\Software\\Fonts")
            dword("LogPixels", dpi)
            FONT_KEYS.forEach { fontKey ->
                key(fontKey)
                fontFiles.forEach { (name, file) -> string("$name (TrueType)", file) }
            }
            // WebView2 runs from its fixed-version folder and without Chromium's sandbox, whose
            // restricted processes can't start under Wine. Told it runs on Windows 10, it draws
            // nothing but a white page. Newer loaders ignore the folder variable in elevated
            // processes, which every Wine process is, and only follow the policy.
            val folder = WebView2.WINDOWS_FOLDER.replace("\\", "\\\\")
            key(ENVIRONMENT)
            if (webView2) {
                string("WEBVIEW2_BROWSER_EXECUTABLE_FOLDER", folder)
                string("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS", "--no-sandbox")
                key(WEBVIEW2_POLICY)
                string("*", folder)
                key(WEBVIEW2_DEFAULTS)
                string("Version", "win7")
            } else {
                delete("WEBVIEW2_BROWSER_EXECUTABLE_FOLDER")
                delete("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS")
                append("\n[-$WEBVIEW2_POLICY]\n")
                append("\n[-$WEBVIEW2_DEFAULTS]\n")
            }
            if (fonts != null) {
                key(SYSTEM_LINK)
                LINKED.forEach { name -> multiString(name, fonts.families.map { "${fonts.file.name},$it" }) }
                key(REPLACEMENTS)
                REPLACED.forEach { string(it.name, fonts.family(it.region, it.mono)) }
            }
        }
        // regedit wants UTF-16 with a byte order mark for version 5 files.
        return byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.replace("\n", "\r\n").toByteArray(Charsets.UTF_16LE)
    }

    private fun StringBuilder.key(path: String) = append("\n[$path]\n")

    private fun StringBuilder.dword(name: String, value: Int) =
        append(String.format(Locale.ROOT, "\"%s\"=dword:%08x\n", name, value))

    private fun StringBuilder.string(name: String, value: String) = append("\"$name\"=\"$value\"\n")

    private fun StringBuilder.delete(name: String) = append("\"$name\"=-\n")

    private fun StringBuilder.multiString(name: String, values: List<String>) {
        val bytes = values.joinToString("") { "$it\u0000" }.plus("\u0000").toByteArray(Charsets.UTF_16LE)
        append("\"$name\"=hex(7):")
        append(bytes.joinToString(",") { String.format(Locale.ROOT, "%02x", it) })
        append("\n")
    }
}
