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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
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
import studio.arite.lunaris.R
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.ui.theme.LunarisMotion
import studio.arite.lunaris.ui.theme.LunarisType

enum class TileMode { Normal, Dimmed, Lifted, Hidden }

val TileWidth = 132.dp
val IconSize = 104.dp

/** The rounded-square program icon: the program's palette with its monogram until real icons exist. */
@Composable
fun ProgramIcon(program: Program, size: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * 0.29f)
    Box(
        modifier
            .size(size)
            .shadow(size * 0.14f, shape, ambientColor = Color(0xFF02040E), spotColor = Color(0xFF02040E))
            .background(Brush.linearGradient(listOf(program.palette.light, program.palette.dark)), shape)
            .background(Brush.verticalGradient(0f to Color(0x38FFFFFF), 0.46f to Color.Transparent), shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProgramTile(
    program: Program,
    mode: TileMode,
    arriving: Boolean,
    leaving: Boolean,
    onLaunch: (Rect) -> Unit,
    onMenu: (Rect) -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presence = remember { Animatable(if (arriving) 0f else 1f) }
    LaunchedEffect(arriving, leaving) {
        when {
            leaving -> {
                presence.animateTo(0f, tween(320, easing = LunarisMotion.accelerate))
                onGone()
            }
            presence.value < 1f -> presence.animateTo(1f, tween(420, easing = LunarisMotion.overshoot))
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
                alpha = when (mode) {
                    TileMode.Hidden -> 0f
                    else -> p.coerceIn(0f, 1f) * (1f - 0.7f * dim)
                }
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
        ProgramIcon(
            program, IconSize,
            Modifier
                .onGloballyPositioned { bounds[0] = it.boundsInRoot() }
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                    translationY = iconLift.dp.toPx()
                },
        )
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
    }
}
