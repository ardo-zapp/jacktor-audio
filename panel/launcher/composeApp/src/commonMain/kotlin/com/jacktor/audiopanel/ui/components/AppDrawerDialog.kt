package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@Composable
fun AppDrawerDialog(
    apps: List<InstalledAppInfo>,
    loadIcon: suspend (String) -> ImageBitmap?,
    onDismiss: () -> Unit,
    onLaunch: (String) -> Unit,
    onAppInfo: (String) -> Unit,
    onForceStop: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps else apps.filter {
            it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .background(IndustrialSurface, RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("APP DRAWER (${filtered.size})", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                PanelButton("CLOSE", Icons.Default.Close, onClick = onDismiss)
            }
            OutlinedTextField(
                leadingIcon = { Icon(Icons.Default.Search, null, tint = IndustrialPrimary) },
                value = query,
                onValueChange = { query = it },
                label = { Text("Search apps...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            LazyColumn(modifier = Modifier.fillMaxWidth().height(260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(filtered, key = { it.packageName }) { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0D0F12), RoundedCornerShape(6.dp))
                            .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(6.dp))
                            .clickable { onLaunch(app.packageName) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val icon by produceState<ImageBitmap?>(null, app.packageName) {
                            value = loadIcon(app.packageName)
                        }
                        val iconSize = Modifier.size(34.dp)
                        icon?.let { Image(it, null, iconSize) }
                            ?: Icon(Icons.Default.Apps, null, iconSize, tint = IndustrialPrimary)
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(app.label, color = Color.White, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                            Text(app.packageName, color = Color(0xFF9CA3AF), fontFamily = JetBrainsMono, fontSize = 9.5.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(onClick = { onAppInfo(app.packageName) }) {
                                Icon(Icons.Default.Info, "App info", tint = IndustrialPrimary)
                            }
                            IconButton(onClick = { onForceStop(app.packageName) }) {
                                Icon(Icons.Default.Stop, "Force stop", tint = Color(0xFFE53935))
                            }
                        }
                    }
                }
            }
        }
    }
}
