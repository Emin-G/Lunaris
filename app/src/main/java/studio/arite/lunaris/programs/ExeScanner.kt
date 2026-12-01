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
    private val helper = Regex("unins|setup|install|update|crash|report|helper|vcredist|dxsetup|redist", RegexOption.IGNORE_CASE)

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
