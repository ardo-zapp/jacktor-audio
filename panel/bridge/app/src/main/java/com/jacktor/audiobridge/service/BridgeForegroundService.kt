package com.jacktor.audiobridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Context
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.jacktor.audiobridge.server.JacktorBridgeServer
import com.jacktor.audiobridge.usb.UsbSerialManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel

class BridgeForegroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "jacktor_bridge_channel"
        private const val NOTIF_ID = 1001

        private val _logs = MutableStateFlow<List<String>>(emptyList())
        val logs: StateFlow<List<String>> = _logs.asStateFlow()

        @Volatile var activeInstance: BridgeForegroundService? = null
            private set

        fun appendLog(msg: String) {
            _logs.value = (_logs.value + msg).takeLast(80)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null
    private var readerJob: Job? = null

    lateinit var usbManager: UsbSerialManager
        private set
    lateinit var httpServer: JacktorBridgeServer
        private set

    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!usbManager.isAttached()) {
                scope.launch {
                    usbManager.close()
                    appendLog("USB disconnected")
                    stopSelf()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        usbManager = UsbSerialManager(this)
        httpServer = JacktorBridgeServer(this, usbManager, ::appendLog)

        activeInstance = this
        ContextCompat.registerReceiver(this, detachReceiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JacktorBridge::SerialLock").apply {
            acquire()
        }
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Running on port ${httpServer.port}"))
        httpServer.start(8080)
        startUsbReadLoop()
        appendLog("Bridge foreground service started.")
    }

    private fun startUsbReadLoop() {
        readerJob?.cancel()
        readerJob = scope.launch {
            val buf = ByteArray(1024)
            val lineBuilder = java.io.ByteArrayOutputStream()
            while (isActive) {
                if (!usbManager.state.value.connected) {
                    kotlinx.coroutines.delay(250)
                    continue
                }
                val n = httpServer.readTelemetry(buf)
                if (n <= 0) {
                    kotlinx.coroutines.delay(20)
                    continue
                }
                if (n > 0) {
                    for (i in 0 until n) {
                        val c = (buf[i].toInt() and 255).toChar()
                        if (c == '\n') {
                            val line = lineBuilder.toString("UTF-8").trim()
                            lineBuilder.reset()
                            if (line.isNotEmpty()) httpServer.broadcastTelemetryLine(line)
                        } else if (c != '\r') {
                            if (lineBuilder.size() < 65536) lineBuilder.write(c.code) else lineBuilder.reset()
                        }
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        scope.launch {
            if (!usbManager.state.value.connected) {
                usbManager.openFirstSupported().fold(
                    { appendLog("Connected: ${it.chipType} @ ${it.baudRate} bps") },
                    { appendLog("USB: ${it.message}") }
                )
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        unregisterReceiver(detachReceiver)
        scope.cancel()
        httpServer.stop()
        usbManager.close()
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        activeInstance = null
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Jacktor Bridge", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setContentTitle("Jacktor Audio Bridge")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .build()
    }
}
