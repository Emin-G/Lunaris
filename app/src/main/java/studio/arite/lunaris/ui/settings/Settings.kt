package studio.arite.lunaris.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.arite.lunaris.BuildConfig
import studio.arite.lunaris.R
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.programs.Programs
import studio.arite.lunaris.runtime.CjkFonts
import studio.arite.lunaris.runtime.DisplayScale
import studio.arite.lunaris.runtime.WineRuntime
import studio.arite.lunaris.settings.ClockStyle
import studio.arite.lunaris.settings.LauncherSettings
import studio.arite.lunaris.ui.home.ProgramIcon
import studio.arite.lunaris.ui.kit.Badge
import studio.arite.lunaris.ui.kit.ButtonStyle
import studio.arite.lunaris.ui.kit.Card
import studio.arite.lunaris.ui.kit.CardRow
import studio.arite.lunaris.ui.kit.Choice
import studio.arite.lunaris.ui.kit.Dropdown
import studio.arite.lunaris.ui.kit.LunarisIcons
import studio.arite.lunaris.ui.kit.LunarisModal
import studio.arite.lunaris.ui.kit.LunarisSlider
import studio.arite.lunaris.ui.kit.LunarisSwitch
import studio.arite.lunaris.ui.kit.ModalNav
import studio.arite.lunaris.ui.kit.ModalNavTitle
import studio.arite.lunaris.ui.kit.ModalPane
import studio.arite.lunaris.ui.kit.NavItem
import studio.arite.lunaris.ui.kit.PillButton
import studio.arite.lunaris.ui.kit.SectionLabel
import studio.arite.lunaris.ui.kit.TextInput
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisType
import studio.arite.lunaris.ui.theme.Sky

/** Whose settings are open: the launcher's, or one program's. */
sealed interface SettingsTarget {
    data object Launcher : SettingsTarget
    data class ForProgram(val id: String) : SettingsTarget
}

private enum class Page(val title: Int, val icon: ImageVector) {
    General(R.string.settings_general, LunarisIcons.Sliders),
    Display(R.string.settings_display, LunarisIcons.Display),
    Input(R.string.settings_input, LunarisIcons.Keyboard),
    Components(R.string.settings_components, LunarisIcons.Cube),
    About(R.string.settings_about, LunarisIcons.Info),
    Manage(R.string.settings_manage, LunarisIcons.Trash),
}

private val launcherPages = listOf(Page.General, Page.Display, Page.Input, Page.Components, Page.About)
private val programPages = listOf(Page.General, Page.Display, Page.Components, Page.Manage)

/** The components Lunaris runs programs with, until they are downloaded and versioned in the app. */
private val components = listOf(
    Triple("Wine", R.string.component_wine, "11.23"),
    Triple("FEX", R.string.component_fex, "2611.1"),
    Triple("DXVK", R.string.component_dxvk, "3.2"),
    Triple("Mesa Turnip", R.string.component_turnip, "26.3.1"),
)

