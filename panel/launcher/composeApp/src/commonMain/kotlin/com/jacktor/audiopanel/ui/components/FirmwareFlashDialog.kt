package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jacktor.audiopanel.model.FlashProgressState
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@Composable
fun FirmwareFlashDialog(
    state: FlashProgressState,
    onDismissError: () -> Unit
) {
    if (!state.active && state.phase != "done" && state.phase != "error") return

    val listState = rememberLazyListState()
    LaunchedEffect(state.logs.size) {
        if (state.logs.isNotEmpty()) listState.animateScrollToItem(state.logs.lastIndex)
    }

    val accent = when (state.phase) {
        "done" -> IndustrialTertiary
        "error" -> IndustrialError
        else -> IndustrialPrimary
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 680.dp)
                .background(Color(0xFF0B0E14), RoundedCornerShape(12.dp))
                .border(1.5.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("ESP32 FIRMWARE FLASH", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = JetBrainsMono)
                    Text("${state.phase.uppercase()} • ${state.detail}", color = accent, fontSize = 10.5.sp, fontFamily = JetBrainsMono)
                }
                Text("${state.percent.coerceIn(0, 100)}%", color = accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = JetBrainsMono)
            }
            LinearProgressIndicator(progress = { state.percent.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp), color = accent, trackColor = Color(0xFF1E293B))
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(Color(0xFF06080C), RoundedCornerShape(6.dp))
                    .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(6.dp))
                    .padding(8.dp)
            ) {
                itemsIndexed(state.logs) { _, line ->
                    Text(line, color = Color(0xFFD1D5DB), fontFamily = JetBrainsMono, fontSize = 10.sp)
                }
            }
            if (!state.active && state.phase == "error") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismissError) {
                        Text("CLOSE", fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
