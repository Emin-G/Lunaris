package studio.arite.lunaris.ui.launch

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import studio.arite.lunaris.R
import studio.arite.lunaris.programs.Look
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.runtime.WineRuntime
import studio.arite.lunaris.ui.home.ProgramIcon
import studio.arite.lunaris.ui.kit.ButtonStyle
import studio.arite.lunaris.ui.kit.PillButton
import studio.arite.lunaris.ui.theme.LunarisMotion
import studio.arite.lunaris.ui.theme.LunarisType
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random

/** One program being started from its tile; [stage] follows Wine as it gets going. */
@Stable
class LaunchRequest(val program: Program, val icon: Rect, val look: Look, val recipe: String?) {
    var stage by mutableStateOf(WineRuntime.Stage.Preparing)
    /** What preparing is busy with, while [stage] is Preparing; null when only checking what's there. */
    var task by mutableStateOf<WineRuntime.Task?>(null)
    /** The compositor has the program's first window ready to be seen. */
    var windowReady by mutableStateOf(false)
}

private class Star(val x: Float, val length: Float, val size: Float, val alpha: Float, val period: Float, val phase: Float, val tint: Int)

private val stars: List<Star> = Random(2026_12_01).let { r ->
    List(150) { i ->
        val trail = i % 3 == 0
        val period = if (trail) 2.8f + r.nextFloat() * 2.6f else 8f + r.nextFloat() * 8f
        val t = r.nextFloat()
        Star(
            x = r.nextFloat() * 2000f,
            length = if (trail) 40f + r.nextFloat() * 90f else 0f,
            size = 1f + r.nextFloat() * 1.8f,
            alpha = if (trail) 0.22f + r.nextFloat() * 0.3f else 0.35f + r.nextFloat() * 0.55f,
            period = period,
            phase = r.nextFloat() * period,
            tint = if (t < 0.18f) 0 else if (t < 0.3f) 2 else -1,
        )
    }
}

private val iconSize = 168.dp
private const val WINDOW_WAIT_MS = 20_000L
/** Preparing steps stay up at least this long, so quick ones can still be read. */
private const val STEP_DWELL_MS = 700L

/** The line a task shows: a download or unpacking keeps its line while its percentage climbs. */
private fun lineOf(task: WineRuntime.Task): Any = when (task) {
    is WineRuntime.Task.Downloading -> "download" to task.name
    is WineRuntime.Task.Unpacking -> "unpack" to task.name
    else -> task
}

/**
 * The program's icon rises from its tile to the middle of a sky of falling stars in the program's
 * colours while Wine starts, then everything fades into the program's window.
 */
