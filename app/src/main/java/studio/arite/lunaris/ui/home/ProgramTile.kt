package studio.arite.lunaris.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.arite.lunaris.programs.ProgramIcons
import kotlinx.coroutines.delay
import studio.arite.lunaris.R
import kotlin.math.PI
import kotlin.math.sin
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.ui.theme.LunarisMotion
import studio.arite.lunaris.ui.theme.LunarisType

enum class TileMode { Normal, Dimmed, Lifted, Hidden }

val TileWidth = 132.dp
val IconSize = 104.dp

/**
 * The rounded-square program icon: its own icon or a picture filling the tile, the icon Lunaris
 * draws for a tuned program, or its monogram. [preview] shows an icon not saved yet.
 */
@Composable
fun ProgramIcon(program: Program, size: Dp, modifier: Modifier = Modifier, preview: ImageBitmap? = null) {
    val context = LocalContext.current
    val name = program.icon?.takeIf { it.isNotEmpty() && !program.isTunedIcon }
    // Keyed on the name: a new icon must replace the old one, not wait behind it.
    val saved by produceState(name?.let(ProgramIcons::cached), name) {
        value = name?.let { ProgramIcons.cached(it) ?: withContext(Dispatchers.IO) { ProgramIcons.load(context, it) } }
    }
    val image = preview ?: saved
    val crops = preview == null && program.iconFills
    val shape = RoundedCornerShape(size * 0.29f)
    Box(
        modifier
            .size(size)
            .shadow(size * 0.14f, shape, ambientColor = Color(0xFF02040E), spotColor = Color(0xFF02040E))
            .background(Brush.linearGradient(listOf(program.palette.light, program.palette.dark)), shape)
            .background(Brush.verticalGradient(0f to Color(0x38FFFFFF), 0.46f to Color.Transparent), shape),
        contentAlignment = Alignment.Center,
    ) { IconFace(program, image, crops, size) }
}

/** What fills an icon tile: the icon or picture edge to edge, a tuned program's drawn icon, or the monogram. */
@Composable
fun IconFace(program: Program, image: ImageBitmap?, crops: Boolean, size: Dp) {
    val tuned = TunedIcons.of(program.recipe).takeIf { image == null && program.isTunedIcon }
    when {
        tuned != null -> Icon(tuned, null, Modifier.size(size * 0.72f), tint = Color.Unspecified)
        image != null -> Image(
            image, null, Modifier.size(size).clip(RoundedCornerShape(size * 0.29f)),
            contentScale = if (crops) ContentScale.Crop else ContentScale.Fit,
            filterQuality = FilterQuality.High,
        )
        else -> Text(
            program.monogram,
            style = TextStyle(
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                shadow = Shadow(Color(0x40000000), Offset(0f, 4f), 8f),
            ),
        )
    }
}

private val moonlight = Color(0xFFDCE4FF)

/**
 * Light around an icon as moonlight passes over it: a soft halo that swells and fades, and a small
 * four-pointed star that flashes on the top corner as the light reaches it.
 */