@Composable
fun BoxScope.Settings(target: SettingsTarget?, onDismiss: () -> Unit, onRemove: (Program) -> Unit) {
    // Keep showing what was open while the window animates away.
    var shown by remember { mutableStateOf<SettingsTarget>(SettingsTarget.Launcher) }
    if (target != null) shown = target
    val program = (shown as? SettingsTarget.ForProgram)?.let { t -> Programs.all.firstOrNull { it.id == t.id } }
    val pages = if (program != null) programPages else launcherPages
    var page by remember { mutableStateOf(Page.General) }
    LaunchedEffect(target) { if (target != null) page = Page.General }

    LunarisModal(target != null, onDismiss) {
        ModalNav(
            title = {
                if (program != null) {
                    Row(
                        Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProgramIcon(program, 48.dp)
                        Column {
                            Text(program.name, style = LunarisType.bodyStrong, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.menu_settings), style = LunarisType.caption, color = Lunaris.colors.textTertiary)
                        }
                    }
                } else {
                    ModalNavTitle(stringResource(R.string.home_settings))
                }
            },
        ) {
            pages.forEach { p -> NavItem(p.icon, stringResource(p.title), selected = p == page, onClick = { page = p }) }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            ModalPane(
                header = { Text(stringResource(page.title), style = LunarisType.title, color = Color.White) },
                onClose = onDismiss,
            ) {
                AnimatedContent(
                    targetState = page to program?.id,
                    transitionSpec = { (fadeIn(tween(280)) + slideInVertically(tween(380)) { it / 30 }) togetherWith fadeOut(tween(120)) },
                    label = "page",
                ) { (p, _) ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
                        if (program != null) ProgramPage(p, program, onRemove) else LauncherPage(p)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.LauncherPage(page: Page) {
    val context = LocalContext.current
    when (page) {
        Page.General -> {
            SectionLabel(stringResource(R.string.settings_background))
            Card {
                Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Sky.all.forEach { sky -> SkySwatch(sky, sky.key == LauncherSettings.sky, Modifier.weight(1f)) { LauncherSettings.setSky(sky.key) } }
                }
            }
            SectionLabel(stringResource(R.string.settings_home))
            Card {
                CardRow(stringResource(R.string.settings_clock), stringResource(R.string.settings_clock_note)) {
                    LunarisSwitch(LauncherSettings.clock, LauncherSettings::setClock, stringResource(R.string.settings_clock))
                }
                CardRow(stringResource(R.string.settings_clock_style), divider = true) {
                    Dropdown(
                        LauncherSettings.clockStyle,
                        listOf(
                            Choice(ClockStyle.Bold, stringResource(R.string.clock_bold)),
                            Choice(ClockStyle.Wide, stringResource(R.string.clock_wide)),
                        ),
                        LauncherSettings::setClockStyle,
                        enabled = LauncherSettings.clock,
                    )
                }
                CardRow(stringResource(R.string.settings_24h), divider = true) {
                    val system = android.text.format.DateFormat.is24HourFormat(context)
                    LunarisSwitch(LauncherSettings.hours24 ?: system, LauncherSettings::setHours24, stringResource(R.string.settings_24h), enabled = LauncherSettings.clock)
                }
                CardRow(stringResource(R.string.settings_moon), stringResource(R.string.settings_moon_note), divider = true) {
                    LunarisSwitch(LauncherSettings.moon, LauncherSettings::setMoon, stringResource(R.string.settings_moon), enabled = LauncherSettings.clock)
                }
            }
        }
        Page.Display -> {
            SectionLabel(stringResource(R.string.settings_scale_section))
            Card { ScaleRow(DisplayScale.get(context)) { DisplayScale.set(context, it) } }
            SectionLabel(stringResource(R.string.settings_fonts))
            val font by produceState<String?>(null) { value = withContext(Dispatchers.IO) { CjkFonts.find()?.families?.firstOrNull() } }
            Card {
                CardRow(stringResource(R.string.settings_font), stringResource(R.string.settings_font_note)) {
                    Text(font ?: "…", style = LunarisType.bodyStrong, color = Color(0xFFD6DEFA))
                }
                CardRow(stringResource(R.string.settings_font_download), stringResource(R.string.settings_font_download_note), divider = true) {
                    Badge(stringResource(R.string.soon))
                }
            }
        }
        Page.Input -> {
            SectionLabel(stringResource(R.string.settings_keyboard))
            Card {
                CardRow(stringResource(R.string.settings_ime_key), stringResource(R.string.settings_ime_key_note)) { Badge(stringResource(R.string.soon)) }
                CardRow(stringResource(R.string.settings_auto_keyboard), stringResource(R.string.settings_auto_keyboard_note), divider = true) {
                    LunarisSwitch(LauncherSettings.autoKeyboard, LauncherSettings::setAutoKeyboard, stringResource(R.string.settings_auto_keyboard))
                }
            }
            SectionLabel(stringResource(R.string.settings_touch))
            Card {
                CardRow(stringResource(R.string.settings_hold), stringResource(R.string.settings_hold_note)) {
                    LunarisSwitch(LauncherSettings.holdForRightClick, LauncherSettings::setHoldForRightClick, stringResource(R.string.settings_hold))
                }
            }
        }
        Page.Components -> ComponentsPage(program = false)
        Page.About -> {
            SectionLabel(stringResource(R.string.app_name))
            Card {
                CardRow(stringResource(R.string.about_version)) { Text(BuildConfig.VERSION_NAME, style = LunarisType.body, color = Color(0xFFD6DEFA)) }
                CardRow(stringResource(R.string.about_license), divider = true) { Text("GPL-3.0-or-later", style = LunarisType.body, color = Color(0xFFD6DEFA)) }
                LinkRow(stringResource(R.string.about_source)) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Emin-G/Lunaris")))
                }
                CardRow(stringResource(R.string.about_notices), divider = true) { Badge(stringResource(R.string.soon)) }
            }
        }
        Page.Manage -> Unit
    }
}

@Composable
private fun ColumnScope.ProgramPage(page: Page, program: Program, onRemove: (Program) -> Unit) {
    val context = LocalContext.current
    when (page) {
        Page.General -> {
            SectionLabel(stringResource(R.string.add_name))
            var name by remember(program.id) { mutableStateOf(program.name) }
            TextInput(name, {
                name = it
                if (it.isNotBlank()) Programs.update(program.copy(name = it.trim()))
            })
            SectionLabel(stringResource(R.string.program_location))
            Card { CardRow(stringResource(R.string.add_exe), program.exe) }
            SectionLabel(stringResource(R.string.program_args))
            var args by remember(program.id) { mutableStateOf(program.args) }
            TextInput(args, {
                args = it
                Programs.update(program.copy(args = it))
            }, placeholder = stringResource(R.string.program_args_none))
        }
        Page.Display -> {
            SectionLabel(stringResource(R.string.program_window))
            Card {
                CardRow(stringResource(R.string.program_maximized), stringResource(R.string.program_maximized_note)) {
                    LunarisSwitch(program.maximized, { Programs.update(program.copy(maximized = it)) }, stringResource(R.string.program_maximized))
                }
            }
            SectionLabel(stringResource(R.string.settings_scale_section))
            val follows = program.scale == null
            Card {
                CardRow(stringResource(R.string.program_scale_follow), stringResource(R.string.program_scale_follow_note, DisplayScale.get(context))) {
                    LunarisSwitch(follows, { follow ->
                        Programs.update(program.copy(scale = if (follow) null else DisplayScale.get(context)))
                    }, stringResource(R.string.program_scale_follow))
                }
                if (!follows) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x0FFFFFFF)))
                    ScaleRow(program.scale!!) { Programs.update(program.copy(scale = it)) }
                }
            }
        }
        Page.Components -> ComponentsPage(program = true)
        Page.Manage -> {
            SectionLabel(stringResource(R.string.program_wine))
            var armed by remember(program.id) { mutableStateOf(false) }
            var done by remember(program.id) { mutableStateOf(false) }
            Card {
                CardRow(stringResource(R.string.program_reset), stringResource(if (done) R.string.program_reset_done else R.string.program_reset_note)) {
                    PillButton(
                        stringResource(if (armed) R.string.program_reset_confirm else R.string.program_reset_button),
                        {
                            if (armed) {
                                WineRuntime.forget(context, program.id)
                                armed = false
                                done = true
                            } else {
                                armed = true
                            }
                        },
                        style = if (armed) ButtonStyle.Danger else ButtonStyle.DangerSoft,
                        small = true,
                        enabled = !done,
                    )
                }
            }
            SectionLabel(stringResource(R.string.program_home))
            Card {
                CardRow(stringResource(R.string.menu_remove), stringResource(R.string.program_remove_note)) {
                    PillButton(stringResource(R.string.remove), { onRemove(program) }, style = ButtonStyle.DangerSoft, small = true)
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun ColumnScope.ComponentsPage(program: Boolean) {
    SectionLabel(stringResource(R.string.components_installed))
    Card {
        components.forEachIndexed { i, (name, role, version) ->
            CardRow(name, stringResource(role), divider = i > 0) {
                Text(version, style = LunarisType.body, color = Color(0xFFD6DEFA))
            }
        }
    }
    SectionLabel(stringResource(R.string.components_versions))
    Card {
        CardRow(
            stringResource(if (program) R.string.components_program else R.string.components_manage),
            stringResource(if (program) R.string.components_program_note else R.string.components_manage_note),
        ) { Badge(stringResource(R.string.soon)) }
    }
}

/** Display scale with its slider; [onSet] gets the value once the finger lifts. */
@Composable
private fun ScaleRow(initial: Int, onSet: (Int) -> Unit) {
    var value by remember(initial) { mutableIntStateOf(initial) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_scale), Modifier.weight(1f), style = LunarisType.body, color = Color.White)
            Text("$value%", style = LunarisType.bodyStrong, color = Color(0xFFD6DEFA))
        }
        LunarisSlider(value, DisplayScale.MIN..DisplayScale.MAX, DisplayScale.STEP, { value = it }, { onSet(value) })
        Text(stringResource(R.string.display_scale_hint), style = LunarisType.caption, color = Lunaris.colors.textTertiary)
    }
}

