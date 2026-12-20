package com.jacktor.audiopanel.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.platform.PlatformContext
import com.jacktor.audiopanel.repository.AmplifierRepository
import com.jacktor.audiopanel.service.StatusFetcher
import com.jacktor.audiopanel.service.TelemetryConnectionManager
import com.jacktor.audiopanel.ui.components.AppDrawerDialog
import com.jacktor.audiopanel.ui.components.AudioPipelineCard
import com.jacktor.audiopanel.ui.components.FirmwareFlashDialog
import com.jacktor.audiopanel.ui.components.MediaPlaybackCard
import com.jacktor.audiopanel.ui.components.SetupTerminalFragment
import com.jacktor.audiopanel.ui.components.SpectrumAnalyzerView
import com.jacktor.audiopanel.ui.components.StereoVuMeterView
import com.jacktor.audiopanel.ui.components.SystemInfoCard
import com.jacktor.audiopanel.ui.components.TelemetryGaugeView
import com.jacktor.audiopanel.ui.theme.IndustrialBackground
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.IndustrialTheme
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import com.jacktor.audiopanel.utils.LanguageController
import com.jacktor.audiopanel.utils.PanelStrings

@Composable
fun DashboardApp(ctx: PlatformContext) {
    val repository = remember { AmplifierRepository() }
    val connMgr = remember { TelemetryConnectionManager(ctx, repository) }
    val statusFetcher = remember { StatusFetcher(ctx) }

    LaunchedEffect(Unit) {
        LanguageController.init(ctx.storage)
        connMgr.start()
        statusFetcher.start()
    }
    DisposableEffect(Unit) {
        onDispose {
            connMgr.stop()
            statusFetcher.stop()
        }
    }

    val currentLang by LanguageController.currentLanguage
    val statusMsg by connMgr.statusMessage.collectAsState()
    val connectionMode by connMgr.connectionMode.collectAsState()
    val apiBaseUrl by connMgr.apiBaseUrl.collectAsState()
    val isAmpAlive by connMgr.isAmpAlive.collectAsState()
    val isPowerOn by repository.isPowerOn.collectAsState()
    val realtimeData by repository.realtimeData.collectAsState()
    val spectrumBands by repository.spectrumBands.collectAsState()
    val slowData by repository.slowData.collectAsState()
    val nvsSettings by repository.nvsSettings.collectAsState()
    val setupState by repository.setupState.collectAsState()
    val serialBridgeStatus by statusFetcher.serialBridgeStatus.collectAsState()
    val audioDacStatus by statusFetcher.audioDacStatus.collectAsState()
    val panelIp by statusFetcher.panelIp.collectAsState()
    val flashProgress by statusFetcher.flashProgress.collectAsState()
    val trackInfo by ctx.deviceController.mediaTrack.collectAsState()
    val coverBitmap by ctx.deviceController.coverBitmap.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showAppDrawer by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }

    LaunchedEffect(isPowerOn) {
        ctx.deviceController.keepScreenOn(isPowerOn)
    }

    val handleCommand: (String, Any?) -> Unit = { action, value ->
        when (action) {
            "power" -> {
                val targetOn = (value as? Boolean) ?: !isPowerOn
                if (targetOn) repository.startPowerOnTerminal()
                connMgr.sendCommand(TelemetryParser.buildPowerCommand(targetOn))
            }
            "pwr_bypass" -> {
                repository.startPowerOnTerminal("Bypass Power-On Issued...")
                connMgr.sendCommand(TelemetryParser.buildPowerCommand(true, bypass = true))
            }
            "play", "pause", "stop", "next", "prev", "volup", "voldown",
            "setbass", "set3d", "setchannel", "enterpairing", "deletepdl", "qcc_reboot" -> {
                connMgr.sendCommand(TelemetryParser.buildMediaCommand(action, value))
            }
            else -> connMgr.sendCommand(TelemetryParser.buildSimpleCommand(action))
        }
    }

    IndustrialTheme {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            color = IndustrialBackground
        ) {
            when {
                setupState.isActive -> {
                    SetupTerminalFragment(
                        state = setupState,
                        onDismiss = { repository.dismissSetupTerminal() }
                    )
                }
                showSettings -> {
                    SettingsScreen(
                        ctx = ctx,
                        nvs = nvsSettings,
                        nvsReady = isAmpAlive && slowData.nvs != null,
                        apiBaseUrl = apiBaseUrl,
                        onUpdateApiBaseUrl = { connMgr.updateApiBaseUrl(it) },
                        onSaveNvs = { key, value -> connMgr.sendCommand(TelemetryParser.buildNvsConfigCommand(key, value)) },
                        onSimpleCommand = { handleCommand(it, null) },
                        onBack = { showSettings = false }
                    )
                }
                else -> {
                    Scaffold(
                        containerColor = IndustrialBackground,
                        topBar = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(IndustrialSurface)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("JACKTOR AUDIO", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    FilterChip(
                                        selected = selectedTab == 0,
                                        onClick = { selectedTab = 0 },
                                        label = { Text(PanelStrings.tabAudioMedia(currentLang), fontFamily = JetBrainsMono, fontSize = 10.5.sp) }
                                    )
                                    FilterChip(
                                        selected = selectedTab == 1,
                                        onClick = { selectedTab = 1 },
                                        label = { Text(PanelStrings.tabSystemAmp(currentLang), fontFamily = JetBrainsMono, fontSize = 10.5.sp) }
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Button(
                                        onClick = { handleCommand("power", !isPowerOn) },
                                        colors = ButtonDefaults.buttonColors(containerColor = if (isPowerOn) IndustrialTertiary else Color(0xFF475569)),
                                        shape = RoundedCornerShape(4.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.requiredHeight(30.dp)
                                    ) {
                                        Icon(Icons.Default.PowerSettingsNew, contentDescription = "Power", tint = Color.Black, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(if (isPowerOn) "ON" else "POWER", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp, fontFamily = JetBrainsMono)
                                    }

                                    if (ctx.deviceController.supportsAppDrawer) {
                                        OutlinedButton(
                                            onClick = {
                                                installedApps = ctx.deviceController.getInstalledApps()
                                                showAppDrawer = true
                                            },
                                            shape = RoundedCornerShape(4.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.requiredHeight(30.dp)
                                        ) {
                                            Icon(Icons.Default.Apps, contentDescription = "Apps", tint = IndustrialPrimary, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("APPS", color = IndustrialPrimary, fontWeight = FontWeight.Bold, fontSize = 11.sp, fontFamily = JetBrainsMono)
                                        }
                                    }

                                    IconButton(onClick = { showSettings = true }, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.Settings, contentDescription = "Settings", tint = IndustrialPrimary)
                                    }
                                }
                            }
                        }
                    ) { padding ->
                        if (selectedTab == 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1.15f).fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SpectrumAnalyzerView(
                                        bands = spectrumBands,
                                        mode = realtimeData.mode ?: "fft",
                                        boxHeight = 148.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    StereoVuMeterView(
                                        vuL = realtimeData.vuL,
                                        vuR = realtimeData.vuR,
                                        clipping = realtimeData.clipping,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    AudioPipelineCard(
                                        dacStatus = audioDacStatus,
                                        btTelemetry = slowData.bt,
                                        realtimeData = realtimeData,
                                        channelMode = nvsSettings.chMode,
                                        modifier = Modifier.fillMaxWidth().weight(1f)
                                    )
                                }
                                MediaPlaybackCard(
                                    trackInfo = trackInfo,
                                    coverBitmap = coverBitmap,
                                    btTelemetry = slowData.bt,
                                    realtimeBtStatus = realtimeData.btStatus,
                                    bassBoost = nvsSettings.bassBoost,
                                    sound3d = nvsSettings.audio3d,
                                    channelMode = nvsSettings.chMode,
                                    isPowerOn = isPowerOn,
                                    onMediaTransport = { ctx.deviceController.sendMediaTransport(it) },
                                    onCommand = handleCommand,
                                    modifier = Modifier.weight(0.85f).fillMaxHeight()
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TelemetryGaugeView(
                                    slowData = slowData,
                                    realtimeData = realtimeData,
                                    isAmpAlive = isAmpAlive,
                                    modifier = Modifier.weight(1.05f).fillMaxHeight()
                                )
                                SystemInfoCard(
                                    serialBridgeStatus = serialBridgeStatus,
                                    panelIp = panelIp,
                                    apiBaseUrl = apiBaseUrl,
                                    connectionMode = connectionMode,
                                    statusMsg = statusMsg,
                                    platformName = ctx.deviceController.platformName,
                                    isPowerOn = isPowerOn,
                                    modifier = Modifier.weight(0.95f).fillMaxHeight()
                                )
                            }
                        }
                    }
                }
            }

            if (showAppDrawer) {
                AppDrawerDialog(
                    apps = installedApps,
                    onDismiss = { showAppDrawer = false },
                    onLaunch = { ctx.deviceController.launchApp(it); showAppDrawer = false },
                    onAppInfo = { ctx.deviceController.openAppInfo(it) },
                    onForceStop = { ctx.deviceController.forceStopApp(it) }
                )
            }

            FirmwareFlashDialog(
                state = flashProgress,
                onDismissError = { statusFetcher.dismissFlashError() }
            )
        }
    }
}
