package studio.arite.lunaris.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import studio.arite.lunaris.R
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.programs.Programs
import studio.arite.lunaris.settings.LauncherSettings
import studio.arite.lunaris.ui.kit.ButtonStyle
import studio.arite.lunaris.ui.kit.LunarisIcons
import studio.arite.lunaris.ui.kit.PillButton
import studio.arite.lunaris.ui.kit.glass
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisMotion
import studio.arite.lunaris.ui.theme.LunarisType
import studio.arite.lunaris.ui.theme.Sky
import kotlin.math.roundToInt

private class MenuTarget(val program: Program, val icon: Rect)

@Composable
fun HomeScreen(
    sky: Sky,
    onLaunch: (Program, Rect) -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    onProgramSettings: (Program) -> Unit,
    onRemoved: (Program) -> Unit,
    onQuit: (Program) -> Unit,
    /** Ids of programs whose Wine is running. */
    running: Map<String, Boolean> = emptyMap(),
    /** The program whose launch is playing over the home screen, if any. */
    launching: String? = null,
    /** The program whose screen is shrinking back into its icon, if any. */
    returning: String? = null,
    /** The program whose icon just took its screen back. */
    glint: String? = null,
    onIconBounds: (String, Rect) -> Unit = { _, _ -> },
    /** Asks to remove a program from elsewhere, such as its settings: shows the same confirmation. */
    removeRequest: Program? = null,
    onRemoveRequestSeen: () -> Unit = {},
    /** The home screen is behind a program: it eases back in when this turns false. */
    receded: Boolean = false,
    /** A window is open over the home screen. */
    covered: Boolean = false,
) {
    var menu by remember { mutableStateOf<MenuTarget?>(null) }
    var confirm by remember { mutableStateOf<Program?>(null) }
    LaunchedEffect(removeRequest) {
        if (removeRequest != null) {
            confirm = removeRequest
            onRemoveRequestSeen()
        }
    }
    var leaving by remember { mutableStateOf<String?>(null) }
    val focusBlur by animateFloatAsState(
        when {
            receded -> 10f
            confirm != null || covered -> 8f
            else -> 0f
        },
        tween(650), label = "focusBlur",
    )
    val recede by animateFloatAsState(if (receded) 1f else 0f, tween(650, easing = LunarisMotion.emphasized), label = "recede")
    LaunchedEffect(Programs.arrived) {
        if (Programs.arrived != null) {
            delay(1000)
            Programs.arrived = null
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = constraints
        val screenWidth = maxWidth
        SpaceBackground(sky, Modifier.fillMaxSize())
        Image(
            painterResource(R.drawable.lunaris_logo),
            null,
            Modifier.align(Alignment.TopEnd).padding(top = 52.dp, end = 64.dp).size(44.dp).graphicsLayer { alpha = 0.9f },
        )

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 1f - 0.06f * recede
                    scaleX = s
                    scaleY = s
                    alpha = 1f - 0.55f * recede
                }
                .blur(focusBlur.dp),
        ) {
            val clockShown by animateFloatAsState(if (LauncherSettings.clock) 1f else 0f, tween(450, easing = LunarisMotion.emphasized), label = "clock")
            if (clockShown > 0f) {
                Clock(
                    LauncherSettings.clockStyle, LauncherSettings.hours24, LauncherSettings.moon,
                    Modifier.padding(start = 76.dp, top = 48.dp).graphicsLayer {
                        alpha = clockShown
                        translationY = (1 - clockShown) * -12.dp.toPx()
                    },
                )
            }
            val gridTop = 150.dp + 114.dp * clockShown

            val programs = Programs.all
            if (programs.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 340.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.home_empty_title), style = LunarisType.heading, color = Color.White)
                    Text(stringResource(R.string.home_empty_body), style = LunarisType.body, color = Lunaris.colors.textSecondary)
                }
            } else {
                val gap = 36.dp
                val columns = ((screenWidth - 152.dp + gap) / (TileWidth + gap)).toInt().coerceIn(1, 8)
                Column(
                    Modifier.align(Alignment.TopCenter).padding(top = gridTop).width(TileWidth * columns + gap * (columns - 1)),
                    verticalArrangement = Arrangement.spacedBy(30.dp),
                ) {
                    programs.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { program ->
                                val mode = when {
                                    launching == program.id || returning == program.id -> TileMode.Hidden
                                    menu == null -> TileMode.Normal
                                    menu?.program?.id == program.id -> TileMode.Lifted
                                    else -> TileMode.Dimmed
                                }
                                key(program.id) {
                                    ProgramTile(
                                        program = program,
                                        mode = mode,
                                        arriving = Programs.arrived == program.id,
                                        leaving = leaving == program.id,
                                        running = running[program.id] == true,
                                        glint = glint == program.id,
                                        onIconBounds = { onIconBounds(program.id, it) },
                                        onLaunch = { onLaunch(program, it) },
                                        onMenu = { menu = MenuTarget(program, it) },
                                        onGone = {
                                            Programs.remove(program.id)
                                            onRemoved(program)
                                            leaving = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Dock(
                onAdd = onAdd,
                onSettings = onSettings,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
            )
        }

        menu?.let { target ->
            Box(
                Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { menu = null },
            )
            ProgramMenu(
                target = target,
                screenWidth = screen.maxWidth,
                screenHeight = screen.maxHeight,
                running = running[target.program.id] == true,
                onQuit = {
                    menu = null
                    onQuit(target.program)
                },
                onRun = {
                    menu = null
                    onLaunch(target.program, target.icon)
                },
                onSettings = {
                    menu = null
                    onProgramSettings(target.program)
                },
                onRemove = {
                    menu = null
                    confirm = target.program
                },
            )
        }

        confirm?.let { program ->
            RemoveDialog(
                program = program,
                onCancel = { confirm = null },
                onRemove = {
                    confirm = null
                    leaving = program.id
                },
            )
        }
    }
}

@Composable
private fun Dock(onAdd: () -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier.glass(shape).padding(7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DockButton(LunarisIcons.Plus, stringResource(R.string.home_add), onAdd)
        DockButton(LunarisIcons.Sliders, stringResource(R.string.home_settings), onSettings)
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .widthIn(min = 112.dp)
            .height(52.dp)
            .background(if (hovered) Lunaris.colors.hover else Color.Transparent, RoundedCornerShape(18.dp))
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = Color.White)
        Text(label, style = LunarisType.body, color = Color.White)
    }
}

@Composable
private fun ProgramMenu(
    target: MenuTarget,
    screenWidth: Int,
    screenHeight: Int,
    running: Boolean,
    onQuit: () -> Unit,
    onRun: () -> Unit,
    onSettings: () -> Unit,
    onRemove: () -> Unit,
) {
    val density = LocalDensity.current
    val width = with(density) { 264.dp.toPx() }
    val height = with(density) { (if (running) 270 else 226).dp.toPx() }
    val gap = with(density) { 22.dp.toPx() }
    val margin = with(density) { 24.dp.toPx() }
    val toRight = target.icon.right + gap + width <= screenWidth - margin
    val x = if (toRight) target.icon.right + gap else target.icon.left - gap - width
    val y = (target.icon.top - with(density) { 6.dp.toPx() }).coerceIn(margin, screenHeight - margin - height)
    val pop = remember { Animatable(0f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, tween(300, easing = LunarisMotion.overshoot)) }
    val shape = RoundedCornerShape(22.dp)

    Column(
        Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .graphicsLayer {
                transformOrigin = TransformOrigin(if (toRight) 0f else 1f, 0f)
                val s = 0.85f + 0.15f * pop.value
                scaleX = s
                scaleY = s
                alpha = pop.value.coerceIn(0f, 1f)
            }
            .width(264.dp)
            .glass(shape, strong = true)
            .padding(8.dp),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp)) {
            Text(target.program.name, style = LunarisType.bodyStrong, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(target.program.exe, style = LunarisType.caption, color = Lunaris.colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Lunaris.colors.divider))
        Spacer(Modifier.height(6.dp))
        MenuItem(LunarisIcons.Play, stringResource(if (running) R.string.menu_open else R.string.menu_run), Color.White, onRun)
        if (running) MenuItem(LunarisIcons.Close, stringResource(R.string.menu_quit), Color.White, onQuit)
        MenuItem(LunarisIcons.Sliders, stringResource(R.string.menu_settings), Color.White, onSettings)
        MenuItem(LunarisIcons.Trash, stringResource(R.string.menu_remove), Color(0xFFFDA4AF), onRemove)
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(if (hovered) Lunaris.colors.hover else Color.Transparent, RoundedCornerShape(14.dp))
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = color)
        Text(label, style = LunarisType.body, color = color)
    }
}

