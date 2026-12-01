package studio.arite.lunaris.programs

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** Two tones of a program's tile, light at the top left to dark at the bottom right. */
data class Palette(val light: Color, val dark: Color) {
    companion object {
        private val defaults = listOf(
            Palette(Color(0xFF6AAEE8), Color(0xFF24448F)),
            Palette(Color(0xFF8A9BD6), Color(0xFF3B4A8C)),
            Palette(Color(0xFF5FD3C4), Color(0xFF16627A)),
            Palette(Color(0xFFE8B65A), Color(0xFF8F5216)),
            Palette(Color(0xFFF0839A), Color(0xFF6D4BD1)),
            Palette(Color(0xFFA78BFA), Color(0xFF4338CA)),
        )

        fun forName(name: String) = defaults[abs(name.hashCode()) % defaults.size]
    }
}

/** A Windows program on the home screen. Each one gets its own Wine prefix. */
data class Program(
    val id: String,
    val name: String,
    /** Unix path of the .exe, usually in shared storage. */
    val exe: String,
    val recipe: String?,
    val palette: Palette,
    /** Extra command-line arguments, split on spaces. */
    val args: String = "",
    /** Display scale in percent for this program alone; null follows the launcher's. */
    val scale: Int? = null,
    /** Asks the program to open its first window maximised, like a shortcut set to run maximised. */
    val maximized: Boolean = true,
) {
    val monogram: String
        get() = name.trim().let { if (it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))).uppercase() }
}

/** The home screen's programs, kept in programs.json under the app's files. */
object Programs {
    private var file: File? = null
    val all: SnapshotStateList<Program> = mutableStateListOf()

    /** The program added last, until its tile has made its entrance. */
    var arrived by mutableStateOf<String?>(null)

    fun load(context: Context) {
        if (file != null) return
        val f = File(context.filesDir, "programs.json")
        file = f
        if (!f.isFile) return
        val array = runCatching { JSONArray(f.readText()) }.getOrNull() ?: return
        all.clear()
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            all += Program(
                id = o.getString("id"),
                name = o.getString("name"),
                exe = o.getString("exe"),
                recipe = o.optString("recipe").ifEmpty { null },
                palette = Palette(Color(o.getInt("light")), Color(o.getInt("dark"))),
                args = o.optString("args"),
                scale = if (o.has("scale")) o.getInt("scale") else null,
                maximized = o.optBoolean("maximized", true),
            )
        }
    }

    fun add(program: Program) {
        arrived = program.id
        all += program
        save()
    }

    fun update(program: Program) {
        val i = all.indexOfFirst { it.id == program.id }
        if (i < 0) return
        all[i] = program
        save()
    }

    fun remove(id: String) {
        all.removeAll { it.id == id }
        save()
    }

    private fun save() {
        val array = JSONArray()
        all.forEach { p ->
            array.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("exe", p.exe)
                p.recipe?.let { put("recipe", it) }
                put("light", p.palette.light.toArgb())
                put("dark", p.palette.dark.toArgb())
                if (p.args.isNotEmpty()) put("args", p.args)
                p.scale?.let { put("scale", it) }
                put("maximized", p.maximized)
            })
        }
        file?.let { f ->
            val tmp = File(f.path + ".tmp")
            tmp.writeText(array.toString(2))
            tmp.renameTo(f)
        }
    }
}
