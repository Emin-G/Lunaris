package studio.arite.lunaris.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.arite.lunaris.R
import studio.arite.lunaris.programs.Palette
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.programs.Programs
import studio.arite.lunaris.programs.Recipes
import studio.arite.lunaris.runtime.MsRuntimes
import studio.arite.lunaris.runtime.WebView2
import studio.arite.lunaris.runtime.WineRuntime
import studio.arite.lunaris.settings.LauncherSettings
import studio.arite.lunaris.settings.WebView2Build
import studio.arite.lunaris.ui.kit.Badge
import studio.arite.lunaris.ui.kit.ButtonStyle
import studio.arite.lunaris.ui.kit.Card
import studio.arite.lunaris.ui.kit.CardRow
import studio.arite.lunaris.ui.kit.Choice
import studio.arite.lunaris.ui.kit.Dropdown
import studio.arite.lunaris.ui.kit.LunarisIcons
import studio.arite.lunaris.ui.kit.PillButton
import studio.arite.lunaris.ui.kit.SectionLabel
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisType
import java.io.File

/** The components page is a list of these; each opens onto what it holds. Tiles take home-screen tones. */
internal enum class ComponentGroup(val title: Int, val note: Int, val icon: ImageVector, val tones: Palette) {
    Running(R.string.group_running, R.string.group_running_note, LunarisIcons.Play, Palette(Color(0xFF6AAEE8), Color(0xFF24448F))),
    Graphics(R.string.group_graphics, R.string.group_graphics_note, LunarisIcons.Display, Palette(Color(0xFFA78BFA), Color(0xFF4338CA))),
    WebView(R.string.group_web, R.string.group_web_note, LunarisIcons.Globe, Palette(Color(0xFF5FD3C4), Color(0xFF16627A))),
    Windows(R.string.group_windows, R.string.group_windows_note, LunarisIcons.Tiles, Palette(Color(0xFFE8B65A), Color(0xFF8F5216))),
}

/** What ships inside Lunaris, until it is downloaded and versioned in the app. */
private class Bundled(val name: String, val role: Int, val version: String, val group: ComponentGroup)

private val bundled = listOf(
    Bundled("Wine", R.string.component_wine, "11.23", ComponentGroup.Running),
    Bundled("FEX", R.string.component_fex, "2611.1", ComponentGroup.Running),
    Bundled("DXVK", R.string.component_dxvk, "3.2", ComponentGroup.Graphics),
    Bundled("Mesa Turnip", R.string.component_turnip, "26.3.1", ComponentGroup.Graphics),
)

private val builds = listOf<Choice<WebView2Build?>>(Choice(WebView2Build.Arm64, "ARM64"), Choice(WebView2Build.X64, "x64"))

private fun buildName(build: WebView2Build) = builds.first { it.value == build }.label

/** What a program gets beyond what every program does; null until known. */
private class Extras(val webView2: Boolean, val runtimes: List<String>)

@Composable
private fun extrasOf(program: Program): Extras? {
    val context = LocalContext.current
    val extras by produceState<Extras?>(null, program.id) {
        value = withContext(Dispatchers.IO) {
            val recipe = Recipes.byId(context, program.recipe) ?: Recipes.match(context, File(program.exe))
            val runtimes = recipe?.runtimes.orEmpty()
            Extras(
                WineRuntime.getsWebView2(context, program.id, File(program.exe), runtimes),
                runtimes.filter { it in MsRuntimes.known(context) },
            )
        }
    }
    return extras
}

@Composable
internal fun ColumnScope.ComponentsPage(program: Program?, group: ComponentGroup?, onOpen: (ComponentGroup) -> Unit) {
    val context = LocalContext.current
    val extras = program?.let { extrasOf(it) }
    if (group != null) {
        GroupHero(group)
        when (group) {
            ComponentGroup.Running, ComponentGroup.Graphics -> BundledList(group)
            ComponentGroup.WebView -> WebViewGroup(program)
            ComponentGroup.Windows -> WindowsGroup(program, extras?.runtimes)
        }
        return
    }
    val runtimes by produceState(0) { value = withContext(Dispatchers.IO) { MsRuntimes.known(context).values.count { it.isFile } } }
    val groups = ComponentGroup.entries.filter {
        when (it) {
            // A program sees web view once it gets WebView2, or while it keeps a build of its own to go back from.
            ComponentGroup.WebView -> program == null || program.webView2 != null || extras?.webView2 == true
            ComponentGroup.Windows -> program == null || !extras?.runtimes.isNullOrEmpty()
            else -> true
        }
    }
    Card(Modifier.padding(top = 10.dp)) {
        groups.forEachIndexed { i, g ->
            val value = when (g) {
                ComponentGroup.Running, ComponentGroup.Graphics ->
                    bundled.filter { it.group == g }.joinToString("  ·  ") { "${it.name} ${it.version}" }
                ComponentGroup.WebView -> "WebView2 ${WebView2.VERSION.substringBefore('.')}  ·  ${buildName(program?.webView2 ?: LauncherSettings.webView2)}"
                ComponentGroup.Windows -> (extras?.runtimes?.size ?: runtimes).let {
                    if (it > 0) stringResource(R.string.component_count, it) else stringResource(R.string.component_none)
                }
            }
            GroupRow(g, value, divider = i > 0) { onOpen(g) }
        }
    }
}