@Composable
private fun RemoveDialog(program: Program, onCancel: () -> Unit, onRemove: () -> Unit) {
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(320, easing = LunarisMotion.overshoot)) }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = appear.value.coerceIn(0f, 1f) }
            .background(Lunaris.colors.scrim)
            .clickable(remember { MutableInteractionSource() }, null, onClick = onCancel),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .graphicsLayer {
                    val s = 0.85f + 0.15f * appear.value
                    scaleX = s
                    scaleY = s
                }
                .width(400.dp)
                .glass(shape, strong = true)
                .clickable(remember { MutableInteractionSource() }, null) {}
                .padding(start = 28.dp, end = 28.dp, top = 30.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ProgramIcon(program, 72.dp)
            Spacer(Modifier.height(16.dp))
            Text(program.name, style = LunarisType.heading, color = Color.White, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.remove_question), style = LunarisType.body, color = Color(0xDBFFFFFF))
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.remove_body),
                style = LunarisType.caption.copy(lineHeight = LunarisType.caption.fontSize * 1.55f),
                color = Lunaris.colors.textTertiary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(stringResource(R.string.cancel), onCancel, Modifier.weight(1f))
                PillButton(stringResource(R.string.remove), onRemove, Modifier.weight(1f), style = ButtonStyle.Danger)
            }
        }
    }
}
