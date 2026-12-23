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
import studio.arite.lunaris.settings.WebView2Build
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
    /** WebView2 build for this program alone; null follows the launcher's. */
    val webView2: WebView2Build? = null,
    /** Asks the program to open its first window maximised, like a shortcut set to run maximised. */
    val maximized: Boolean = true,
    /** The folder chosen when adding, seen by Windows as drive D:; null means the exe's own folder. */
    val folder: String? = null,
    /** The icon's file under files/icons; null until looked for in the exe, "" for the monogram. */
    val icon: String? = null,
    /** The icon is a picture to fill the tile with, rather than the program's own icon to sit on it. */
    val iconFills: Boolean = false,
    /** More folders Windows sees as drives, besides D: and the launcher's. */
    val drives: List<Drive> = emptyList(),
) {
    val monogram: String
        get() = name.trim().let { if (it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))).uppercase() }

    /**
     * This program with [saved] as its icon (null: its monogram), tinted to match: tuned programs
     * keep the colours their tuning gives them.
     */
    /** This program wearing the icon Lunaris draws for its tuning. */
    fun withTunedIcon(): Program = copy(icon = TUNED_ICON, iconFills = false)

    val isTunedIcon: Boolean get() = icon == TUNED_ICON

    companion object {
        /** [icon] for the icon Lunaris draws for a tuned program. */
        const val TUNED_ICON = "tuned"
    }

    fun withIcon(saved: ProgramIcons.Saved?, fills: Boolean = false): Program = copy(
        icon = saved?.name ?: "",
        iconFills = saved != null && fills,
        palette = when {
            recipe != null -> palette
            saved == null -> Palette.forName(name)
            else -> saved.palette ?: Palette.forName(name)
        },
    )
}

/** A folder Windows sees as a drive. */
data class Drive(val letter: Char, val path: String) {
    companion object {
        fun toJson(drives: List<Drive>) = JSONArray().apply { drives.forEach { put(JSONObject().put("letter", it.letter.toString()).put("path", it.path)) } }

        fun fromJson(array: JSONArray?): List<Drive> = (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val o = array!!.getJSONObject(i)
            val letter = o.optString("letter").firstOrNull()?.lowercaseChar() ?: return@mapNotNull null
            Drive(letter, o.optString("path").ifEmpty { return@mapNotNull null })
        }
    }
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
        var tuned = false
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            val program = Program(
                id = o.getString("id"),
                name = o.getString("name"),
                exe = o.getString("exe"),
                recipe = o.optString("recipe").ifEmpty { null },
                palette = Palette(Color(o.getInt("light")), Color(o.getInt("dark"))),
                args = o.optString("args"),
                scale = if (o.has("scale")) o.getInt("scale") else null,
                webView2 = runCatching { WebView2Build.valueOf(o.getString("webview2")) }.getOrNull(),
                maximized = o.optBoolean("maximized", true),
                folder = o.optString("folder").ifEmpty { null },
                icon = if (o.has("icon")) o.getString("icon") else null,
                iconFills = o.optBoolean("iconFills"),
                drives = Drive.fromJson(o.optJSONArray("drives")),
            )
            // Programs added before their tuning existed take it up now.
            val recipe = if (program.recipe == null) Recipes.match(context, File(program.exe)) else null
            all += recipe?.let { program.copy(recipe = it.id, palette = it.palette ?: program.palette) } ?: program
            tuned = tuned || recipe != null
        }
        if (tuned) save()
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
                p.webView2?.let { put("webview2", it.name) }
                put("maximized", p.maximized)
                p.folder?.let { put("folder", it) }
                p.icon?.let { put("icon", it) }
                if (p.iconFills) put("iconFills", true)
                if (p.drives.isNotEmpty()) put("drives", Drive.toJson(p.drives))
            })
        }
        file?.let { f ->
            val tmp = File(f.path + ".tmp")
            tmp.writeText(array.toString(2))
            tmp.renameTo(f)
        }
    }
}
