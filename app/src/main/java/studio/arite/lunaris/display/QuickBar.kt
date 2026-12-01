package studio.arite.lunaris.display

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.arite.lunaris.R
import studio.arite.lunaris.ui.kit.LunarisIcons
import studio.arite.lunaris.ui.kit.glass
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisMotion
import studio.arite.lunaris.ui.theme.LunarisType

/** The handle at the top of a running program, and the bar it opens: back home, keyboard, quit. */
@Composable
fun QuickBar(open: Boolean, onToggle: () -> Unit, onHome: () -> Unit, onKeyboard: () -> Unit, onQuit: () -> Unit) {
    val menu = stringResource(R.string.quick_menu)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val source = remember { MutableInteractionSource() }
        val hovered by source.collectIsHoveredAsState()
        val pill by animateDpAsState(if (hovered || open) 72.dp else 56.dp, tween(250, easing = LunarisMotion.spring), label = "pill")
        Box(
            Modifier
                .size(width = 110.dp, height = 30.dp)
                .semantics { contentDescription = menu }
                .clickable(source, null, role = Role.Button, onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.width(pill).height(5.dp).background(Color(if (hovered || open) 0xB3FFFFFF else 0x73FFFFFF), CircleShape))
        }
        AnimatedVisibility(
            open,
            enter = fadeIn(tween(220)) + slideInVertically(tween(380, easing = LunarisMotion.overshoot)) { -it / 3 } +
                scaleIn(tween(380, easing = LunarisMotion.overshoot), initialScale = 0.94f),
            exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { -it / 4 } + scaleOut(tween(200), targetScale = 0.96f),
        ) {
            Row(
                Modifier
                    .padding(top = 4.dp, bottom = 12.dp, start = 12.dp, end = 12.dp)
                    .glass(RoundedCornerShape(24.dp), strong = true)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QuickButton(LunarisIcons.Home, stringResource(R.string.quick_home), Color.White, onHome)
                QuickButton(LunarisIcons.Keyboard, stringResource(R.string.quick_keyboard), Color.White, onKeyboard)
                QuickButton(LunarisIcons.Close, stringResource(R.string.quick_quit), Color(0xFFFDA4AF), onQuit)
            }
        }
    }
}

@Composable
private fun QuickButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Column(
        Modifier
            .size(width = 120.dp, height = 56.dp)
            .background(if (hovered) Lunaris.colors.hover else Color.Transparent, RoundedCornerShape(17.dp))
            .clickable(source, null, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = color)
        Text(label, style = LunarisType.caption.copy(fontSize = 12.sp, fontWeight = LunarisType.body.fontWeight), color = color)
    }
}
