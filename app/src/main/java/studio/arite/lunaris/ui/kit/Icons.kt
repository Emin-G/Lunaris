package studio.arite.lunaris.ui.kit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons on a 24-unit grid, drawn the same way as the rest of the launcher. */
object LunarisIcons {
    val Plus = line("M12 5v14M5 12h14")
    val Sliders = line("M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4")
    val Play = line("M8 5.5v13l10-6.5z")
    val Trash = line("M4 7h16M9 7V5h6v2M6.5 7l1 12h9l1-12")
    val Close = line("M6 6l12 12M18 6L6 18")
    val Check = line("M5 12.5l4.5 4.5L19 7")
    val Folder = line("M3 7.5A1.5 1.5 0 0 1 4.5 6H9l2 2h8.5A1.5 1.5 0 0 1 21 9.5v8a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 17.5z")
    val ChevronDown = line("M6 9l6 6 6-6")
    val ChevronRight = line("M9 6l6 6-6 6")
    val Home = line("M4 11l8-6 8 6M6 9.5V19h12V9.5")
    val Keyboard = line("M3 7h18v10H3zM7 10.5h.01M11 10.5h.01M15 10.5h.01M7 14h10")
    val Display = line("M3 5h18v11H3zM8 20h8M12 16v4")
    val Cube = line("M12 3l8 4.5v9L12 21l-8-4.5v-9zM12 12l8-4.5M12 12v9M12 12L4 7.5")
    val Info = line("M12 8h.01M11 12h1v5h1M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z")
    val Search = line("M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4")
    val Refresh = line("M20 12a8 8 0 1 1-2.3-5.6M20 4v4.5h-4.5")
    val Download = line("M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19h14")
    val Recipe = line("M7 3h7l4 4v14H7zM14 3v4h4M10 13l2 2 3-4")
    val Drive = line("M4 7h16v10H4zM8 14h.01")
    val Back = line("M15 6l-6 6 6 6")
    val Globe = line("M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3.5 9h17M3.5 15h17M12 3c-2.5 2.6-3.5 5.6-3.5 9s1 6.4 3.5 9M12 3c2.5 2.6 3.5 5.6 3.5 9s-1 6.4-3.5 9")
    val Tiles = line("M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z")

    private fun line(path: String): ImageVector = ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(path),
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}
