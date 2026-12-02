package studio.arite.lunaris.programs

import android.content.Context
import android.util.Log
import androidx.compose.ui.graphics.Color
import org.json.JSONObject
import java.io.File

/** How a program's launch screen looks: its background tone, the glow behind its icon and falling stars. */
data class Look(val deep: Color, val glow: Color, val streaks: List<Color>) {
    companion object {
        val Default = Look(Color(0xFF101A3A), Color(0xFFDFE6FF), listOf(Color(0xFF4263EB), Color(0xFF748FFC), Color(0xFF339AF0)))
    }
}

/** What Lunaris knows about a particular Windows program, from assets/recipes. */
data class Recipe(
    val id: String,
    val title: String,
    val short: String,
    val exeNames: List<String>,
    val palette: Palette?,
    val look: Look,
    /** Microsoft DLLs the program needs, by name (see MsRuntimes), such as d3dx9_43. */
    val runtimes: List<String> = emptyList(),
)

object Recipes {
    private const val TAG = "LunarisRecipes"
    private const val DIR = "recipes"
    private var cache: List<Recipe>? = null

    fun all(context: Context): List<Recipe> = cache ?: load(context).also { cache = it }

    fun byId(context: Context, id: String?): Recipe? = id?.let { all(context).firstOrNull { r -> r.id == it } }

    fun match(context: Context, exe: File): Recipe? =
        all(context).firstOrNull { r -> r.exeNames.any { it.equals(exe.name, ignoreCase = true) } }

    private fun load(context: Context): List<Recipe> =
        context.assets.list(DIR).orEmpty()
            .filter { it.endsWith(".json") && !it.endsWith(".schema.json") }
            .mapNotNull { name ->
                runCatching { parse(JSONObject(context.assets.open("$DIR/$name").bufferedReader().use { it.readText() })) }
                    .onFailure { Log.e(TAG, "bad recipe $name", it) }
                    .getOrNull()
            }

    private fun parse(o: JSONObject): Recipe {
        val exe = o.getJSONObject("match").getJSONArray("exe")
        val palette = o.optJSONObject("palette")?.let { Palette(color(it.getString("light")), color(it.getString("dark"))) }
        val look = o.optJSONObject("launch")?.let { l ->
            val streaks = l.getJSONArray("streaks")
            Look(color(l.getString("deep")), color(l.getString("glow")), List(streaks.length()) { color(streaks.getString(it)) })
        } ?: Look.Default
        return Recipe(
            id = o.getString("id"),
            title = o.getString("title"),
            short = o.getString("short"),
            exeNames = List(exe.length()) { exe.getString(it) },
            palette = palette,
            look = look,
            runtimes = o.optJSONArray("runtimes")?.let { r -> List(r.length()) { r.getString(it) } }.orEmpty(),
        )
    }

    private fun color(hex: String) = Color(android.graphics.Color.parseColor(hex))
}
