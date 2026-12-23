package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shortcut
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jacktor.audiopanel.model.AppShortcutInfo
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.ui.theme.IndustrialBackground
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppDrawerDialog(
    apps: List<InstalledAppInfo>,
    loadIcon: suspend (String) -> ImageBitmap?,
    loadShortcutIcon: suspend (String, String) -> ImageBitmap?,
    getShortcuts: (String) -> List<AppShortcutInfo>,
    onDismiss: () -> Unit,
    onLaunch: (String) -> Unit,
    onLaunchShortcut: (String, String) -> Unit,
    onAppInfo: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onForceStop: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selectedApp by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val filtered = remember(apps, query) {
        if (query.isBlank()) apps else apps.filter {
            it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(IndustrialBackground)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "APP DRAWER (${filtered.size})",
                        color = IndustrialPrimary,
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        "Tap to open • Long-press for shortcuts & actions",
                        color = Color(0xFF9CA3AF),
                        fontFamily = JetBrainsMono,
                        fontSize = 10.sp
                    )
                }
                PanelButton("CLOSE", Icons.Default.Close, onClick = onDismiss)
            }

            OutlinedTextField(
                leadingIcon = { Icon(Icons.Default.Search, null, tint = IndustrialPrimary) },
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search apps...", fontFamily = JetBrainsMono, fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 96.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    val icon by produceState<ImageBitmap?>(null, app.packageName) {
                        value = loadIcon(app.packageName)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0D1117))
                            .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = { onLaunch(app.packageName) },
                                onLongClick = { selectedApp = app }
                            )
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        icon?.let { Image(it, contentDescription = app.label, modifier = Modifier.size(48.dp)) }
                            ?: Icon(Icons.Default.Apps, contentDescription = app.label, modifier = Modifier.size(48.dp), tint = IndustrialPrimary)
                        Text(
                            app.label,
                            color = Color.White,
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    selectedApp?.let { app ->
        val shortcuts = remember(app.packageName) { getShortcuts(app.packageName) }
        val appIcon by produceState<ImageBitmap?>(null, app.packageName) {
            value = loadIcon(app.packageName)
        }
        Dialog(onDismissRequest = { selectedApp = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 330.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Modern App Header + Quick Action Pill Bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF161B22))
                        .border(1.dp, Color(0xFF2D3748), RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        appIcon?.let {
                            Image(
                                it,
                                contentDescription = app.label,
                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                            )
                        } ?: Icon(
                            Icons.Default.Apps,
                            contentDescription = app.label,
                            modifier = Modifier.size(40.dp),
                            tint = IndustrialPrimary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                app.label,
                                color = Color.White,
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                app.packageName,
                                color = Color(0xFF8B949E),
                                fontFamily = JetBrainsMono,
                                fontSize = 9.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        QuickActionButton(Icons.Default.OpenInNew, "Open", Color(0xFFE5E7EB)) {
                            selectedApp = null
                            onLaunch(app.packageName)
                        }
                        QuickActionButton(Icons.Default.Info, "Info", IndustrialPrimary) {
                            selectedApp = null
                            onAppInfo(app.packageName)
                        }
                        if (!app.isSystemApp) {
                            QuickActionButton(Icons.Default.Delete, "Remove", Color(0xFFF59E0B)) {
                                selectedApp = null
                                onUninstall(app.packageName)
                            }
                        }
                        QuickActionButton(Icons.Default.Stop, "Stop", Color(0xFFFF5555)) {
                            selectedApp = null
                            onForceStop(app.packageName)
                        }
                    }
                }

                // Separate Modern App Shortcuts Card with native app-provided icons
                if (shortcuts.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF161B22))
                            .border(1.dp, Color(0xFF2D3748), RoundedCornerShape(20.dp))
                            .padding(vertical = 6.dp)
                    ) {
                        shortcuts.forEachIndexed { idx, sc ->
                            val scIcon by produceState<ImageBitmap?>(null, sc.packageName, sc.id) {
                                value = loadShortcutIcon(sc.packageName, sc.id)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedApp = null
                                        onLaunchShortcut(sc.packageName, sc.id)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF0D1117)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    scIcon?.let {
                                        Image(
                                            it,
                                            contentDescription = sc.label,
                                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                                        )
                                    } ?: Icon(
                                        Icons.Default.Shortcut,
                                        contentDescription = sc.label,
                                        tint = IndustrialPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    sc.label,
                                    color = Color.White,
                                    fontFamily = JetBrainsMono,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = Color(0xFF6B7280),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (idx < shortcuts.lastIndex) {
                                HorizontalDivider(
                                    color = Color(0xFF21262D),
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        }
        Text(
            label,
            color = tint,
            fontFamily = JetBrainsMono,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp
        )
    }
}
