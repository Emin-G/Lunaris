package studio.arite.lunaris.ui.kit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisMotion
import studio.arite.lunaris.ui.theme.LunarisType
import kotlin.math.roundToInt

@Composable
fun LunarisSwitch(checked: Boolean, onChange: (Boolean) -> Unit, label: String, enabled: Boolean = true) {
    val track by animateColorAsState(if (checked) Lunaris.colors.accent else Color(0x29FFFFFF), tween(250), label = "track")
    val knob by animateDpAsState(if (checked) 20.dp else 0.dp, tween(320, easing = LunarisMotion.spring), label = "knob")
    Box(
        Modifier
            .size(width = 52.dp, height = 32.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .background(track, CircleShape)
            .semantics { contentDescription = label }
            .clickable(remember { MutableInteractionSource() }, null, enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(4.dp),
    ) {
        Box(Modifier.offset(x = knob).size(24.dp).shadow(3.dp, CircleShape).background(Color.White, CircleShape))
    }
}

/** A slider that snaps to [step]; [onDone] is called when the finger lifts. */
@Composable
fun LunarisSlider(value: Int, range: IntRange, step: Int, onChange: (Int) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.CenterStart) {
        val density = LocalDensity.current
        val width = constraints.maxWidth.toFloat()
        val thumb = with(density) { 24.dp.toPx() }
        fun valueAt(x: Float): Int {
            val f = ((x - thumb / 2) / (width - thumb)).coerceIn(0f, 1f)
            val raw = range.first + f * (range.last - range.first)
            return ((raw - range.first) / step).roundToInt() * step + range.first
        }
        val fraction by animateFloatAsState(
            (value - range.first).toFloat() / (range.last - range.first), tween(120), label = "fraction",
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .pointerInput(range, step) {
                    detectTapGestures { onChange(valueAt(it.x)); onDone() }
                }
                .pointerInput(range, step) {
                    detectHorizontalDragGestures(onDragEnd = onDone) { change, _ -> onChange(valueAt(change.position.x)) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .background(
                        Brush.horizontalGradient(
                            0f to Lunaris.colors.accent, fraction to Lunaris.colors.accent,
                            fraction to Color(0x29FFFFFF), 1f to Color(0x29FFFFFF),
                        ),
                        CircleShape,
                    ),
            )
            Box(
                Modifier
                    .offset { IntOffset(((width - thumb) * fraction).roundToInt(), 0) }
                    .size(24.dp)
                    .shadow(4.dp, CircleShape)
                    .background(Color.White, CircleShape),
            )
        }
    }
}

class Choice<T>(val value: T, val label: String, val note: String? = null)

/** A chip that opens a list of choices below it; the chosen one is ticked. */
@Composable
fun <T> Dropdown(selected: T, choices: List<Choice<T>>, onSelect: (T) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val flip by animateFloatAsState(if (open) 180f else 0f, tween(250, easing = LunarisMotion.emphasized), label = "flip")
    val current = choices.firstOrNull { it.value == selected }
    Box {
        Row(
            Modifier
                .height(36.dp)
                .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
                .background(if (open || hovered) Color(0x26FFFFFF) else Color(0x14FFFFFF), CircleShape)
                .clickable(source, null, enabled = enabled, role = Role.DropdownList) { open = !open }
                .padding(start = 14.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(current?.label.orEmpty(), style = LunarisType.caption.copy(fontWeight = LunarisType.body.fontWeight, fontSize = LunarisType.body.fontSize * 0.94f), color = Color.White)
            Icon(LunarisIcons.ChevronDown, null, Modifier.size(16.dp).graphicsLayer { rotationZ = flip }, tint = Color.White)
        }
        if (open) {
            val density = LocalDensity.current
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(density) { 44.dp.roundToPx() }),
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                val appear = remember { MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(
                    appear,
                    enter = fadeIn(tween(160)) + scaleIn(tween(240, easing = LunarisMotion.overshoot), 0.95f, TransformOrigin(1f, 0f)),
                ) {
                    Column(
                        Modifier
                            .widthIn(min = 240.dp)
                            .glass(RoundedCornerShape(16.dp), strong = true, elevation = 18.dp)
                            .background(Color(0xF0121A30), RoundedCornerShape(16.dp))
                            .padding(6.dp),
                    ) {
                        choices.forEach { choice ->
                            ChoiceRow(choice, choice.value == selected) {
                                open = false
                                onSelect(choice.value)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(choice: Choice<*>, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .widthIn(min = 228.dp)
            .height(42.dp)
            .background(if (hovered) Color(0x14FFFFFF) else Color.Transparent, RoundedCornerShape(11.dp))
            .clickable(source, null, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            choice.label,
            style = if (selected) LunarisType.bodyStrong.copy(fontSize = LunarisType.body.fontSize * 0.94f) else LunarisType.body.copy(fontSize = LunarisType.body.fontSize * 0.94f),
            color = if (selected) Color.White else Color(0xC7FFFFFF),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f, fill = false).width(8.dp))
        if (choice.note != null) Text(choice.note, style = LunarisType.caption.copy(fontSize = LunarisType.caption.fontSize * 0.92f), color = Lunaris.colors.textTertiary)
        if (selected) Icon(LunarisIcons.Check, null, Modifier.size(16.dp), tint = Lunaris.colors.accentSoft)
    }
}
