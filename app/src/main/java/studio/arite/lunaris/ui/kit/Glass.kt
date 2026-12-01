package studio.arite.lunaris.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisType

/** A frosted panel over the night sky. Strong panels are nearly opaque, for content-heavy windows. */
@Composable
fun Modifier.glass(shape: Shape, strong: Boolean = false, elevation: Dp = 24.dp): Modifier {
    val colors = Lunaris.colors
    return this
        .shadow(elevation, shape, ambientColor = Color.Black, spotColor = Color.Black)
        .background(if (strong) colors.glassStrong else colors.glass, shape)
        .border(1.dp, colors.glassBorder, shape)
}

enum class ButtonStyle { Primary, Ghost, Danger, DangerSoft }

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.Ghost,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    small: Boolean = false,
) {
    val colors = Lunaris.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(180), label = "press")
    val (base, content) = when (style) {
        ButtonStyle.Primary -> colors.primary to colors.onPrimary
        ButtonStyle.Ghost -> Color(0x14FFFFFF) to colors.text
        ButtonStyle.Danger -> colors.danger to Color.White
        ButtonStyle.DangerSoft -> colors.dangerSoft to colors.dangerText
    }
    val background by animateColorAsState(
        when {
            hovered && style == ButtonStyle.Ghost -> Color(0x24FFFFFF)
            hovered && style == ButtonStyle.Primary -> Color.White
            else -> base
        },
        tween(200),
        label = "background",
    )
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.32f
            }
            .height(if (small) 38.dp else 46.dp)
            .background(background, shape)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (small) 16.dp else 22.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = content)
        Text(text, style = if (small) LunarisType.caption.copy(fontWeight = LunarisType.bodyStrong.fontWeight) else LunarisType.bodyStrong, color = content)
    }
}
