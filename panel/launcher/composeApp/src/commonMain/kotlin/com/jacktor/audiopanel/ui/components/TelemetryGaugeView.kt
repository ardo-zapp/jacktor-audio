package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.model.RealtimeTelemetry
import com.jacktor.audiopanel.model.SlowTelemetry
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import com.jacktor.audiopanel.utils.formatDecimal

@Composable
fun TelemetryGaugeView(
    slowData: SlowTelemetry,
    realtimeData: RealtimeTelemetry,
    isAmpAlive: Boolean,
    modifier: Modifier = Modifier
) {
    val smpsV = realtimeData.vSmps ?: slowData.smps?.v ?: Float.NaN
    val vStby = realtimeData.vStby ?: slowData.vStby
    val vVdd = slowData.vVdd
    val vEsp = slowData.vEsp
    val stereoTemp = slowData.heatAb ?: slowData.thermal?.classAb?.temp ?: slowData.heatC ?: Float.NaN
    val subTemp = slowData.heatD ?: slowData.thermal?.classD?.temp ?: Float.NaN
    val smpsTemp = slowData.heatSmps ?: slowData.thermal?.smps?.temp ?: Float.NaN

    Column(
        modifier = modifier
            .background(IndustrialSurface, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = if (isAmpAlive) "AMPLIFIER TELEMETRY (ONLINE)" else "AMPLIFIER TELEMETRY (OFFLINE)",
            color = if (isAmpAlive) IndustrialPrimary else IndustrialError,
            fontFamily = JetBrainsMono,
            fontWeight = FontWeight.Bold,
            fontSize = 11.5.sp
        )

        GaugeRow("SMPS 65V (CH0)", smpsV, "V", 0f, 90f, IndustrialPrimary)
        GaugeRow("STANDBY (CH1)", vStby, "V", 0f, 15f, IndustrialSecondary)
        GaugeRow("LOGIC 3.3V (CH2)", vVdd, "V", 0f, 5f, IndustrialTertiary)
        GaugeRow("SYSTEM 5.0V (CH3)", vEsp, "V", 0f, 6f, IndustrialTertiary)
        GaugeRow("TEMPERATURE (STEREO)", stereoTemp, "C", 0f, 100f, if (stereoTemp > 75f) IndustrialError else IndustrialSecondary)
        GaugeRow("SUBWOOFER TEMP", subTemp, "C", 0f, 100f, if (subTemp > 75f) IndustrialError else IndustrialPrimary)
        GaugeRow("SMPS TEMP", smpsTemp, "C", 0f, 100f, if (smpsTemp > 75f) IndustrialError else IndustrialPrimary)
    }
}

@Composable
private fun GaugeRow(label: String, value: Float, unit: String, min: Float, max: Float, color: Color) {
    val valid = value.isFinite() && value > -50f
    val progress = if (valid) ((value - min) / (max - min)).coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color(0xFF9CA3AF), fontFamily = JetBrainsMono, fontSize = 10.sp)
            Text(
                text = if (valid) "${formatDecimal(value, 1)} $unit" else "-- $unit",
                color = if (valid) color else Color(0xFF6B7280),
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth(),
            color = color,
            trackColor = Color(0xFF1F2630)
        )
    }
}
