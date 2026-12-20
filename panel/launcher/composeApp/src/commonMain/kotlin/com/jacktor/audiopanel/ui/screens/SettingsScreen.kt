package com.jacktor.audiopanel.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import com.jacktor.audiopanel.ui.components.PanelButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.NvsSettings
import com.jacktor.audiopanel.platform.PlatformContext
import com.jacktor.audiopanel.ui.theme.IndustrialBackground
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import com.jacktor.audiopanel.utils.AppLanguage
import com.jacktor.audiopanel.utils.LanguageController
import com.jacktor.audiopanel.utils.PanelStrings
import com.jacktor.audiopanel.utils.formatDecimal

@Composable
fun SettingsScreen(
    ctx: PlatformContext,
    nvs: NvsSettings,
    nvsReady: Boolean,
    apiBaseUrl: String,
    onUpdateApiBaseUrl: (String) -> Unit,
    onSaveNvs: (String, Any) -> Unit,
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
    var buzzVol by remember(nvs.buzzVolume) { mutableFloatStateOf(nvs.buzzVolume.toFloat()) }
    var fanDuty by remember(nvs.fanDuty) { mutableFloatStateOf((nvs.fanDuty / 10.23f).coerceIn(0f, 100f)) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(IndustrialBackground)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("JACKTOR SETTINGS", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            PanelButton("BACK", Icons.Default.Close, onClick = onBack)
        }

        // Endpoint & Mode Selector
        SettingsCard(dict.apiEndpointTitle, Icons.Default.Lan) {
            Text(dict.apiEndpointDesc, color = Color(0xFF9CA3AF), fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = urlInput == AppConfig.DEFAULT_API_BASE_URL,
                    onClick = { urlInput = AppConfig.DEFAULT_API_BASE_URL; onUpdateApiBaseUrl(urlInput) },
                    label = { Text("Root :80", fontFamily = JetBrainsMono, fontSize = 11.sp) }
                )
                FilterChip(
                    selected = urlInput == AppConfig.DEFAULT_BRIDGE_BASE_URL,
                    onClick = { urlInput = AppConfig.DEFAULT_BRIDGE_BASE_URL; onUpdateApiBaseUrl(urlInput) },
                    label = { Text("Bridge :8080", fontFamily = JetBrainsMono, fontSize = 11.sp) }
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
            }
            OutlinedTextField(
                value = password, onValueChange = { password = it }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text("Panel password") }
            )
            Button(enabled = password.isNotEmpty() && urlInput == apiBaseUrl, onClick = {
                scope.launch {
                    val ok = runCatching {
                        ctx.sessionStore.login(ctx.httpClient, apiBaseUrl, AppConfig.DEFAULT_USERNAME, password)
                    }.getOrDefault(false)
                    password = ""
                    loginResult = if (ok) "Signed in" else "Login failed"
                    if (ok && ctx.storage.getString("api_base_url", AppConfig.DEFAULT_API_BASE_URL) == apiBaseUrl) onUpdateApiBaseUrl(apiBaseUrl)
                }
            }) { Text("SIGN IN") }
            if (loginResult.isNotBlank()) Text(loginResult)
        }

        // Language
        SettingsCard(dict.appLanguageTitle, Icons.Default.Language) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = currentLang == lang,
                        onClick = { LanguageController.setLanguage(ctx.storage, lang) },
                        label = { Text(lang.displayName, fontFamily = JetBrainsMono, fontSize = 11.sp) }
                    )
                }
            }
        }

        // Hardware NVS Controls (Single Source of Truth)
        SettingsCard("HARDWARE NVS CONTROLS", Icons.Default.Tune) {
            if (!nvsReady) {
                Text("Waiting for amplifier settings", color = Color.White)
                return@SettingsCard
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Speaker Output", color = Color.White, fontFamily = JetBrainsMono, fontSize = 11.5.sp)
                Switch(checked = nvs.spkPwr, onCheckedChange = { onSaveNvs("spk_pwr", it) })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Bluetooth QCC5125", color = Color.White, fontFamily = JetBrainsMono, fontSize = 11.5.sp)
                Switch(checked = nvs.btEn, onCheckedChange = { onSaveNvs("bt_en", it) })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Piezo Buzzer", color = Color.White, fontFamily = JetBrainsMono, fontSize = 11.5.sp)
                Switch(checked = nvs.buzzEnabled, onCheckedChange = { onSaveNvs("buzz_en", it) })
            }
            Text("Buzzer Volume: ${buzzVol.toInt()}%", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontSize = 11.sp)
            Slider(
                value = buzzVol,
                onValueChange = { buzzVol = it },
                onValueChangeFinished = { onSaveNvs("buzz_vol", buzzVol.toInt()) },
                valueRange = 0f..100f
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (mode in listOf("auto", "custom")) {
                    FilterChip(
                        selected = nvs.fanModeStr == mode,
                        onClick = { onSaveNvs("fan_mode", mode) },
                        label = { Text(mode.uppercase()) }
                    )
                }
            }
            Text("Fan Duty (${nvs.fanModeStr.uppercase()}): ${formatDecimal(fanDuty, 0)}%", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontSize = 11.sp)
            Slider(
                enabled = nvs.fanModeStr == "custom",
                value = fanDuty,
                onValueChange = { fanDuty = it },
                onValueChangeFinished = { onSaveNvs("fan_duty", (fanDuty * 10.23f).toInt().coerceIn(0, 1023)) },
                valueRange = 0f..100f
            )
        }

        // System Maintenance
        SettingsCard("ESP32 ACTIONS", Icons.Default.Memory) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onSimpleCommand("setup") }) { Text("RUN SELF-TEST", fontFamily = JetBrainsMono, fontSize = 11.sp) }
                OutlinedButton(onClick = { onSimpleCommand("calibrate") }) { Text("CALIBRATE ADC", fontFamily = JetBrainsMono, fontSize = 11.sp) }
                OutlinedButton(onClick = { onSimpleCommand("reboot") }) { Text("REBOOT MCU", fontFamily = JetBrainsMono, fontSize = 11.sp) }
            }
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