@Composable
private fun LinkRow(title: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x0FFFFFFF)))
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = LunarisType.body, color = Color.White)
        Icon(LunarisIcons.ChevronRight, null, Modifier.size(18.dp), tint = Color(0x99FFFFFF))
    }
}

@Composable
private fun SkySwatch(sky: Sky, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.clickable(remember { MutableInteractionSource() }, null, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(sky.top, sky.middle, sky.bottom)))
                .drawBehind {
                    val r = size.width * 0.45f
                    listOf(sky.nebulae[0] to Offset(size.width * 0.25f, size.height * 0.3f), sky.nebulae[1] to Offset(size.width * 0.78f, size.height * 0.72f))
                        .forEach { (color, at) -> drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), at, r), r, at) }
                    listOf(0.18f to 0.3f, 0.62f to 0.22f, 0.8f to 0.64f, 0.36f to 0.72f).forEach { (x, y) ->
                        drawCircle(Color(0xB3FFFFFF), 1.dp.toPx(), Offset(size.width * x, size.height * y))
                    }
                }
                .border(if (selected) 2.dp else 1.dp, if (selected) Lunaris.colors.accentSoft else Color(0x1AFFFFFF), shape),
            contentAlignment = Alignment.TopEnd,
        ) {
            if (selected) Icon(LunarisIcons.Check, null, Modifier.padding(8.dp).size(20.dp), tint = Color.White)
        }
        Text(stringResource(sky.label), style = LunarisType.body, color = if (selected) Color.White else Color(0xC7FFFFFF))
    }
}
