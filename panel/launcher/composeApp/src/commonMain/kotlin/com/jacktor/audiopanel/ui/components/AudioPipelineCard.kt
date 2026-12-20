package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.model.AudioDacStatus
import com.jacktor.audiopanel.model.BluetoothTelemetry
import com.jacktor.audiopanel.model.RealtimeTelemetry
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@Composable
fun AudioPipelineCard(
    dacStatus: AudioDacStatus?,
    btTelemetry: BluetoothTelemetry?,
    realtimeData: RealtimeTelemetry,
    channelMode: Int,
    modifier: Modifier = Modifier
) {
    val hasSignal = realtimeData.vuL > 2 || realtimeData.vuR > 2
    val isClipping = realtimeData.clipping
    val isBtConnected = (btTelemetry?.sppConnected == true) ||
        (realtimeData.btStatus?.contains("connect", ignoreCase = true) == true) ||
        (btTelemetry?.status?.contains("connect", ignoreCase = true) == true)

    val signalLabel = when {
        isClipping -> "CLIPPING"
        hasSignal -> "SIGNAL ACTIVE"
        else -> "SILENT"
    }
    val signalColor = when {
        isClipping -> IndustrialError
        hasSignal -> IndustrialTertiary
        else -> Color(0xFF9CA3AF)
    }

    val sourceValue: String
    val sourceDetail: String
    val formatValue: String

    when {
        dacStatus?.isActive == true -> {
            sourceValue = "PANEL ALSA"
            sourceDetail = dacStatus.name.ifBlank { "ALSA Direct" }
            val parts = listOf(dacStatus.freq, dacStatus.bitDepth)
                .filter { it.isNotBlank() && it != "--" && it != "N/A" }
            formatValue = if (parts.isNotEmpty()) parts.joinToString(" / ") else dacStatus.format.ifBlank { "ALSA Direct" }
        }
        isBtConnected -> {
            sourceValue = "BLUETOOTH"
            sourceDetail = "Qualcomm QCC5125"
            formatValue = btTelemetry?.codec?.takeIf { it.isNotBlank() && it != "--" } ?: "QCC5125"
        }
        hasSignal -> {
            sourceValue = "AUX / EXTERNAL"
            sourceDetail = "Direct Line-In"
            formatValue = "ANALOG INPUT"
        }
        else -> {
            sourceValue = "IDLE"
            sourceDetail = "No Active Audio"
            formatValue = "--"
        }
    }

    val channelValue = when (channelMode) {
        1 -> "LEFT (L)"
        2 -> "RIGHT (R)"
        3 -> "MONO (L+R)"
        else -> "STEREO (L/R)"
    }
    val analyzerValue = "${(realtimeData.mode ?: "fft").uppercase()} • ${realtimeData.bandsLen}B"

    Column(
        modifier = modifier
            .background(IndustrialSurface, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = IndustrialPrimary, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "AUDIO PIPELINE & SIGNAL",
                    style = MaterialTheme.typography.titleSmall,
                    color = IndustrialPrimary,
                    fontFamily = JetBrainsMono,
                    fontSize = 11.sp
                )
            }
            Box(
                modifier = Modifier
                    .background(signalColor.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                    .border(1.dp, signalColor.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(signalLabel, color = signalColor, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 9.5.sp)
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PipelineCell("SOURCE", sourceValue, sourceDetail, if (sourceValue == "IDLE") Color(0xFF9CA3AF) else IndustrialPrimary, Modifier.weight(1f))
            PipelineCell("FORMAT", formatValue, null, if (formatValue == "--") Color(0xFF9CA3AF) else IndustrialTertiary, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PipelineCell("CHANNEL", channelValue, null, IndustrialSecondary, Modifier.weight(1f))
            PipelineCell("ANALYZER", analyzerValue, null, Color.White, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PipelineCell(label: String, value: String, detail: String?, valueColor: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color(0xFF0D0F12), RoundedCornerShape(5.dp))
            .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(5.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(label, color = Color(0xFF6B7280), fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 9.5.sp, maxLines = 1)
        Text(value, color = valueColor, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrBlank()) {
            Text(detail, color = Color(0xFF9CA3AF), fontFamily = JetBrainsMono, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
