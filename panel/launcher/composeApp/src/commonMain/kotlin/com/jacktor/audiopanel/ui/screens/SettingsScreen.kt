package com.jacktor.audiopanel.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.PanelPermissionStatus
import com.jacktor.audiopanel.model.PermissionTier
import com.jacktor.audiopanel.platform.PlatformContext
import com.jacktor.audiopanel.ui.components.PanelButton
import com.jacktor.audiopanel.ui.theme.IndustrialBackground
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import com.jacktor.audiopanel.utils.AppLanguage
import com.jacktor.audiopanel.utils.LanguageController
import com.jacktor.audiopanel.utils.PanelStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    ctx: PlatformContext,
    apiBaseUrl: String,
    connectionModeLabel: String,
    panelIp: String,
    bridgeOnline: Boolean,
    isAmpAlive: Boolean,
    overlayEnabled: Boolean,
    stayOnStandby: Boolean,
    permissionStatus: PanelPermissionStatus = PanelPermissionStatus(),
    onOpenPermissionGuide: () -> Unit = {},
    onUpdateApiBaseUrl: (String) -> Unit,
    onReconnect: () -> Unit,
    onOverlayEnabledChanged: (Boolean) -> Unit,
    onStayOnStandbyChanged: (Boolean) -> Unit,
    onSyncRtc: () -> Boolean,
    onSimpleCommand: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentLang by LanguageController.currentLanguage
    val dict = PanelStrings.current(currentLang)
    val scope = rememberCoroutineScope()

    var password by remember(apiBaseUrl) { mutableStateOf("") }
    var loginResult by remember(apiBaseUrl) { mutableStateOf("") }
    var urlInput by remember(apiBaseUrl) { mutableStateOf(apiBaseUrl) }
    var actionStatus by remember { mutableStateOf("") }
    var showResetPwDialog by remember { mutableStateOf(false) }

    val overlayGranted = remember(ctx) { ctx.deviceController.canDrawOverlays() }

    if (showResetPwDialog) {
        AlertDialog(
            onDismissRequest = { showResetPwDialog = false },
            containerColor = IndustrialSurface,
            title = {
                Text(
                    "Reset Panel Password?",
                    color = IndustrialPrimary,
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            },
            text = {
                Text(
                    "Password root / API panel akan dikembalikan ke default proyek melalui izin root lokal.",
                    color = Color.White,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                Button(onClick = {
                    showResetPwDialog = false
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            ctx.deviceController.resetPanelPasswordToDefault()
                        }
                        loginResult = if (ok) "Password reset to default" else "Password reset failed"
                    }
                }) {
                    Text("RESET", fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetPwDialog = false }) {
                    Text("CANCEL", color = Color(0xFF9CA3AF), fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(IndustrialBackground)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "PANEL SETTINGS",
                color = IndustrialPrimary,
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            PanelButton("BACK", Icons.Default.Close, onClick = onBack)
        }

        // 1. API & CONNECTION
        SettingsCard(dict.apiEndpointTitle, Icons.Default.Lan) {
            Text(
                "Mode: $connectionModeLabel | IP: ${panelIp.ifBlank { "-" }} | Bridge: ${if (bridgeOnline) "ON" else "OFF"} | Amp: ${if (isAmpAlive) "ON" else "OFF"}",
                color = Color(0xFF93C5FD),
                fontFamily = JetBrainsMono,
                fontSize = 10.5.sp
            )
            Text(dict.apiEndpointDesc, color = Color(0xFF9CA3AF), fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = urlInput == AppConfig.DEFAULT_API_BASE_URL,
                    onClick = {
                        urlInput = AppConfig.DEFAULT_API_BASE_URL
                        onUpdateApiBaseUrl(urlInput)
                    },
                    label = { Text("Root :80", fontFamily = JetBrainsMono, fontSize = 11.sp) }
                )
                FilterChip(
                    selected = urlInput == AppConfig.DEFAULT_BRIDGE_BASE_URL,
                    onClick = {
                        urlInput = AppConfig.DEFAULT_BRIDGE_BASE_URL
                        onUpdateApiBaseUrl(urlInput)
                    },
                    label = { Text("Bridge :8080", fontFamily = JetBrainsMono, fontSize = 11.sp) }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("API Base URL") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { onUpdateApiBaseUrl(urlInput) }) {
                    Text("APPLY", fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
                OutlinedButton(onClick = onReconnect) {
                    Text("RECONNECT", fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text("Panel password") },
                    modifier = Modifier.weight(1f)
                )
                Button(
                    enabled = password.isNotEmpty() && urlInput == apiBaseUrl,
                    onClick = {
                        scope.launch {
                            val ok = runCatching {
                                ctx.sessionStore.login(ctx.httpClient, apiBaseUrl, AppConfig.DEFAULT_USERNAME, password)
                            }.getOrDefault(false)
                            password = ""
                            loginResult = if (ok) "Signed in" else "Login failed"
                            if (ok && ctx.storage.getString("api_base_url", AppConfig.DEFAULT_API_BASE_URL) == apiBaseUrl) {
                                onUpdateApiBaseUrl(apiBaseUrl)
                            }
                        }
                    }
                ) {
                    Text("SIGN IN", fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
                if (ctx.deviceController.supportsRootShell) {
                    OutlinedButton(onClick = { showResetPwDialog = true }) {
                        Text("RESET PW", fontFamily = JetBrainsMono, fontSize = 11.sp)
                    }
                }
            }
            if (loginResult.isNotBlank()) {
                Text(loginResult, color = Color(0xFFE5E7EB), fontFamily = JetBrainsMono, fontSize = 11.sp)
            }
        }

        // 2. PANEL BEHAVIOR & OVERLAY
        SettingsCard("PANEL BEHAVIOR & OVERLAY", Icons.Default.Layers) {
            Text(dict.appLanguageTitle, color = Color(0xFF9CA3AF), fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = currentLang == lang,
                        onClick = { LanguageController.setLanguage(ctx.storage, lang) },
                        label = { Text(lang.displayName, fontFamily = JetBrainsMono, fontSize = 11.sp) }
                    )
                }
            }

            if (ctx.deviceController.supportsAppDrawer) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "System Overlay (Boot & Flash Terminal)",
                            color = Color.White,
                            fontFamily = JetBrainsMono,
                            fontSize = 11.5.sp
                        )
                        Text(
                            if (overlayGranted) "Permission: GRANTED" else "Permission: REQUIRED",
                            color = if (overlayGranted) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                            fontFamily = JetBrainsMono,
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = overlayEnabled,
                        onCheckedChange = {
                            ctx.storage.putBoolean("overlay_enabled", it)
                            onOverlayEnabledChanged(it)
                        }
                    )
                }
                if (!overlayGranted) {
                    OutlinedButton(onClick = { ctx.deviceController.openOverlaySettings() }) {
                        Text("GRANT OVERLAY PERMISSION", fontFamily = JetBrainsMono, fontSize = 11.sp)
                    }
                }
                val tierText = when (permissionStatus.tier) {
                    PermissionTier.MODULE_OR_READY -> "MODULE / READY"
                    PermissionTier.ROOT -> "ROOT"
                    PermissionTier.SHIZUKU -> "SHIZUKU"
                    PermissionTier.MANUAL -> "MANUAL"
                }
                Text(
                    "Permissions: ${permissionStatus.grantedCount}/${permissionStatus.totalCount} ($tierText)",
                    color = if (permissionStatus.allGranted) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                    fontFamily = JetBrainsMono,
                    fontSize = 10.5.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onOpenPermissionGuide) {
                        Text("PERMISSION GUIDE", fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                    }
                    OutlinedButton(onClick = { ctx.deviceController.attemptAutoGrantPermissions() }) {
                        Text("AUTO-GRANT", fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Keep Screen On 24/7",
                        color = Color.White,
                        fontFamily = JetBrainsMono,
                        fontSize = 11.5.sp
                    )
                    Text(
                        if (stayOnStandby) {
                            "ALWAYS ON (ignores amplifier state)"
                        } else {
                            "AUTO (1 min sleep in standby; locks on while amp runs)"
                        },
                        color = if (stayOnStandby) Color(0xFF4ADE80) else Color(0xFF9CA3AF),
                        fontFamily = JetBrainsMono,
                        fontSize = 10.sp
                    )
                }
                Switch(
                    checked = stayOnStandby,
                    onCheckedChange = onStayOnStandbyChanged
                )
            }
        }

        // 3. PANEL & AMPLIFIER ACTIONS
        SettingsCard("PANEL & AMPLIFIER ACTIONS", Icons.Default.Memory) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = {
                    onSimpleCommand("setup")
                    actionStatus = "Self-test command sent"
                }) {
                    Text("RUN SELF-TEST", fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
                OutlinedButton(onClick = {
                    onSimpleCommand("reboot")
                    actionStatus = "MCU reboot command sent"
                }) {
                    Text("REBOOT MCU", fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
                OutlinedButton(onClick = {
                    val ok = onSyncRtc()
                    actionStatus = if (ok) "RTC sync command sent" else "Panel clock invalid (< 2026)"
                }) {
                    Text("SYNC RTC NOW", fontFamily = JetBrainsMono, fontSize = 11.sp)
                }
                if (ctx.deviceController.supportsRootShell) {
                    OutlinedButton(onClick = {
                        actionStatus = "Restarting serial-bridge..."
                        scope.launch {
                            val (code, _) = withContext(Dispatchers.IO) {
                                ctx.deviceController.runShellCommand(
                                    "/data/adb/modules/jacktor-audio-framework/system/bin/serial-bridge restart"
                                )
                            }
                            actionStatus = if (code == 0) "serial-bridge restarted" else "serial-bridge restart failed ($code)"
                        }
                    }) {
                        Text("RESTART BRIDGE", fontFamily = JetBrainsMono, fontSize = 11.sp)
                    }
                }
                if (ctx.deviceController.supportsAppDrawer) {
                    OutlinedButton(onClick = { ctx.deviceController.openSystemSettings() }) {
                        Text("ANDROID SETTINGS", fontFamily = JetBrainsMono, fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { ctx.deviceController.openHomeSettings() }) {
                        Text("DEFAULT LAUNCHER", fontFamily = JetBrainsMono, fontSize = 11.sp)
                    }
                }
            }
            if (actionStatus.isNotBlank()) {
                Text(actionStatus, color = Color(0xFF93C5FD), fontFamily = JetBrainsMono, fontSize = 10.5.sp)
            }
            Text(
                "Hardware NVS settings (Speaker, BT, Buzzer, Fan, Calibration) are managed in Webroot Dashboard.",
                color = Color(0xFF9CA3AF),
                fontSize = 10.5.sp
            )
        }
    }
}

@Composable
private fun SettingsCard(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(IndustrialSurface, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = IndustrialPrimary)
            Text(title, color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
        }
        content()
    }
}