@Composable
fun LaunchOverlay(request: LaunchRequest, onReveal: () -> Unit, onDone: () -> Unit) {
    val grow = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    var step by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    val failed = request.stage == WineRuntime.Stage.Failed
    val task = request.task.takeIf { request.stage == WineRuntime.Stage.Preparing }
    var shown by remember { mutableStateOf<Any?>(null) }
    var finished by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        snapshotFlow { request.task?.takeIf { request.stage == WineRuntime.Stage.Preparing }?.let(::lineOf) }.collect {
            shown = it
            if (it != null) delay(STEP_DWELL_MS)
        }
    }
    val seconds by produceState(0f) {
        var start = -1L
        while (true) withFrameNanos { now ->
            if (start < 0) start = now
            value = (now - start) / 1_000_000_000f
        }
    }

    LaunchedEffect(Unit) {
        grow.animateTo(1f, tween(720, easing = LunarisMotion.emphasized))
        loading = true
    }
    // Each step stays up long enough to read, however quickly Wine gets there.
    LaunchedEffect(request.stage) {
        val target = when (request.stage) {
            WineRuntime.Stage.Preparing -> 0
            WineRuntime.Stage.Starting -> 1
            WineRuntime.Stage.Started -> 2
            WineRuntime.Stage.Failed -> return@LaunchedEffect
        }
        while (step < target) {
            delay(600)
            step++
        }
        if (target == 2) {
            delay(900)
            // Hand over once the window is there, already at its final size, not to an empty screen.
            withTimeoutOrNull(WINDOW_WAIT_MS) { snapshotFlow { request.windowReady }.first { it } }
            // The bar fills up before the program shows, rather than vanishing part way.
            finished = true
            delay(650)
            onReveal()
            launch { fade.animateTo(0f, tween(480)) }
            delay(520)
            onDone()
        }
    }
    // Downloads, unpacking and the prefix come in either order, so the bar only ever moves on.
    val reached = remember { floatArrayOf(0f) }
    val wanted = when {
        !loading -> 0f
        finished || fade.value < 1f -> 1f
        task is WineRuntime.Task.Downloading -> 0.2f * task.done
        task is WineRuntime.Task.Unpacking -> 0.2f + 0.08f * task.done
        task is WineRuntime.Task.Installing -> 0.29f
        task != null -> 0.31f
        else -> listOf(0.34f, 0.68f, 0.9f)[step]
    }
    reached[0] = maxOf(reached[0], wanted)
    val progress by animateFloatAsState(reached[0], tween(600, easing = LunarisMotion.emphasized), label = "progress")

    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }) {
        val density = LocalDensity.current
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val iconPx = with(density) { iconSize.toPx() }
        // The icon and the text under it sit together in the middle of the screen.
        val group = with(density) { (iconSize + 30.dp + 34.dp + 14.dp + (if (request.recipe != null) 40.dp else 0.dp) + 20.dp + 14.dp + 4.dp).toPx() }
        val target = Rect(Offset((width - iconPx) / 2, (height - group) / 2), Size(iconPx, iconPx))
        val from = request.icon
        val origin = from.center
        val reach = maxOf(
            hypot(origin.x, origin.y), hypot(width - origin.x, origin.y),
            hypot(origin.x, height - origin.y), hypot(width - origin.x, height - origin.y),
        )
        val look = request.look

        Canvas(
            Modifier
                .fillMaxSize()
                .drawWithContent {
                    val path = Path().apply { addOval(Rect(origin, reach * grow.value + 1f)) }
                    clipPath(path) { this@drawWithContent.drawContent() }
                },
        ) {
            sky(look, seconds, density.density)
            if (loading) puffs(look.glow, target.center, seconds, density.density)
        }

        val g = grow.value
        val rect = Rect(
            lerp(from.topLeft, target.topLeft, g),
            Size(
                from.width + (target.width - from.width) * g,
                from.height + (target.height - from.height) * g,
            ),
        )
        val breathe = if (loading && !failed) 1f + 0.015f * (1 - cos(seconds * 2 * Math.PI.toFloat() / 1.8f)) else 1f
        ProgramIcon(
            request.program,
            with(density) { rect.width.toDp() },
            Modifier
                .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                .graphicsLayer {
                    val s = breathe * (1f + 0.12f * (1f - fade.value))
                    scaleX = s
                    scaleY = s
                },
        )

        val textAlpha by animateFloatAsState(if (loading) 1f else 0f, tween(400), label = "text")
        Column(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, (target.bottom + with(density) { 30.dp.toPx() }).roundToInt()) }
                .graphicsLayer {
                    alpha = textAlpha
                    translationY = (1 - textAlpha) * 14.dp.toPx()
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(request.program.name, style = LunarisType.title.copy(fontSize = LunarisType.title.fontSize * 1.17f), color = Color.White)
            if (request.recipe != null) {
                Text(
                    stringResource(R.string.recipe_applied, request.recipe),
                    Modifier.background(Color(0x1FFFFFFF), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                    style = LunarisType.caption.copy(fontWeight = LunarisType.bodyStrong.fontWeight),
                    color = Color.White,
                )
            }
            if (failed) {
                Text(stringResource(R.string.launch_failed), style = LunarisType.body, color = Color(0xFFFECDD3), textAlign = TextAlign.Center)
                PillButton(stringResource(R.string.close), onDone, style = ButtonStyle.Ghost)
            } else {
                val labels = listOf(R.string.launch_preparing, R.string.launch_starting, R.string.launch_opening)
                AnimatedContent(
                    targetState = shown.takeIf { request.stage == WineRuntime.Stage.Preparing } ?: step,
                    transitionSpec = {
                        (fadeIn(tween(300)) + slideInVertically(tween(400)) { it / 2 }) togetherWith
                            (fadeOut(tween(250)) + slideOutVertically(tween(300)) { -it / 2 })
                    },
                    label = "step",
                ) { line ->
                    // A download or unpacking still on screen after it moved on shows as finished.
                    fun percent(kind: String) = (100 * when {
                        kind == "download" && task is WineRuntime.Task.Downloading && line == lineOf(task) -> task.done
                        kind == "unpack" && task is WineRuntime.Task.Unpacking && line == lineOf(task) -> task.done
                        else -> 1f
                    }).toInt()
                    val label = when {
                        line is Int -> stringResource(labels[line])
                        line is Pair<*, *> && line.first == "download" -> stringResource(R.string.launch_downloading, line.second as String, percent("download"))
                        line is Pair<*, *> -> stringResource(R.string.launch_unpacking, line.second as String, percent("unpack"))
                        line is WineRuntime.Task.Installing -> stringResource(R.string.launch_installing, line.name)
                        line == WineRuntime.Task.CreatingPrefix -> stringResource(R.string.launch_prefix_create)
                        line == WineRuntime.Task.LinkingEmulation -> stringResource(R.string.launch_prefix_emulation)
                        line == WineRuntime.Task.RegisteringFonts -> stringResource(R.string.launch_prefix_fonts)
                        line == WineRuntime.Task.WritingSettings -> stringResource(R.string.launch_prefix_settings)
                        line == WineRuntime.Task.SystemFiles -> stringResource(R.string.launch_prefix_system)
                        else -> stringResource(labels[0])
                    }
                    Text(label, style = LunarisType.body, color = Color(0xBFFFFFFF))
                }
                Box(Modifier.width(220.dp).height(4.dp).background(Color(0x29FFFFFF), CircleShape)) {
                    Box(Modifier.fillMaxWidth(progress).height(4.dp).background(Color.White, CircleShape))
                }
            }
        }
    }
}

