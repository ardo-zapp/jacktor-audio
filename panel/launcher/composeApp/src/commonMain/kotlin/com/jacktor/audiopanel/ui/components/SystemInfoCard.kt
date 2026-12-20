package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.ConnectionMode
import com.jacktor.audiopanel.model.SerialBridgeStatus
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@Composable
fun SystemInfoCard(
    serialBridgeStatus: SerialBridgeStatus?,
    bridgeOnline: Boolean,
    panelIp: String?,
    apiBaseUrl: String,
    connectionMode: ConnectionMode?,
    statusMsg: String,
    platformName: String,
    isPowerOn: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(IndustrialSurface, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text("SYSTEM & LINK INFO", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
        InfoRow("Platform", platformName, IndustrialPrimary)
        InfoRow("API Endpoint", apiBaseUrl, IndustrialTertiary)
        InfoRow("Connection", if (connectionMode?.label == statusMsg) statusMsg else "${connectionMode?.label ?: "OFFLINE"} ($statusMsg)", if (connectionMode != null) IndustrialTertiary else IndustrialSecondary)
        InfoRow("Panel LAN IP", panelIp ?: "--", Color.White)
        InfoRow("UART Baud", "${serialBridgeStatus?.baud ?: AppConfig.DEFAULT_UART_BAUD} bps", IndustrialPrimary)
        InfoRow("TTY Port", serialBridgeStatus?.hwPort ?: AppConfig.DEFAULT_TTY_PORT, Color(0xFFD1D5DB))
        val bridgeLabel = when {
            bridgeOnline && serialBridgeStatus?.isRunning == true && serialBridgeStatus.pid > 0 -> "RUNNING (PID ${serialBridgeStatus.pid})"
            bridgeOnline -> "RUNNING"
            serialBridgeStatus == null -> "--"
            else -> "STOPPED"
        }
        InfoRow("Serial Bridge", bridgeLabel, if (bridgeOnline) IndustrialTertiary else IndustrialSecondary)
        InfoRow("Amplifier State", if (isPowerOn) "RUNNING" else "STANDBY", if (isPowerOn) IndustrialTertiary else Color(0xFF9CA3AF))
    }
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0D0F12), RoundedCornerShape(5.dp))
            .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(5.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color(0xFF9CA3AF), fontFamily = JetBrainsMono, fontSize = 10.sp)
        Text(value, color = valueColor, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
