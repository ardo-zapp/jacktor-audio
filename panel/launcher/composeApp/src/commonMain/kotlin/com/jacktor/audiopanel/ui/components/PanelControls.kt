package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.ui.theme.*

@Composable
fun LinkBadge(label: String, icon: ImageVector, online: Boolean, compact: Boolean, reconnect: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.height(30.dp).clip(shape).background(if (online) IndustrialTertiary else PowerOff)
            .semantics { stateDescription = if (online) "Online" else "Offline" }
            .then(if (reconnect != null) Modifier.clickable(onClickLabel = "Reconnect", onClick = reconnect) else Modifier)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, if (compact) label else null, Modifier.size(17.dp), tint = Color.Black)
        if (!compact) Text(if (online) label else "NO $label", color = Color.Black, fontFamily = JetBrainsMono, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun PanelButton(
    label: String, icon: ImageVector, active: Boolean = false, modifier: Modifier = Modifier,
    compact: Boolean = false, enabled: Boolean = true, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(4.dp)
    val color = if (enabled) IndustrialPrimary else IndustrialTextPrimary.copy(alpha = 0.38f)
    Row(
        modifier.height(30.dp).clip(shape)
            .background(if (active && enabled) SelectedSurface else Color.Transparent)
            .border(1.dp, if (active && enabled) color else IndustrialSurfaceVariant, shape)
            .semantics { selected = active }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
    ) {
        Icon(icon, if (compact) label else null, Modifier.size(16.dp), tint = color)
        if (!compact) Text(label, modifier = Modifier.basicMarquee(), color = color, fontFamily = JetBrainsMono, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
