package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.model.SetupTerminalState
import com.jacktor.audiopanel.model.TerminalLogColor
import com.jacktor.audiopanel.ui.theme.IndustrialBackground
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import kotlinx.coroutines.delay

@Composable
fun SetupTerminalFragment(
    state: SetupTerminalState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val sessionKey = state.logs.firstOrNull()?.id ?: 0L
    var autoCloseCancelled by remember(sessionKey) { mutableStateOf(false) }
    var countdownSec by remember(sessionKey) { mutableIntStateOf(8) }
    val isDragged by listState.interactionSource.collectIsDraggedAsState()

    val isAtBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount == 0 || lastVisible >= layout.totalItemsCount - 2
        }
    }

    LaunchedEffect(isDragged, listState.isScrollInProgress, isAtBottom) {
        if (isDragged || listState.isScrollInProgress || (state.logs.size > 4 && !isAtBottom)) {
            autoCloseCancelled = true
        }
    }

    LaunchedEffect(state.logs.size, state.logs.lastOrNull()?.id) {
        if (state.logs.isNotEmpty() && isAtBottom && !isDragged && !listState.isScrollInProgress) {
            listState.scrollToItem(state.logs.lastIndex)
        }
    }

    LaunchedEffect(state.overallStatus, state.reportReceived, autoCloseCancelled) {
        if (state.overallStatus == "PASS" && state.reportReceived && !autoCloseCancelled) {
            countdownSec = 8
            while (countdownSec > 0 && !autoCloseCancelled) {
                delay(1000L)
                if (!autoCloseCancelled) countdownSec--
            }
            if (!autoCloseCancelled && state.overallStatus == "PASS") {
                onDismiss()
            }
        }
    }

    val totalSteps = state.totalSteps.coerceAtLeast(1)
    val progress = when (state.overallStatus) {
        "PASS" -> 1f
        else -> (state.currentStep.toFloat() / totalSteps).coerceIn(0f, 1f)
    }
    val accent = when (state.overallStatus) {
        "PASS" -> IndustrialTertiary
        "FAIL" -> IndustrialError
        "WARN" -> IndustrialSecondary
        else -> IndustrialPrimary
    }
    val rssiDisplay = state.btRssiLabel ?: state.btRssiDbm?.let { "$it dBm" }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(IndustrialBackground)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "BOOT SELF-TEST (${state.currentStep}/$totalSteps) [${state.overallStatus}]",
                    color = accent,
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                if (rssiDisplay != null || state.smpsV != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        state.smpsV?.let {
                            Text(
                                "SMPS: ${"%.1f".format(it)} V",
                                color = Color(0xFF9CA3AF),
                                fontFamily = JetBrainsMono,
                                fontSize = 10.5.sp
                            )
                        }
                        if (rssiDisplay != null) {
                            Text(
                                "BT RSSI: $rssiDisplay",
                                color = if (state.btRssiDbm != null) IndustrialPrimary else IndustrialSecondary,
                                fontFamily = JetBrainsMono,
                                fontSize = 10.5.sp
                            )
                        }
                    }
                }
            }
            if (state.overallStatus != "RUNNING") {
                val closeLabel = if (state.overallStatus == "PASS" && state.reportReceived && !autoCloseCancelled) {
                    "CLOSE (${countdownSec}s)"
                } else {
                    "CLOSE"
                }
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = accent)
                ) {
                    Text(closeLabel, color = Color.Black, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                }
            }
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
            color = accent,
            trackColor = Color(0xFF1F2630)
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF0B0E14), RoundedCornerShape(8.dp))
                .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .pointerInput(state.overallStatus) {
                    detectTapGestures(
                        onPress = {
                            if (state.overallStatus == "PASS") autoCloseCancelled = true
                            tryAwaitRelease()
                        },
                        onLongPress = {
                            if (state.overallStatus == "PASS") autoCloseCancelled = true
                        }
                    )
                }
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            items(state.logs, key = { it.id }) { line ->
                val color = when (line.color) {
                    TerminalLogColor.RED -> Color(0xFFFF5555)
                    TerminalLogColor.YELLOW -> Color(0xFFF1C40F)
                    TerminalLogColor.CYAN -> Color(0xFF22D3EE)
                    TerminalLogColor.GREEN -> Color(0xFF4ADE80)
                    TerminalLogColor.MAGENTA -> Color(0xFFE879F9)
                    TerminalLogColor.WHITE -> Color(0xFFE5E7EB)
                }
                Text(
                    "[${line.timestamp}] ${line.message}",
                    color = color,
                    fontFamily = JetBrainsMono,
                    fontSize = 11.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
    }
}
