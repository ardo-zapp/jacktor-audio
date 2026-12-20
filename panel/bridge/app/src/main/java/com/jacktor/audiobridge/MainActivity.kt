package com.jacktor.audiobridge

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiobridge.usb.UsbSerialManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import com.jacktor.audiobridge.privilege.CapabilityStatus
import com.jacktor.audiobridge.privilege.PrivilegeManager
import com.jacktor.audiobridge.service.BridgeForegroundService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val usb by lazy { UsbSerialManager(this) }
    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) connect(false)
            else BridgeForegroundService.appendLog("USB permission denied")
        }
    }

    private fun connect(request: Boolean) {
        val device = usb.listSupportedDevices().firstOrNull()?.first
        if (device == null) {
            BridgeForegroundService.appendLog("Connect a USB serial adapter")
        } else if (usb.hasPermission(device)) {
            ContextCompat.startForegroundService(this, Intent(this, BridgeForegroundService::class.java))
        } else if (request) usb.requestPermission(device)
    }

    override fun onDestroy() {
        unregisterReceiver(permissionReceiver)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        ContextCompat.registerReceiver(this, permissionReceiver, IntentFilter(UsbSerialManager.ACTION_USB_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        connect(true)

        setContent {
            val darkScheme = darkColorScheme(
                primary = Color(0xFF00E5FF),
                secondary = Color(0xFFFF9100),
                tertiary = Color(0xFF00E676),
                background = Color(0xFF0F1216),
                surface = Color(0xFF181C22)
            )
            MaterialTheme(colorScheme = darkScheme) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                    color = Color(0xFF0F1216)
                ) {
                    BridgeScreen(
                        onConnect = { connect(true) },
                        onRefreshCaps = { PrivilegeManager.detect(this) },
                        onRequestShizuku = { PrivilegeManager.requestShizukuPermission() },
                        onRequestBattery = { PrivilegeManager.requestIgnoreBatteryOptimizations(this) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BridgeScreen(
    onConnect: () -> Unit,
    onRefreshCaps: () -> CapabilityStatus,
    onRequestShizuku: () -> Unit,
    onRequestBattery: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var caps by remember { mutableStateOf(onRefreshCaps()) }
    val logs by BridgeForegroundService.logs.collectAsState()
    val svc = BridgeForegroundService.activeInstance
    val usbState = svc?.usbManager?.state?.collectAsState()?.value

    LaunchedEffect(Unit) { caps = onRefreshCaps() }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("JACKTOR AUDIO BRIDGE", color = Color(0xFF00E5FF), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Universal Non-Root USB Host + HTTP/SSE Server (Port 8080)", color = Color(0xFF9CA3AF), fontFamily = FontFamily.Monospace, fontSize = 11.sp)

        Column(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF181C22), RoundedCornerShape(8.dp))
                .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("MODE: ${caps.mode.label}", color = Color(0xFF00E676), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text("Shizuku: ${if (caps.shizukuGranted) "GRANTED" else if (caps.shizukuAvailable) "AVAILABLE" else "NOT RUNNING"}", color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            Text("Standard Root: ${if (caps.hasStandardRoot) "YES" else "NO"} | Battery Unrestricted: ${if (caps.batteryUnrestricted) "YES" else "NO"}", color = Color(0xFFD1D5DB), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            Text("USB: ${if (usbState?.connected == true) "${usbState.chipType} @ ${usbState.baudRate} bps" else "DISCONNECTED"}", color = if (usbState?.connected == true) Color(0xFF00E676) else Color(0xFFFF9100), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onConnect) { Text("CONNECT USB", fontFamily = FontFamily.Monospace, fontSize = 11.sp) }

            OutlinedButton(onClick = {
                val active = svc ?: return@OutlinedButton
                scope.launch(Dispatchers.IO) { active.httpServer.testSync() }
            }) { Text("TEST FLASH SYNC", fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onRequestShizuku(); caps = onRefreshCaps() }) { Text("SHIZUKU", fontFamily = FontFamily.Monospace, fontSize = 10.5.sp) }
            OutlinedButton(onClick = { onRequestBattery(); caps = onRefreshCaps() }) { Text("BATTERY", fontFamily = FontFamily.Monospace, fontSize = 10.5.sp) }
            if (caps.hasStandardRoot) {
                OutlinedButton(onClick = {
                    val (_, msg) = PrivilegeManager.applyPort80Forward(8080)
                    BridgeForegroundService.appendLog(msg)
                }) { Text("FWD 80->8080", fontFamily = FontFamily.Monospace, fontSize = 10.5.sp) }
            }
        }

        Text("LIVE LOGS", color = Color(0xFF00E5FF), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).height(200.dp)
                .background(Color(0xFF0B0E14), RoundedCornerShape(8.dp))
                .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(8.dp)).padding(8.dp)
        ) {
            items(logs) { line ->
                Text(line, color = Color(0xFFD1D5DB), fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
        }
    }
}
