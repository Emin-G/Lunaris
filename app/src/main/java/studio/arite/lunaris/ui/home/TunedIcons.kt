package studio.arite.lunaris.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Icons Lunaris draws for programs it has tuned settings for, by tuning id. Drawn in their own colours. */
object TunedIcons {
    fun of(recipe: String?): ImageVector? = when (recipe) {
        "mmd" -> mmd
        "synthv2" -> synthv
        else -> null
    }

    private fun canvas() = ImageVector.Builder(defaultWidth = 48.dp, defaultHeight = 48.dp, viewportWidth = 48f, viewportHeight = 48f)

    private fun ImageVector.Builder.tube(path: String, color: Color, width: Float, alpha: Float = 1f) = addPath(
        pathData = addPathNodes(path),
        stroke = SolidColor(color),
        strokeAlpha = alpha,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )

    private fun ImageVector.Builder.dot(x: Float, y: Float, r: Float, color: Color) = addPath(
        pathData = addPathNodes("M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0Z"),
        fill = SolidColor(color),
    )

    /** A little sparkle in the top corner, for the cute of it. */
    private fun ImageVector.Builder.sparkle() = addPath(
        pathData = addPathNodes("M13 9.5Q13.5 12.5 16.5 13 13.5 13.5 13 16.5 12.5 13.5 9.5 13 12.5 12.5 13 9.5Z"),
        fill = SolidColor(Color.White),
        fillAlpha = 0.9f,
    )

    private val leafShade = Color(0xFF3FAE68)
    private val leaf = Color(0xFF6FD48C)
    private val leafLight = Color(0xFFA9EBB8)
    private val stalkShade = Color(0xFFCDD4E8)

    /** A chubby leek lying on the diagonal, its three round leaves fanning out: MMD's own vegetable. */
    private val mmd: ImageVector = canvas().apply {
        // Leaves: a darker tube with its lit side over it, fanning from where the stalk greens.
        listOf("M25 23L33.5 10.5", "M25.5 23.5L39 14", "M25.5 24L40.5 21.5").forEach { tube(it, leafShade, 6.6f) }
        listOf("M24.4 22.6L32.6 10.4", "M25 23L38.4 13.4", "M25.2 23.4L40 20.6").forEach { tube(it, leaf, 4.2f) }
        // Open ends of the leaves.
        dot(33.5f, 10.5f, 1.5f, leafShade)
        dot(39f, 14f, 1.5f, leafShade)
        dot(40.5f, 21.5f, 1.5f, leafShade)
        // The stalk, white on top and lilac-grey underneath, greening towards the leaves.
        tube("M10.5 38.5Q17.5 32.8 25 23.8", stalkShade, 10f)
        tube("M10 37.6Q17 32 24.4 23", Color.White, 7f)
        tube("M21.8 27.2L25 23.6", leafLight, 7.6f, alpha = 0.9f)
        // A shine along the stalk.
        tube("M12.6 34.8Q16.8 31.2 19.6 28.2", Color.White, 1.6f, alpha = 0.95f)
        tube("M12.6 34.8Q16.8 31.2 19.6 28.2", Color(0xFFE4E9F7), 0.6f)
        // The cut end.
        dot(10.5f, 38.5f, 4.4f, stalkShade)
        dot(10.2f, 38.2f, 3.2f, Color(0xFFF6F8FD))
        sparkle()
    }.build()

    private val noteShade = Color(0xFFB79AF0)
    private val blush = Color(0xFFFFE3F1)

    /** Notes on a piano roll climbing up, and the sung pitch gliding through them into a vibrato. */
    private val synthv: ImageVector = canvas().apply {
        // The notes: a lilac underside with the white top over it, and a soft shine on each.
        tube("M8.5 35.2H17.5M20.5 27.2H28.5M31.5 19.2H39.5", noteShade, 6.4f)
        tube("M8.5 34H17.5M20.5 26H28.5M31.5 18H39.5", Color.White, 6f)
        tube("M10 32.9H14.5M22 24.9H25.5M33 16.9H36.5", blush, 1.4f, alpha = 0.9f)
        // The pitch, over its shadow.
        tube(
            "M7 28.6C11 28.6 15 28.6 17.6 26.4S20.6 20.6 24 20.6 28.4 20.6 30.4 17.6 33 12.6 34.6 12.6" +
                "C35.6 12.6 36.2 13.6 37 13.6S38.4 11.6 39.4 11.6 40.6 12.8 41.4 12.8",
            Color(0xFF7B3FC4), 3.4f, alpha = 0.45f,
        )
        tube(
            "M7 28C11 28 15 28 17.6 25.8S20.6 20 24 20 28.4 20 30.4 17 33 12 34.6 12" +
                "C35.6 12 36.2 13 37 13S38.4 11 39.4 11 40.6 12.2 41.4 12.2",
            Color(0xFFFFD6EA), 2.2f,
        )
        sparkle()
    }.build()
}