/** A layered gradient in the program's tone with stars falling diagonally across all of it. */
private fun DrawScope.sky(look: Look, t: Float, dp: Float) {
    val deep = look.deep
    drawRect(Brush.linearGradient(listOf(deep, Color(0xFF0A0F24), Color(0xFF04060E)), Offset(size.width * 0.4f, 0f), Offset(size.width * 0.6f, size.height)))
    drawRect(Brush.radialGradient(listOf(look.streaks[1].copy(alpha = 0.19f), Color.Transparent), Offset(size.width * 0.5f, size.height * 0.4f), size.width * 0.42f))
    drawRect(Brush.radialGradient(listOf(look.streaks[0].copy(alpha = 0.15f), Color.Transparent), Offset(size.width * 0.88f, size.height * 0.92f), size.width * 0.5f))
    drawRect(Brush.radialGradient(listOf(look.streaks[2].copy(alpha = 0.13f), Color.Transparent), Offset(size.width * 0.08f, size.height * 0.06f), size.width * 0.45f))

    val bandWidth = 2000f * dp
    val bandHeight = 1800f * dp
    val center = Offset(size.width / 2, size.height / 2)
    rotate(24f, center) {
        translate(center.x - bandWidth / 2, center.y - bandHeight / 2) {
            scale(1500f / 1800f, 1f, Offset(bandWidth / 2, bandHeight / 2)) {
                drawCircle(Brush.radialGradient(listOf(look.streaks[0].copy(alpha = 0.2f), Color.Transparent), Offset(bandWidth / 2, bandHeight / 2), bandHeight / 2), bandHeight / 2, Offset(bandWidth / 2, bandHeight / 2))
            }
            stars.forEach { s ->
                val p = ((t + s.phase) % s.period) / s.period
                val y = (-140f + p * 2080f) * dp
                val fade = when {
                    p < 0.08f -> p / 0.08f
                    p > 0.92f -> (1 - p) / 0.08f
                    else -> 1f
                }
                val color = if (s.tint < 0) Color.White else look.streaks[s.tint]
                val x = s.x * dp
                if (s.length > 0) {
                    drawLine(
                        Brush.verticalGradient(listOf(Color.Transparent, color.copy(alpha = s.alpha * fade)), y - s.length * dp, y),
                        Offset(x, y - s.length * dp), Offset(x, y), strokeWidth = 1.5f * dp, cap = StrokeCap.Round,
                    )
                } else {
                    val r = s.size / 2 * dp
                    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = s.alpha * fade * 0.3f), Color.Transparent), Offset(x, y), r * 4), r * 4, Offset(x, y))
                    drawCircle(color.copy(alpha = s.alpha * fade), r, Offset(x, y))
                }
            }
        }
    }
    drawRect(Brush.radialGradient(0.55f to Color.Transparent, 1f to Color(0x8C02030A), center = Offset(size.width / 2, size.height * 0.45f), radius = size.maxDimension * 0.7f))
}

/** Two soft white swells behind the icon, one after the other. */
private fun DrawScope.puffs(glow: Color, center: Offset, t: Float, dp: Float) {
    listOf(0f, 1.1f).forEach { offset ->
        val p = ((t + 2.2f - offset) % 2.2f) / 2.2f
        val alpha = if (p < 0.18f) p / 0.18f * 0.6f else 0.6f * (1 - (p - 0.18f) / 0.82f)
        val radius = 130f * dp * (0.6f + 1.4f * p)
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = alpha), Color.Transparent), center, radius), radius, center)
    }
}
