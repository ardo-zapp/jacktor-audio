package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.model.SetupTerminalState
import com.jacktor.audiopanel.ui.theme.IndustrialBackground
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@Composable
fun SetupTerminalFragment(
    state: SetupTerminalState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.logs.size) {
        if (state.logs.isNotEmpty()) {
            listState.animateScrollToItem(state.logs.lastIndex)
        }
    }

    val totalSteps = state.totalSteps.coerceAtLeast(1)
    val progress = (state.currentStep.toFloat() / totalSteps).coerceIn(0f, 1f)
    val accent = when (state.overallStatus) {
        "PASS" -> IndustrialTertiary
        "FAIL" -> IndustrialError
        "WARN" -> IndustrialSecondary
        else -> IndustrialPrimary
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(IndustrialBackground)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("BOOT SELF-TEST (${state.currentStep}/$totalSteps) [${state.overallStatus}]", color = accent, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            if (state.overallStatus != "RUNNING") {
                Button(onClick = onDismiss) {
                    Text("CLOSE", fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                }
            }
        }
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = accent, trackColor = Color(0xFF1F2630))
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF0B0E14), RoundedCornerShape(8.dp))
                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            items(state.logs, key = { it.id }) { line ->
                val color = when (line.status) {
                    "PASS" -> IndustrialTertiary
                    "FAIL" -> IndustrialError
                    "WARN", "WARN_BYPASSED" -> IndustrialSecondary
                    else -> Color(0xFFE5E7EB)
                }
                val stepTag = if (line.step != null) "[S${line.step}]" else "[--]"
                Text("${line.timestamp} $stepTag [${line.status}] ${line.message}", color = color, fontFamily = JetBrainsMono, fontSize = 11.sp)
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
    }
}
