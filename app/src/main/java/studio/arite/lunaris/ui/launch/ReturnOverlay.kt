package studio.arite.lunaris.ui.launch

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import studio.arite.lunaris.programs.Program
import kotlin.math.roundToInt

/** Quick to leave, long and soft to arrive, like a card settling into place. */
private val settle = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
private val gather = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private const val TRAVEL_MS = 780
private const val FADE_MS = 260

/**
 * A program's last frame going back into its icon after it is quit: it first gathers into an
 * icon-shaped square, then flies home, taking on the icon's look so that it lands as the icon.
 */
@Composable
fun ReturnOverlay(frame: Bitmap, icon: Rect, program: Program, slowdown: Float, onLanded: () -> Unit, onDone: () -> Unit) {
    val image = remember(frame) { frame.asImageBitmap() }
    val travel = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        travel.animateTo(1f, tween((TRAVEL_MS * slowdown).toInt(), easing = androidx.compose.animation.core.LinearEasing))
        onLanded()
        fade.animateTo(0f, tween((FADE_MS * slowdown).toInt()))
        onDone()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val p = travel.value
        // Squaring up happens in the first third; shrinking towards the icon spans the whole way.
        val square = gather.transform((p / 0.34f).coerceIn(0f, 1f))
        val shrink = settle.transform(p)
        val h = height + (icon.height - height) * shrink
        val wide = width + (icon.width - width) * shrink
        val w = wide + (h - wide) * square
        val center = Offset(width / 2, height / 2) + (icon.center - Offset(width / 2, height / 2)) * shrink
        val corner = minOf(w, h) * 0.29f * square
        val tint = ((p - 0.62f) / 0.33f).coerceIn(0f, 1f)
        // The picture melts away as soon as it starts to shrink; the icon arrives sharp.
        val blur = 22f * density.density * gather.transform((p / 0.3f).coerceIn(0f, 1f)) * (1f - tint)
        with(density) {
            Box(
                Modifier
                    .offset { IntOffset((center.x - w / 2).roundToInt(), (center.y - h / 2).roundToInt()) }
                    .size(w.toDp(), h.toDp())
                    .graphicsLayer {
                        alpha = fade.value
                        shape = RoundedCornerShape(corner)
                        clip = true
                        shadowElevation = (30f - 15f * shrink) * density.density
                        renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Clamp) else null
                    },
            ) {
                // Cropped, not squeezed, as the frame turns square.
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                // The icon itself fades in on top, so landing on the real one is seamless.
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = tint }
                        .background(Brush.linearGradient(listOf(program.palette.light, program.palette.dark)))
                        .background(Brush.verticalGradient(0f to Color(0x38FFFFFF), 0.46f to Color.Transparent)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        program.monogram,
                        style = TextStyle(
                            fontSize = (minOf(w, h) * 0.42f).toSp(),
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            shadow = Shadow(Color(0x40000000), Offset(0f, 4f), 8f),
                        ),
                    )
                }
            }
        }
    }
}
