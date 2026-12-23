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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.GraphicEq
import com.jacktor.audiopanel.ui.components.LinkBadge
import com.jacktor.audiopanel.ui.components.PanelButton
import com.jacktor.audiopanel.ui.theme.PowerOff
import com.jacktor.audiopanel.ui.theme.PowerOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.jacktor.audiopanel.model.PermissionTier
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.platform.PlatformContext
import com.jacktor.audiopanel.repository.AmplifierRepository
import com.jacktor.audiopanel.service.PanelSharedRuntime
import com.jacktor.audiopanel.service.StatusFetcher
import com.jacktor.audiopanel.service.BluetoothLink
import com.jacktor.audiopanel.service.MediaControls
import com.jacktor.audiopanel.service.TelemetryConnectionManager
import com.jacktor.audiopanel.ui.components.AppDrawerDialog
import com.jacktor.audiopanel.ui.components.AmplifierReadings
import com.jacktor.audiopanel.ui.components.FirmwareFlashDialog
import com.jacktor.audiopanel.ui.components.MediaPlaybackCard
import com.jacktor.audiopanel.ui.components.PermissionGuideDialog
import com.jacktor.audiopanel.ui.components.SetupTerminalFragment
import com.jacktor.audiopanel.ui.components.SpectrumAnalyzerView
import com.jacktor.audiopanel.ui.components.StereoVuMeterView
import com.jacktor.audiopanel.ui.components.SystemInfoCard
import com.jacktor.audiopanel.ui.components.TelemetryGaugeView
import com.jacktor.audiopanel.ui.theme.IndustrialBackground
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTheme
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import com.jacktor.audiopanel.utils.LanguageController
import com.jacktor.audiopanel.utils.PanelStrings

