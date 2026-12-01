package studio.arite.lunaris.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import studio.arite.lunaris.ui.theme.Sky
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private class Mote(
    val x: Float, val y: Float, val radius: Float, val alpha: Float, val period: Float, val phase: Float,
    val dx: Float, val dy: Float, val twinkle: Float, val tint: Color,
)

private fun motes(count: Int): List<Mote> {
    val random = Random(20261201)
    return List(count) { i ->
        val layer = i % 3
        val period = when (layer) { 0 -> 46f + random.nextFloat() * 24f; 1 -> 34f + random.nextFloat() * 16f; else -> 24f + random.nextFloat() * 12f }
        val angle = random.nextFloat() * 2 * PI.toFloat()
        val distance = (layer + 1) * (50f + random.nextFloat() * 40f)
        val tint = random.nextFloat()
        Mote(
            x = random.nextFloat(), y = random.nextFloat(),
            radius = when (layer) { 0 -> 0.5f + random.nextFloat() * 0.3f; 1 -> 0.8f + random.nextFloat() * 0.4f; else -> 1.2f + random.nextFloat() * 0.6f },
            alpha = when (layer) { 0 -> 0.35f + random.nextFloat() * 0.25f; 1 -> 0.45f + random.nextFloat() * 0.3f; else -> 0.5f + random.nextFloat() * 0.3f },
            period = period, phase = random.nextFloat() * period,
            dx = cos(angle) * distance, dy = sin(angle) * distance - 20f,
            twinkle = if (random.nextFloat() < 0.4f) 2.5f + random.nextFloat() * 5f else 0f,
            tint = when { tint < 0.14f -> Color(0xFFC7D2FE); tint < 0.2f -> Color(0xFFBAE6FD); else -> Color.White },
        )
    }
}

/** The launcher's sky: a slow wash of nebulae with star dust drifting through it. */
@Composable
fun SpaceBackground(sky: Sky, modifier: Modifier = Modifier) {
    val motes = remember { motes(96) }
    val seconds by produceState(0f) {
        var start = -1L
        while (true) {
            withFrameNanos { now ->
                if (start < 0) start = now
                value = (now - start) / 1_000_000_000f
            }
        }
    }
    val top by animateColorAsState(sky.top, tween(1400), label = "top")
    val middle by animateColorAsState(sky.middle, tween(1400), label = "middle")
    val bottom by animateColorAsState(sky.bottom, tween(1400), label = "bottom")
    val glow by animateColorAsState(sky.glow, tween(1400), label = "glow")
    val nebula0 by animateColorAsState(sky.nebulae[0], tween(1400), label = "nebula0")
    val nebula1 by animateColorAsState(sky.nebulae[1], tween(1400), label = "nebula1")
    val nebula2 by animateColorAsState(sky.nebulae[2], tween(1400), label = "nebula2")
    val dp = LocalDensity.current.density

    Canvas(modifier) {
        val t = seconds
        drawRect(Brush.verticalGradient(0f to top, 0.55f to middle, 1f to bottom))
        nebula(nebula0, Offset(size.width * 0.12f, size.height * 0.08f), 560f * dp, t, 40f, 200f * dp, 90f * dp)
        nebula(nebula1, Offset(size.width * 0.95f, size.height * 0.62f), 460f * dp, t, 48f, -160f * dp, -50f * dp)
        nebula(nebula2, Offset(size.width * 0.5f, size.height * 1.02f), 520f * dp, t, 44f, -140f * dp, -70f * dp)
        drawRect(Brush.radialGradient(listOf(glow, Color.Transparent), Offset(size.width * 0.88f, 0f), size.width * 0.6f))

        motes.forEach { m ->
            val progress = ((t + m.phase) % m.period) / m.period
            val fade = when {
                progress < 0.12f -> progress / 0.12f
                progress > 0.88f -> (1f - progress) / 0.12f
                else -> 1f
            }
            val twinkle = if (m.twinkle > 0) 0.6f + 0.4f * sin(t * 2 * PI.toFloat() / m.twinkle + m.phase) else 1f
            val alpha = (m.alpha * fade * twinkle).coerceIn(0f, 1f)
            val center = Offset(m.x * size.width + m.dx * dp * progress, m.y * size.height + m.dy * dp * progress)
            val halo = m.radius * dp * 4f
            drawCircle(Brush.radialGradient(listOf(m.tint.copy(alpha = alpha * 0.3f), Color.Transparent), center, halo), halo, center)
            drawCircle(m.tint.copy(alpha = alpha), m.radius * dp, center)
        }

        shootingStar(t, dp)
        drawRect(Brush.radialGradient(
            0.55f to Color.Transparent, 1f to Color(0x8C000000),
            center = Offset(size.width / 2, size.height * 0.4f), radius = size.maxDimension * 0.75f,
        ))
    }
}

private fun DrawScope.nebula(color: Color, anchor: Offset, radius: Float, t: Float, period: Float, dx: Float, dy: Float) {
    val swing = (1 - cos(t * 2 * PI.toFloat() / (period * 2))) / 2
    val center = anchor + Offset(dx * swing, dy * swing)
    drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center, radius), radius, center, blendMode = BlendMode.Screen)
}

private fun DrawScope.shootingStar(t: Float, dp: Float) {
    val cycle = 17f
    val progress = ((t + 13f) % cycle) / cycle
    if (progress < 0.94f) return
    val p = (progress - 0.94f) / 0.06f
    val start = Offset(size.width * 0.78f, size.height * 0.1f)
    val head = start + Offset(-520f * dp * p, 190f * dp * p)
    val tail = head + Offset(120f * dp, -44f * dp)
    val alpha = if (p < 0.15f) p / 0.15f * 0.85f else 0.85f * (1 - p)
    drawLine(
        Brush.linearGradient(listOf(Color.White.copy(alpha = alpha), Color.Transparent), head, tail),
        head, tail, strokeWidth = 1.2f * dp, cap = StrokeCap.Round,
    )
}