private fun Modifier.moonGlint(p: Float) = drawWithContent {
    val strength = sin(p * PI.toFloat())
    val center = Offset(size.width / 2, size.height / 2)
    val halo = size.minDimension * (0.62f + 0.18f * strength)
    drawCircle(
        Brush.radialGradient(listOf(moonlight.copy(alpha = 0.32f * strength), Color.Transparent), center, halo),
        halo, center,
    )
    drawContent()
    val flash = sin(((p - 0.42f) / 0.36f).coerceIn(0f, 1f) * PI.toFloat())
    if (flash > 0f) {
        val at = Offset(size.width * 0.84f, size.height * 0.15f)
        val arm = 15.dp.toPx() * flash
        drawCircle(Brush.radialGradient(listOf(moonlight.copy(alpha = 0.7f * flash), Color.Transparent), at, arm * 1.6f), arm * 1.6f, at)
        rotate(45f * p, at) {
            for (i in 0 until 4) {
                rotate(90f * i, at) {
                    val ray = Path().apply {
                        moveTo(at.x, at.y - arm)
                        lineTo(at.x + arm * 0.1f, at.y)
                        lineTo(at.x - arm * 0.1f, at.y)
                        close()
                    }
                    drawPath(ray, Color.White.copy(alpha = flash))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProgramTile(
    program: Program,
    mode: TileMode,
    arriving: Boolean,
    leaving: Boolean,
    running: Boolean,
    onLaunch: (Rect) -> Unit,
    onMenu: (Rect) -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
    /** The program's screen has just landed back in the icon: catch the light and settle. */
    glint: Boolean = false,
    onIconBounds: (Rect) -> Unit = {},
) {
    val shine = remember { Animatable(1f) }
    LaunchedEffect(glint) {
        if (!glint) return@LaunchedEffect
        shine.snapTo(0f)
        delay(180)
        shine.animateTo(1f, tween(1700, easing = FastOutSlowInEasing))
    }
    val presence = remember { Animatable(if (arriving) 0f else 1f) }
    // The icon's place is only told once it has grown in: a launch or return aimed mid-arrival lands short.
    val placed = remember { arrayOf<LayoutCoordinates?>(null) }
    LaunchedEffect(arriving, leaving) {
        when {
            leaving -> {
                presence.animateTo(0f, tween(320, easing = LunarisMotion.accelerate))
                onGone()
            }
            presence.value < 1f -> {
                presence.animateTo(1f, tween(420, easing = LunarisMotion.overshoot))
                placed[0]?.takeIf { it.isAttached }?.let { onIconBounds(it.boundsInRoot()) }
            }
        }
    }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val iconScale by animateFloatAsState(
        when {
            mode == TileMode.Lifted -> 1.1f
            pressed -> 0.93f
            else -> 1f
        },
        tween(380, easing = LunarisMotion.spring), label = "iconScale",
    )
    val iconLift by animateFloatAsState(
        when {
            mode == TileMode.Lifted -> -6f
            hovered -> -4f
            else -> 0f
        },
        tween(380, easing = LunarisMotion.spring), label = "iconLift",
    )
    val dim by animateFloatAsState(if (mode == TileMode.Dimmed) 1f else 0f, tween(300), label = "dim")
    val bounds = remember { arrayOf(Rect.Zero) }
    val description = stringResource(R.string.launch_program, program.name)

    Column(
        modifier
            .width(TileWidth)
            .graphicsLayer {
                val p = presence.value
                val s = 0.6f + 0.4f * p
                scaleX = s
                scaleY = s
                alpha = p.coerceIn(0f, 1f) * (1f - 0.7f * dim)
            }
            .then(
                // Blur clips to the tile unless unbounded, which would cut off a lifted icon.
                ((1f - presence.value.coerceIn(0f, 1f)) * 6f + dim * 2f).let { radius ->
                    if (radius > 0.05f) Modifier.blur(radius.dp, BlurredEdgeTreatment.Unbounded) else Modifier
                },
            )
            .semantics { contentDescription = description }
            .pointerInput(program.id) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            onMenu(bounds[0])
                        }
                    }
                }
            }
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                hapticFeedbackEnabled = false,
                onLongClick = { onMenu(bounds[0]) },
                onClick = { onLaunch(bounds[0]) },
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .onGloballyPositioned {
                    bounds[0] = it.boundsInRoot()
                    placed[0] = it
                    if (!presence.isRunning && presence.value == 1f) onIconBounds(bounds[0])
                }
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                    translationY = iconLift.dp.toPx()
                    // A program away on its screen or landing back leaves its icon to the overlay.
                    alpha = if (mode == TileMode.Hidden) 0f else 1f
                }
                .then(if (shine.value < 1f) Modifier.moonGlint(shine.value) else Modifier),
        ) {
            ProgramIcon(program, IconSize)
            if (shine.value < 1f) {
                Box(
                    Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(IconSize * 0.29f))
                        .drawBehind {
                            // A wide soft band of moonlight with a bright core, drifting across the face.
                            val p = shine.value
                            val x = -size.width * 1.2f + p * size.width * 3.2f
                            val strength = sin(p * PI.toFloat())
                            drawRect(
                                Brush.linearGradient(
                                    0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.32f * strength), 1f to Color.Transparent,
                                    start = Offset(x, 0f), end = Offset(x + size.width, size.height),
                                ),
                            )
                            val core = x + size.width * 0.5f
                            drawRect(
                                Brush.linearGradient(
                                    0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.55f * strength), 1f to Color.Transparent,
                                    start = Offset(core - size.width * 0.08f, 0f), end = Offset(core + size.width * 0.08f, size.height * 0.16f),
                                ),
                            )
                        },
                )
            }
        }
        Text(
            program.name,
            style = LunarisType.label.copy(
                textAlign = TextAlign.Center,
                shadow = Shadow(Color(0x99000000), Offset(0f, 1f), 8f),
            ),
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val dot by animateFloatAsState(if (running) 1f else 0f, tween(400, easing = LunarisMotion.spring), label = "running")
        Box(
            Modifier
                .size(5.dp)
                .graphicsLayer {
                    scaleX = dot
                    scaleY = dot
                    alpha = dot.coerceIn(0f, 1f)
                }
                .background(Color(0xFFB4C3F5), CircleShape),
        )
    }
}