@Composable
fun DashboardApp(
    ctx: PlatformContext,
    sharedRuntime: PanelSharedRuntime? = null,
    onOverlayEnabledChanged: ((Boolean) -> Unit)? = null
) {
    val repository = sharedRuntime?.repository ?: remember { AmplifierRepository() }
    val connMgr = sharedRuntime?.connMgr ?: remember { TelemetryConnectionManager(ctx, repository) }
    val statusFetcher = sharedRuntime?.statusFetcher ?: remember { StatusFetcher(ctx) }

    if (sharedRuntime == null) {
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
    }

    val currentLang by LanguageController.currentLanguage
    val statusMsg by connMgr.statusMessage.collectAsState()
    val connectionMode by connMgr.connectionMode.collectAsState()
    val apiBaseUrl by connMgr.apiBaseUrl.collectAsState()
    val isAmpAlive by connMgr.isAmpAlive.collectAsState()
    val isPowerOn by repository.isPowerOn.collectAsState()
    val powerVerifiedOn = isAmpAlive && isPowerOn
    val realtimeData by repository.realtimeData.collectAsState()
    val spectrumBands by repository.spectrumBands.collectAsState()
    val slowData by repository.slowData.collectAsState()
    val nvsSettings by repository.nvsSettings.collectAsState()
    val setupState by repository.setupState.collectAsState()
    val serialBridgeStatus by statusFetcher.serialBridgeStatus.collectAsState()
    val usbPresent by connMgr.isUsbPresent.collectAsState()
    val bridgeOnline = serialBridgeStatus?.isRunning == true || isAmpAlive
    val panelIp by statusFetcher.panelIp.collectAsState()
    val flashProgress by statusFetcher.flashProgress.collectAsState()
    val bluetoothLink by repository.bluetoothLink.collectAsState()
    val rootChannel by statusFetcher.rootChannel.collectAsState()
    val controls = MediaControls(
        link = if (isAmpAlive) bluetoothLink else BluetoothLink(),
        nvs = slowData.nvs.takeIf { isAmpAlive },
        root = rootChannel?.takeIf { it.endpoint == apiBaseUrl },
        androidAvailable = ctx.deviceController.supportsLocalMedia
    )
    val trackInfo by ctx.deviceController.mediaTrack.collectAsState()
    val coverBitmap by ctx.deviceController.coverBitmap.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showAppDrawer by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var overlayEnabled by remember { mutableStateOf(ctx.storage.getBoolean("overlay_enabled", true)) }
    val stayOnMode by statusFetcher.stayOnMode.collectAsState()
    val stayOnAlways = (stayOnMode == "always")
    val permissionStatus by ctx.deviceController.permissionStatus.collectAsState()
    var showPermissionGuide by remember { mutableStateOf(false) }
    var autoPromptedPermissionGuide by remember { mutableStateOf(false) }

    LaunchedEffect(permissionStatus.tier, permissionStatus.allGranted) {
        if (!autoPromptedPermissionGuide && !permissionStatus.allGranted && permissionStatus.tier == PermissionTier.MANUAL) {
            autoPromptedPermissionGuide = true
            showPermissionGuide = true
        }
    }

    LaunchedEffect(powerVerifiedOn, stayOnAlways) {
        ctx.deviceController.keepScreenOn(stayOnAlways || powerVerifiedOn)
    }

    val handleCommand: (String, Any?) -> Unit = { action, value ->
        when (action) {
            "power" -> {
                val targetOn = (value as? Boolean) ?: !powerVerifiedOn
                if (targetOn) repository.startPowerOnTerminal()
                connMgr.sendCommand(TelemetryParser.buildPowerCommand(targetOn))
            }
            "pwr_bypass" -> {
                repository.startPowerOnTerminal("Bypass Power-On Issued...")
                connMgr.sendCommand(TelemetryParser.buildPowerCommand(true, bypass = true))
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
                        apiBaseUrl = apiBaseUrl,
                        connectionModeLabel = connectionMode?.name ?: "DISCONNECTED",
                        panelIp = panelIp.orEmpty(),
                        bridgeOnline = bridgeOnline,
                        isAmpAlive = isAmpAlive,
                        overlayEnabled = overlayEnabled,
                        stayOnStandby = stayOnAlways,
                        permissionStatus = permissionStatus,
                        onOpenPermissionGuide = { showPermissionGuide = true },
                        onUpdateApiBaseUrl = { connMgr.updateApiBaseUrl(it) },
                        onReconnect = { connMgr.refreshConnection() },
                        onOverlayEnabledChanged = { enabled ->
                            overlayEnabled = enabled
                            onOverlayEnabledChanged?.invoke(enabled)
                        },
                        onStayOnStandbyChanged = { alwaysOn ->
                            statusFetcher.setStayOnAlways(alwaysOn, powerVerifiedOn)
                        },
                        onSyncRtc = { connMgr.syncRtcNow() },
                        onSimpleCommand = { handleCommand(it, null) },
                        onBack = { showSettings = false }
                    )
                }
                else -> {
                    Scaffold(
                        containerColor = IndustrialBackground,
                        topBar = {
                            BoxWithConstraints(Modifier.fillMaxWidth().background(IndustrialSurface)) {
                                val compact = maxWidth < 800.dp
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (!compact) {
                                        Text("JACKTOR", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    LinkBadge("BRIDGE", Icons.Default.Cloud, bridgeOnline, compact, connMgr::refreshConnection)
                                    LinkBadge("USB", Icons.Default.Usb, usbPresent || serialBridgeStatus?.hwExists == 1, compact)
                                    LinkBadge("AMP", Icons.Default.Memory, isAmpAlive, compact)
                                    Spacer(Modifier.weight(1f))
                                    PanelButton(PanelStrings.tabAudioMedia(currentLang), Icons.Default.GraphicEq, selectedTab == 0, compact = compact) { selectedTab = 0 }
                                    PanelButton(PanelStrings.tabSystemAmp(currentLang), Icons.Default.Memory, selectedTab == 1, compact = compact) { selectedTab = 1 }
                                    Spacer(Modifier.weight(1f))
                                    Button(
                                        onClick = { handleCommand("power", !powerVerifiedOn) },
                                        colors = ButtonDefaults.buttonColors(containerColor = if (powerVerifiedOn) PowerOn else PowerOff),
                                        shape = RoundedCornerShape(4.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.requiredHeight(30.dp)
                                    ) {
                                        Icon(Icons.Default.PowerSettingsNew, contentDescription = "Power", tint = Color.Black, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("POWER", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp, fontFamily = JetBrainsMono)
                                    }

                                    if (ctx.deviceController.supportsAppDrawer) {
                                        PanelButton("APPS", Icons.Default.Apps, compact = compact) {
                                            installedApps = ctx.deviceController.getInstalledApps()
                                            showAppDrawer = true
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
                                        modifier = Modifier.fillMaxWidth().weight(1f)
                                    )
                                    StereoVuMeterView(
                                        vuL = realtimeData.vuL,
                                        vuR = realtimeData.vuR,
                                        clipping = realtimeData.clipping,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    AmplifierReadings(
                                        data = realtimeData.takeIf { isAmpAlive },
                                        stereoTemp = slowData.heatAb.takeIf { isAmpAlive },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                MediaPlaybackCard(
                                    trackInfo = trackInfo,
                                    coverBitmap = coverBitmap,
                                    btTelemetry = slowData.bt,
                                    controls = controls,
                                    onAction = { action, playing ->
                                        controls.dispatch(
                                            action, playing,
                                            android = { ctx.deviceController.sendLocalMedia(it) },
                                            rootChannel = connMgr::setRootChannel,
                                            amplifier = connMgr::sendCommand
                                        )
                                    },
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
                                    bridgeOnline = bridgeOnline,
                                    panelIp = panelIp,
                                    apiBaseUrl = apiBaseUrl,
                                    connectionMode = connectionMode,
                                    statusMsg = statusMsg,
                                    platformName = ctx.deviceController.platformName,
                                    isPowerOn = powerVerifiedOn,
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
                    loadIcon = ctx.deviceController::loadAppIcon,
                    loadShortcutIcon = ctx.deviceController::loadShortcutIcon,
                    getShortcuts = ctx.deviceController::getAppShortcuts,
                    onDismiss = { showAppDrawer = false },
                    onLaunch = { ctx.deviceController.launchApp(it); showAppDrawer = false },
                    onLaunchShortcut = { pkg, scId ->
                        ctx.deviceController.launchAppShortcut(pkg, scId)
                        showAppDrawer = false
                    },
                    onAppInfo = { ctx.deviceController.openAppInfo(it) },
                    onUninstall = { ctx.deviceController.uninstallApp(it) },
                    onForceStop = { ctx.deviceController.forceStopApp(it) }
                )
            }

            FirmwareFlashDialog(
                state = flashProgress,
                onDismiss = { statusFetcher.dismissFlashDialog() }
            )

            if (showPermissionGuide && ctx.deviceController.supportsAppDrawer) {
                PermissionGuideDialog(
                    status = permissionStatus,
                    onGrantOverlay = { ctx.deviceController.openOverlaySettings() },
                    onGrantNotifications = { ctx.deviceController.requestNotificationPermission() },
                    onGrantMediaListener = { ctx.deviceController.openNotificationListenerSettings() },
                    onGrantBattery = { ctx.deviceController.openBatteryOptimizationSettings() },
                    onRequestShizuku = { ctx.deviceController.requestShizukuPermission() },
                    onOpenShizuku = { ctx.deviceController.openShizukuApp() },
                    onAutoGrant = { ctx.deviceController.attemptAutoGrantPermissions() },
                    onRefresh = { ctx.deviceController.refreshPermissionStatus() },
                    onDismiss = { showPermissionGuide = false }
                )
            }
        }
    }
}

@Composable
fun PanelOverlayContent(sharedRuntime: PanelSharedRuntime) {
    val setupState by sharedRuntime.repository.setupState.collectAsState()
    val flashState by sharedRuntime.statusFetcher.flashProgress.collectAsState()
    IndustrialTheme {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.78f))
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            if (setupState.isActive) {
                SetupTerminalFragment(
                    state = setupState,
                    onDismiss = { sharedRuntime.repository.dismissSetupTerminal() }
                )
            }
            FirmwareFlashDialog(
                state = flashState,
                onDismiss = { sharedRuntime.statusFetcher.dismissFlashDialog() }
            )
        }
    }
}
