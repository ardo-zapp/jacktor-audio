package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeviceThermostat
import androidx.compose.material.icons.filled.Power
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.model.RealtimeTelemetry
import com.jacktor.audiopanel.ui.theme.*
import com.jacktor.audiopanel.utils.formatDecimal

@Composable
fun AmplifierReadings(data: RealtimeTelemetry?, stereoTemp: Float?, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Reading(Icons.Default.Bolt, "SMPS 65V (CH0)", data?.vSmps, "V")
        Reading(Icons.Default.Power, "STANDBY", data?.vStby, "V")
        Reading(Icons.Default.DeviceThermostat, "STEREO", stereoTemp ?: data?.heatAb, "°C")
    }
}

@Composable
private fun RowScope.Reading(icon: ImageVector, label: String, value: Float?, unit: String) {
    val shape = RoundedCornerShape(8.dp)
    val number = value?.takeIf { it.isFinite() && it > -50f }?.let { formatDecimal(it, 1) } ?: "--"
    Row(
        Modifier.weight(1f).background(IndustrialSurface, shape)
            .border(1.dp, IndustrialSurfaceVariant, shape).padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = IndustrialPrimary)
        Column {
            Text(label, color = IndustrialTextSecondary, fontFamily = JetBrainsMono, fontSize = 10.sp, maxLines = 1)
            Text("$number $unit", color = IndustrialTextPrimary, fontFamily = JetBrainsMono, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
