package studio.arite.lunaris.runtime

import android.content.Context
import android.system.Os
import java.io.File
import java.util.Locale

/** Brings the Wine prefix in line with Lunaris' settings: x86 emulation, DXVK, fonts and display scale. */
internal object Prefix {
    /** Bump when what [registry] writes changes. */
    private const val VERSION = 3

    /** FEX's emulator DLL, which ARM64EC processes use for x86_64 code instead of Windows' xtajit64. */
    private const val X64_EMULATOR = "libarm64ecfex.dll"
    private const val REG_FILE = "lunaris.reg"

    private const val SYSTEM_LINK = "HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows NT\\CurrentVersion\\FontLink\\SystemLink"
    private const val REPLACEMENTS = "HKEY_CURRENT_USER\\Software\\Wine\\Fonts\\Replacements"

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

    /** [runtimes] are Microsoft DLLs (see MsRuntimes) the program prefers to Wine's own. */
    fun ensure(context: Context, prefix: File, scale: Int, runtimes: List<String> = emptyList()) {
        val paths = WineRuntime.Paths(context)
        val fonts = CjkFonts.find()
        val dxvk = paths.dxvk.listFiles { f -> f.extension == "dll" }.orEmpty().sortedBy { it.name }
        val marker = File(prefix, ".lunaris")
        val applied = marker.takeIf { it.isFile }?.readLines().orEmpty()
        val state = listOf("$VERSION", "$scale", "${fonts?.file}", "${fonts?.families}", "${dxvk.map { it.name }}", "$runtimes")
        if (applied != state) {
            if (!File(prefix, "system.reg").isFile) WineRuntime.run(context, paths.wine, listOf("wineboot", "--init"), prefix)
            fonts?.let { link(it.file, File(prefix, "drive_c/windows/Fonts")) }
            File(prefix, "drive_c/$REG_FILE").writeBytes(registry(scale, fonts, dxvk.map { it.nameWithoutExtension } + runtimes))
            WineRuntime.run(context, paths.wine, listOf("regedit", "/S", "C:\\$REG_FILE"), prefix)
            // Each session reads the system DPI once; programs still open close here.
            if (applied.getOrNull(1) != "$scale") WineRuntime.run(context, paths.server, listOf("-k"), prefix)
            marker.writeText(state.joinToString("\n"))
        }
        // The emulator and DXVK load from system32 as native DLLs: Wine's own DLL directory is for
        // its builtin DLLs only. DXVK's are ARM64X, serving ARM64 and ARM64EC processes alike.
        val system32 = File(prefix, "drive_c/windows/system32")
        val emulator = File(paths.dlls, "aarch64-windows/$X64_EMULATOR")
        if (emulator.isFile) link(emulator, system32)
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

    private fun link(file: File, dir: File) {
        dir.mkdirs()
        val link = File(dir, file.name)
        if (runCatching { Os.readlink(link.path) }.getOrNull() == file.path) return
        link.delete()
        Os.symlink(file.path, link.path)
    }

    private fun registry(scale: Int, fonts: CjkFonts?, nativeDlls: List<String>): ByteArray {
        val dpi = 96 * scale / 100
        val text = buildString {
            append("Windows Registry Editor Version 5.00\n")
            key("HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Wow64\\amd64")
            append("@=\"$X64_EMULATOR\"\n")
            key("HKEY_CURRENT_USER\\Software\\Wine\\DllOverrides")
            nativeDlls.forEach { string(it, "native,builtin") }
            key("HKEY_CURRENT_USER\\Control Panel\\Desktop")
            dword("LogPixels", dpi)
            key("HKEY_LOCAL_MACHINE\\System\\CurrentControlSet\\Hardware Profiles\\Current\\Software\\Fonts")
            dword("LogPixels", dpi)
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

    private fun StringBuilder.multiString(name: String, values: List<String>) {
        val bytes = values.joinToString("") { "$it\u0000" }.plus("\u0000").toByteArray(Charsets.UTF_16LE)
        append("\"$name\"=hex(7):")
        append(bytes.joinToString(",") { String.format(Locale.ROOT, "%02x", it) })
        append("\n")
    }
}
