package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jacktor.audiopanel.model.FlashProgressState
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import kotlinx.coroutines.delay

@Composable
fun FirmwareFlashDialog(
    state: FlashProgressState,
    onDismiss: () -> Unit
) {
    if (!state.active && state.phase != "done" && state.phase != "error") return

    val listState = rememberLazyListState()
    var autoCloseCancelled by remember { mutableStateOf(false) }
    var countdownSec by remember { mutableIntStateOf(8) }
    var doneSessionHandled by remember { mutableStateOf(false) }
    val isDragged by listState.interactionSource.collectIsDraggedAsState()

    // Reset auto-close when flashing starts and once when entering "done"
    // so programmatic auto-scrolling during active flash never cancels countdown.
    LaunchedEffect(state.active, state.phase) {
        if (state.active) {
            autoCloseCancelled = false
            countdownSec = 8
            doneSessionHandled = false
        } else if (state.phase == "done" && !doneSessionHandled) {
            doneSessionHandled = true
            autoCloseCancelled = false
            countdownSec = 8
        }
    }

    val isAtBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount == 0 || lastVisible >= layout.totalItemsCount - 2
        }
    }

    // Cancel auto-close only on real user drag/scroll gesture.
    LaunchedEffect(isDragged, state.active, state.phase) {
        if (isDragged && !state.active && state.phase == "done") {
            autoCloseCancelled = true
        }
    }

    LaunchedEffect(state.logs.size) {
        if (state.logs.isNotEmpty() && isAtBottom && !isDragged) {
            listState.scrollToItem(state.logs.lastIndex)
        }
    }

    LaunchedEffect(state.active, state.phase, autoCloseCancelled) {
        if (!state.active && state.phase == "done" && !autoCloseCancelled) {
            countdownSec = 8
            while (countdownSec > 0 && !autoCloseCancelled) {
                delay(1000L)
                if (!autoCloseCancelled) countdownSec--
            }
            if (!autoCloseCancelled && !state.active && state.phase == "done") {
                onDismiss()
            }
        }
    }

    val accent = when (state.phase) {
        "done" -> IndustrialTertiary
        "error" -> IndustrialError
        else -> IndustrialPrimary
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "ESP32 FIRMWARE FLASH",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = JetBrainsMono
                    )
                    Text(
                        "${state.phase.uppercase()} • ${state.detail}",
                        color = accent,
                        fontSize = 10.5.sp,
                        fontFamily = JetBrainsMono
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "${state.percent.coerceIn(0, 100)}%",
                        color = accent,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = JetBrainsMono
                    )
                    if (!state.active && (state.phase == "done" || state.phase == "error")) {
                        val label = if (state.phase == "done" && !autoCloseCancelled) {
                            "CLOSE (${countdownSec}s)"
                        } else {
                            "CLOSE"
                        }
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(containerColor = accent)
                        ) {
                            Text(
                                label,
                                color = Color.Black,
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
            LinearProgressIndicator(
                progress = { state.percent.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth().height(8.dp),
                color = accent,
                trackColor = Color(0xFF1E293B)
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .background(Color(0xFF06080C), RoundedCornerShape(6.dp))
                    .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(6.dp))
                    .pointerInput(state.active, state.phase) {
                        detectTapGestures(
                            onPress = {
                                if (!state.active && state.phase == "done") {
                                    autoCloseCancelled = true
                                }
                                tryAwaitRelease()
                            },
                            onLongPress = {
                                if (!state.active && state.phase == "done") {
                                    autoCloseCancelled = true
                                }
                            }
                        )
                    }
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(state.logs) { _, line ->
                    val color = when {
                        line.contains("ERROR", ignoreCase = true) || line.contains("FAILED", ignoreCase = true) -> Color(0xFFFF5555)
                        line.contains("SUCCESS", ignoreCase = true) || line.contains("Written ", ignoreCase = true) -> Color(0xFF4ADE80)
                        line.contains("JACKTOR-FLASH", ignoreCase = true) -> Color(0xFF22D3EE)
                        else -> Color(0xFFD1D5DB)
                    }
                    Text(line, color = color, fontFamily = JetBrainsMono, fontSize = 10.sp)
                }
            }
        }
    }
}
