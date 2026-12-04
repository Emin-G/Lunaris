package studio.arite.lunaris.ui.kit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisMotion
import studio.arite.lunaris.ui.theme.LunarisType

/**
 * A large window over the home screen with a navigation column on the left, as used by
 * Add and Settings. Tapping outside closes it, unless [outsideCloses] is off.
 */
@Composable
fun BoxScope.LunarisModal(
    visible: Boolean, onDismiss: () -> Unit, outsideCloses: Boolean = true, content: @Composable RowScope.() -> Unit,
) {
    AnimatedVisibility(visible, enter = fadeIn(tween(300)), exit = fadeOut(tween(260))) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Lunaris.colors.scrim)
                .clickable(remember { MutableInteractionSource() }, null) { if (outsideCloses) onDismiss() },
        )
    }
    AnimatedVisibility(
        visible,
        modifier = Modifier.align(Alignment.Center),
        enter = fadeIn(tween(260)) +
            scaleIn(tween(440, easing = LunarisMotion.emphasized), initialScale = 0.975f) +
            slideInVertically(tween(440, easing = LunarisMotion.emphasized)) { it / 40 },
        exit = fadeOut(tween(220)) +
            scaleOut(tween(260), targetScale = 0.975f) +
            slideOutVertically(tween(260)) { it / 40 },
    ) {
        val shape = RoundedCornerShape(30.dp)
        Row(
            Modifier
                .widthIn(max = 1040.dp)
                .fillMaxWidth(0.82f)
                .fillMaxHeight(0.84f)
                .glass(shape, strong = true)
                .clickable(remember { MutableInteractionSource() }, null) {},
            content = content,
        )
    }
}

/** The modal's left column. */
@Composable
fun ModalNav(title: @Composable ColumnScope.() -> Unit, items: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .width(256.dp)
            .fillMaxHeight()
            .background(Color(0x05FFFFFF))
            .padding(horizontal = 14.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        title()
        items()
    }
    Box(Modifier.width(1.dp).fillMaxHeight().background(Color(0x12FFFFFF)))
}

@Composable
fun ModalNavTitle(text: String) {
    Text(text, Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 20.dp), style = LunarisType.title.copy(fontSize = 22.sp), color = Color.White)
}

@Composable
fun NavItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true, badge: String? = null) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val colors = Lunaris.colors
    val background = when {
        selected -> colors.selection
        hovered && enabled -> Color(0x0DFFFFFF)
        else -> Color.Transparent
    }
    val content = if (selected) Color.White else Color(0xB3FFFFFF)
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(background, RoundedCornerShape(14.dp))
            .clickable(source, null, enabled = enabled, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (enabled) 1f else 0.45f
        Icon(icon, null, Modifier.size(19.dp), tint = content.copy(alpha = content.alpha * alpha))
        Text(label, Modifier.weight(1f), style = LunarisType.body, color = content.copy(alpha = content.alpha * alpha))
        if (badge != null) Badge(badge)
    }
}

@Composable
fun Badge(text: String, color: Color = Color(0xA8FFFFFF), background: Color = Color(0x14FFFFFF)) {
    Text(
        text,
        Modifier.background(background, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
        style = TextStyle(fontSize = 11.sp, fontWeight = LunarisType.bodyStrong.fontWeight),
        color = color,
    )
}

@Composable
fun ColumnScope.ModalPane(
    header: @Composable RowScope.() -> Unit,
    onClose: () -> Unit,
    footer: (@Composable RowScope.() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 30.dp, end = 26.dp, top = 26.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = header)
        CloseButton(onClose)
    }
    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 30.dp), content = body)
    if (footer != null) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x0FFFFFFF)))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 30.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            content = footer,
        )
    }
}

@Composable
fun CloseButton(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .size(40.dp)
            .background(if (hovered) Color(0x24FFFFFF) else Color(0x12FFFFFF), CircleShape)
            .clickable(source, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(LunarisIcons.Close, null, Modifier.size(18.dp), tint = Color.White)
    }
}

/** A rounded group of rows on a modal page. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(Color(0x0AFFFFFF), shape)
            .border(1.dp, Color(0x12FFFFFF), shape),
        content = content,
    )
}

@Composable
fun CardRow(title: String, subtitle: String? = null, divider: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    if (divider) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x0FFFFFFF)))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = LunarisType.body, color = Color.White)
            if (subtitle != null) Text(subtitle, style = LunarisType.caption, color = Lunaris.colors.textTertiary)
        }
        trailing?.invoke()
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 4.dp, end = 4.dp, top = 22.dp, bottom = 10.dp), style = LunarisType.caption.copy(fontWeight = LunarisType.bodyStrong.fontWeight), color = Color(0x8CFFFFFF))
}

@Composable
fun TextInput(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "") {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(Color(0x0DFFFFFF), shape)
            .border(1.dp, if (focused) Lunaris.colors.accentSoft else Color(0x21FFFFFF), shape),
        singleLine = true,
        textStyle = LunarisType.body.copy(color = Color.White),
        cursorBrush = SolidColor(Lunaris.colors.accentSoft),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        interactionSource = source,
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, style = LunarisType.body, color = Lunaris.colors.textTertiary)
                inner()
            }
        },
    )
}

@Composable
fun Spinner(size: Dp = 64.dp, color: Color = Lunaris.colors.accentSoft) {
    val angle by rememberInfiniteTransition(label = "spinner").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle",
    )
    Canvas(Modifier.size(size)) {
        val stroke = 3.dp.toPx()
        val inset = stroke / 2
        val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
        drawCircle(Color(0x1AFFFFFF), this.size.minDimension / 2 - inset, style = Stroke(stroke))
        rotate(angle) {
            drawArc(color, -90f, 90f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}