/** A small home-screen tile: the group's two tones with a gloss on top, its icon in white. */
@Composable
private fun GroupTile(group: ComponentGroup, size: Dp) {
    val shape = RoundedCornerShape(size * 0.29f)
    Box(
        Modifier
            .size(size)
            .shadow(size * 0.14f, shape, ambientColor = Color(0xFF02040E), spotColor = Color(0xFF02040E))
            .background(Brush.linearGradient(listOf(group.tones.light, group.tones.dark)), shape)
            .background(Brush.verticalGradient(0f to Color(0x38FFFFFF), 0.46f to Color.Transparent), shape),
        contentAlignment = Alignment.Center,
    ) { Icon(group.icon, null, Modifier.size(size * 0.46f), tint = Color.White) }
}

@Composable
private fun GroupRow(group: ComponentGroup, summary: String, divider: Boolean, onClick: () -> Unit) {
    if (divider) Box(Modifier.padding(start = 78.dp).fillMaxWidth().height(1.dp).background(Color(0x0FFFFFFF)))
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        GroupTile(group, 44.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(group.title), style = LunarisType.bodyStrong, color = Color.White)
            Text(summary, style = LunarisType.caption, color = Lunaris.colors.textTertiary)
        }
        Icon(LunarisIcons.ChevronRight, null, Modifier.size(16.dp), tint = Color(0x59FFFFFF))
    }
}

/** The top of an open group: its tile on a wash of its colour, and what it is for. */
@Composable
private fun GroupHero(group: ComponentGroup) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .padding(top = 10.dp, bottom = 4.dp)
            .fillMaxWidth()
            .background(Brush.linearGradient(listOf(group.tones.light.copy(alpha = 0.20f), group.tones.dark.copy(alpha = 0.06f))), shape)
            .border(1.dp, group.tones.light.copy(alpha = 0.16f), shape)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        GroupTile(group, 60.dp)
        Text(stringResource(group.note), Modifier.weight(1f), style = LunarisType.body, color = Color(0xCCFFFFFF))
    }
}

@Composable
private fun Version(text: String, group: ComponentGroup) {
    Badge(text, color = group.tones.light, background = group.tones.light.copy(alpha = 0.12f))
}

@Composable
private fun ColumnScope.BundledList(group: ComponentGroup) {
    SectionLabel(stringResource(R.string.settings_components))
    Card {
        bundled.filter { it.group == group }.forEachIndexed { i, c ->
            CardRow(c.name, stringResource(c.role), divider = i > 0) { Version(c.version, group) }
        }
    }
}

/** Downloaded parts can go; whatever needs one fetches it again. Not while programs run off it. */
@Composable
private fun RemoveButton(key: Any, onRemove: () -> Unit) {
    var armed by remember(key) { mutableStateOf(false) }
    PillButton(
        stringResource(if (armed) R.string.component_remove_confirm else R.string.component_remove),
        {
            if (armed) {
                armed = false
                onRemove()
            } else {
                armed = true
            }
        },
        style = if (armed) ButtonStyle.Danger else ButtonStyle.DangerSoft,
        small = true,
        enabled = WineRuntime.running.isEmpty(),
    )
}

@Composable
private fun RemoveNote() {
    val busy = WineRuntime.running.isNotEmpty()
    Text(
        stringResource(if (busy) R.string.component_busy else R.string.component_remove_note),
        Modifier.padding(start = 4.dp, top = 12.dp),
        style = LunarisType.caption,
        color = Lunaris.colors.textTertiary,
    )
}

@Composable
private fun ColumnScope.WebViewGroup(program: Program?) {
    val context = LocalContext.current
    SectionLabel(stringResource(R.string.component_settings))
    Card {
        CardRow(stringResource(R.string.webview2_build), stringResource(R.string.webview2_build_note)) {
            if (program == null) {
                Dropdown<WebView2Build?>(LauncherSettings.webView2, builds, { it?.let(LauncherSettings::setWebView2) })
            } else {
                Dropdown(
                    program.webView2,
                    listOf<Choice<WebView2Build?>>(Choice(null, stringResource(R.string.webview2_follow, buildName(LauncherSettings.webView2)))) + builds,
                    { Programs.update(program.copy(webView2 = it)) },
                )
            }
        }
    }
    if (program != null) return
    var refresh by remember { mutableIntStateOf(0) }
    SectionLabel(stringResource(R.string.settings_components))
    Card {
        WebView2Build.entries.forEachIndexed { i, build ->
            val folder = remember(build, refresh) { WebView2.folder(context, build) }
            val size by produceState<Long?>(null, folder) {
                value = withContext(Dispatchers.IO) { folder?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } }
            }
            val status = when {
                folder == null -> stringResource(R.string.component_not_downloaded)
                else -> "${WebView2.VERSION}  ·  " + (size?.let { Formatter.formatShortFileSize(context, it) } ?: "…")
            }
            CardRow(buildName(build), status, divider = i > 0) {
                if (folder != null) RemoveButton(build to refresh) {
                    runCatching { WebView2.remove(context, build) }
                    refresh++
                }
            }
        }
    }
    RemoveNote()
}

/** The launcher lists every DLL it can fetch, a program only those it uses. */
@Composable
private fun ColumnScope.WindowsGroup(program: Program?, uses: List<String>?) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val known = MsRuntimes.known(context).filterKeys { program == null || it in uses.orEmpty() }
    SectionLabel(stringResource(R.string.settings_components))
    Card {
        known.entries.forEachIndexed { i, (name, file) ->
            val present = remember(name, refresh) { file.isFile }
            val status = if (present) Formatter.formatShortFileSize(context, file.length()) else stringResource(R.string.component_not_downloaded)
            CardRow("$name.dll", status, divider = i > 0) {
                if (present) RemoveButton(name to refresh) {
                    MsRuntimes.remove(context, name)
                    refresh++
                }
            }
        }
    }
    RemoveNote()
}
