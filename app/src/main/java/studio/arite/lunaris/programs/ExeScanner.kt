package studio.arite.lunaris.programs

import android.content.Context
import java.io.File

/** Finds the Windows programs in a folder, most likely main program first. */
object ExeScanner {
    class Found(val file: File, val depth: Int, val recipe: Recipe?)

    private const val MAX_DEPTH = 4
    private const val MAX_DIRS = 4000
    private const val MAX_FOUND = 300

    /** Installers, updaters and helpers ship next to the main program but are rarely what users want. */
    internal val helper = Regex("unins|setup|install|update|crash|report|helper|vcredist|dxsetup|redist", RegexOption.IGNORE_CASE)

    /** Folders Wine itself fills in Program Files, with stand-ins rather than anything installed. */
    private val wineOwn = setOf("common files", "internet explorer", "windows media player", "windows nt")

    /** Programs an installer put into the Wine prefix [prefix], most likely main program first. */
    fun scanInstalled(context: Context, prefix: File): List<Found> {
        val drive = File(prefix, "drive_c")
        val roots = listOf(File(drive, "Program Files"), File(drive, "Program Files (x86)")) +
            File(drive, "users").listFiles().orEmpty().map { File(it, "AppData/Local/Programs") }
        return roots.filter { it.isDirectory }
            .flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory && it.name.lowercase() !in wineOwn } }
            .flatMap { scan(context, it) }
            .sortedWith(compareBy<Found> { it.recipe == null }.thenBy { helper.containsMatchIn(it.file.name) }.thenBy { it.depth })
    }

    /** The folder an installer made for [file], which names the program better than its exe does. */
    fun installedName(file: File): String? {
        var dir = file.parentFile
        while (dir?.parentFile != null) {
            val parent = dir.parentFile!!.name.lowercase()
            if (parent == "program files" || parent == "program files (x86)" || parent == "programs") return dir.name
            dir = dir.parentFile
        }
        return null
    }

    fun scan(context: Context, root: File): List<Found> {
        val found = mutableListOf<Found>()
        val queue = ArrayDeque(listOf(root to 0))
        var dirs = 0
        while (queue.isNotEmpty() && dirs < MAX_DIRS && found.size < MAX_FOUND) {
            val (dir, depth) = queue.removeFirst()
            dirs++
            val children = dir.listFiles() ?: continue
            for (child in children.sortedBy { it.name.lowercase() }) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (depth < MAX_DEPTH) queue.addLast(child to depth + 1)
                } else if (child.extension.equals("exe", ignoreCase = true)) {
                    found += Found(child, depth, Recipes.match(context, child))
                }
            }
        }
        return found.sortedWith(
            compareBy<Found> { it.recipe == null }
                .thenBy { helper.containsMatchIn(it.file.name) }
                .thenBy { it.depth }
                .thenByDescending { it.file.length() },
        )
    }
}
