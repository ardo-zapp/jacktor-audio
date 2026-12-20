package com.jacktor.audiopanel.service

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import kotlinx.coroutines.async
import com.jacktor.audiopanel.model.TelemetryPacket
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.repository.AmplifierRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * TelemetryConnectionManager handles real-time full-duplex communication with the ESP32 amplifier
 * through the native `serial-bridge` multiplexer daemon (TCP 127.0.0.1:7777 or Unix Socket).
 */
class TelemetryConnectionManager(
    private val context: Context,
    private val repository: AmplifierRepository? = null
) {

    private val TAG = "TelemetryConnMgr"

    enum class ConnectionMode {
        JACKTOR_API,        // Connect to native jacktor-api SSE streaming (http://127.0.0.1/cgi-bin/jacktor-api?action=stream)
        SERIAL_BRIDGE_UNIX, // Direct Unix socket fallback (/data/local/tmp/jacktor_telemetry.sock)
        SERIAL_BRIDGE_TCP   // Direct TCP fallback (127.0.0.1:7777)
    }

    private val prefs = context.getSharedPreferences("JacktorPanelPrefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var connectionJob: Job? = null
    private var heartbeatJob: Job? = null

    @Volatile
    private var activeInputStream: InputStream? = null

    @Volatile
    private var activeOutputStream: OutputStream? = null

    private var tcpSocket: Socket? = null
    private var unixSocket: LocalSocket? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _isUsbPresent = MutableStateFlow(SerialBridgeShell.checkUsbHardwarePresent())
    val isUsbPresent: StateFlow<Boolean> = _isUsbPresent.asStateFlow()

    private val _isAmpAlive = MutableStateFlow(false)
    val isAmpAlive: StateFlow<Boolean> = _isAmpAlive.asStateFlow()

    private val _telemetryFlow = MutableSharedFlow<TelemetryPacket>(
        replay = 2,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val telemetryFlow: SharedFlow<TelemetryPacket> = _telemetryFlow.asSharedFlow()

    private val _statusMessage = MutableStateFlow("Connecting to Jacktor API...")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _connectionMode = MutableStateFlow<ConnectionMode?>(null)
    val connectionMode: StateFlow<ConnectionMode?> = _connectionMode.asStateFlow()

    @Volatile
    private var lastPacketReceivedTimestampMs: Long = 0L

    @Volatile private var generation = 0L
    @Volatile private var attempt = 0L
    private var activeHttp: java.net.HttpURLConnection? = null
    private val txLock = Any()

    val tcpHost: String
        get() = prefs.getString("sb_tcp_host", "127.0.0.1")?.trim()?.ifEmpty { "127.0.0.1" } ?: "127.0.0.1"

    val tcpPort: Int
        get() = prefs.getInt("sb_tcp_port", 7777).let { if (it in 1..65535) it else 7777 }

    val unixSocketPath: String
        get() = prefs.getString("sb_unix_socket", "/data/local/tmp/jacktor_telemetry.sock")
            ?: "/data/local/tmp/jacktor_telemetry.sock"

    val preferredMode: ConnectionMode
        get() {
            val saved = prefs.getString("sb_app_conn_mode", "API") ?: "API"
            return when {
                saved.contains("UNIX", ignoreCase = true) -> ConnectionMode.SERIAL_BRIDGE_UNIX
                saved.contains("TCP", ignoreCase = true) -> ConnectionMode.SERIAL_BRIDGE_TCP
                else -> ConnectionMode.JACKTOR_API
            }
        }

    init {
        connectToSerialBridge()
    }

    private fun ensureBridgeDaemonRunning() {
        try {
            Runtime.getRuntime().exec(
                arrayOf(
                    "su", "-c",
                    "/data/adb/modules/jacktor-audio-framework/system/bin/jacktor-api serial_bridge_control start >/dev/null 2>&1 || serial-bridge start >/dev/null 2>&1"
                )
            )
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun connectToSerialBridge() {
        val owner = ++generation
        ++attempt
        connectionJob?.cancel()
        heartbeatJob?.cancel()
        closeSocketsOnly()

        connectionJob = scope.launch {
            var failCount = 0

            while (isActive && owner == generation) {
                if (isMaintenanceMode()) {
                    _isConnected.value = false
                    _statusMessage.value = "MAINTENANCE: Firmware update in progress..."
                    delay(3000)
                    continue
                }

                val modeToTry = if (failCount > 0 && failCount % 3 == 0) {
                    if (preferredMode == ConnectionMode.JACKTOR_API) {
                        ConnectionMode.SERIAL_BRIDGE_UNIX
                    } else {
                        ConnectionMode.JACKTOR_API
                    }
                } else {
                    preferredMode
                }

                val id = synchronized(this@TelemetryConnectionManager) {
                    if (owner != generation) return@launch
                    _connectionMode.value = modeToTry
                    ++attempt
                }
                val success = connectAndRead(modeToTry, id)
                if (owner != generation) return@launch
                if (!success) {
                    failCount++
                    if (failCount == 1 || failCount % 4 == 0) {
                        ensureBridgeDaemonRunning()
                    }
                    delay(1000)
                } else {
                    failCount = 0
                    delay(500)
                }
            }
        }
    }

    private suspend fun connectAndRead(mode: ConnectionMode, id: Long): Boolean {
        var http: java.net.HttpURLConnection? = null
        var tcp: Socket? = null
        var unix: LocalSocket? = null
        return try {
            val stream = when (mode) {
                ConnectionMode.JACKTOR_API -> {
                    val conn = java.net.URL("http://localhost/cgi-bin/jacktor-api?action=stream")
                        .openConnection() as java.net.HttpURLConnection
                    http = conn
                    conn.connectTimeout = 3000
                    conn.readTimeout = 8000
                    conn.setRequestProperty("Accept", "text/event-stream")
                    PanelSession.authorize(conn)
                    if (conn.responseCode != 200 || conn.contentType?.startsWith("text/event-stream") != true) {
                        PanelSession.invalidate()
                        return false
                    }
                    conn.inputStream
                }
                ConnectionMode.SERIAL_BRIDGE_TCP -> {
                    val socket = Socket()
                    tcp = socket
                    socket.connect(InetSocketAddress(tcpHost, tcpPort), 2500)
                    socket.soTimeout = 8000
                    socket.tcpNoDelay = true
                    socket.keepAlive = true
                    socket.getInputStream()
                }
                ConnectionMode.SERIAL_BRIDGE_UNIX -> {
                    val socket = LocalSocket()
                    unix = socket
                    socket.connect(LocalSocketAddress(unixSocketPath, LocalSocketAddress.Namespace.FILESYSTEM))
                    socket.soTimeout = 8000
                    socket.inputStream
                }
            }
            synchronized(this) {
                if (id != attempt) return false
                tcpSocket = tcp
                unixSocket = unix
                activeHttp = http
                activeInputStream = stream
                activeOutputStream = tcp?.getOutputStream() ?: unix?.outputStream
                lastPacketReceivedTimestampMs = 0L
                _isConnected.value = true
                _statusMessage.value = "ONLINE via $mode"
                startHeartbeatLoop(id)
                if (http == null) sendInitialHandshake()
            }
            val reader = stream.bufferedReader()
            var received = false
            while (id == attempt && kotlinx.coroutines.currentCoroutineContext().isActive) {
                val line = reader.readLine() ?: break
                if (http != null && !line.startsWith("data:")) continue
                val raw = if (http == null) line else line.substring(5).trim()
                val packet = TelemetryParser.parseLine(raw) ?: continue
                synchronized(this) {
                    if (id != attempt) return false
                    received = true
                    if (packet.rt != null || packet.hz1 != null) {
                        lastPacketReceivedTimestampMs = System.currentTimeMillis()
                        _isAmpAlive.value = true
                    }
                    repository?.processPacket(packet)
                    _telemetryFlow.tryEmit(packet)
                }
            }
            received
        } catch (e: Exception) {
            if (id == attempt) Log.w(TAG, "Transport failed: "+e.message)
            false
        } finally {
            synchronized(this) {
                if (id == attempt) {
                    ++attempt
                    heartbeatJob?.cancel()
                    closeSocketsOnly()
                    _statusMessage.value = "Offline — reconnecting"
                }
            }
            runCatching { tcp?.close() }
            runCatching { unix?.close() }
            http?.disconnect()
        }
    }

    private fun sendInitialHandshake() {
        writeRawLine("{\"type\":\"ping\"}")
        writeRawLine("{\"type\":\"analyzer\",\"cmd\":\"get\"}")
        writeRawLine("{\"type\":\"get_commands\"}")
    }

    private fun updateDetailedStatusMessage(usbPresent: Boolean, ampAlive: Boolean) {
        if (!_isConnected.value) {
            val target = if (_connectionMode.value == ConnectionMode.SERIAL_BRIDGE_UNIX) unixSocketPath else "$tcpHost:$tcpPort"
            _statusMessage.value = "OFFLINE — serial-bridge ($target) disconnected"
            return
        }

        val transport = when (_connectionMode.value) {
            ConnectionMode.JACKTOR_API -> "SSE"
            ConnectionMode.SERIAL_BRIDGE_UNIX -> "UNIX"
            else -> "TCP"
        }
        _statusMessage.value = when {
            usbPresent && ampAlive -> "ONLINE — Bridge: $transport | USB: OK | Amp: Active"
            usbPresent && !ampAlive -> "WARN — Bridge: $transport | USB: OK | Amp: No Ping / Off"
            !usbPresent -> "WARN — Bridge: $transport | USB: Disconnected | Amp: Offline"
            else -> "ONLINE via serial-bridge $transport"
        }
    }

    private fun startHeartbeatLoop(id: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && id == attempt && _isConnected.value) {
                val now = System.currentTimeMillis()
                val usbPresent = SerialBridgeShell.checkUsbHardwarePresent()
                synchronized(this@TelemetryConnectionManager) {
                    if (id != attempt) return@launch
                    _isUsbPresent.value = usbPresent



                    // Evaluate whether the MCU has responded within timeout window
                    val timeSinceLast = if (lastPacketReceivedTimestampMs > 0L) now - lastPacketReceivedTimestampMs else Long.MAX_VALUE
                    val ampAlive = usbPresent && (timeSinceLast <= 3500L)
                    val prevAlive = _isAmpAlive.value
                    _isAmpAlive.value = ampAlive

                    if (prevAlive && !ampAlive) {
                        // ESP32 turned off, disconnected, or reset button pressed
                        repository?.markStale()
                    } else if (!prevAlive && ampAlive) {
                        // ESP32 rebooted or reconnected
                        repository?.resetMcuSession()
                    }

                    updateDetailedStatusMessage(usbPresent, ampAlive)
                }
                if (id == attempt && activeOutputStream != null) writeRawLine("{\"type\":\"ping\"}")

                delay(1500)
            }
        }
    }

    private fun isMaintenanceMode(): Boolean {
        return File("/data/local/tmp/jacktor_flashing.lock").exists()
    }

    private fun writeRawLine(cmd: String): Boolean {
        val out = activeOutputStream ?: return false
        if (!_isConnected.value) return false
        return try {
            val clean = cmd.trim()
            if (clean.isEmpty()) return false
            val payload = (clean + "\n").toByteArray(Charsets.UTF_8)
            synchronized(txLock) {
                out.write(payload)
                out.flush()
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "TX failed: ${e.message}")
            false
        }
    }

    fun sendCommand(jsonCommand: String): kotlinx.coroutines.Deferred<Boolean> {
        val id = attempt
        return scope.async {
            val clean = jsonCommand.trim()
            if (clean.isEmpty() || id != attempt || !_isConnected.value) return@async false
            val sent = if (activeOutputStream != null) writeRawLine(clean) else {
                val result = com.jacktor.audiopanel.JacktorApiBridge.execute("amp_cmd", mapOf("cmd" to clean))
                if (result?.optBoolean("authenticated", true) == false) PanelSession.invalidate()
                result?.optBoolean("success", false) == true
            }
            if (!sent && id == attempt) _statusMessage.value = "Command delivery failed"
            sent
        }
    }

    private fun closeSocketsOnly() {
        _isConnected.value = false
        _isAmpAlive.value = false
        repository?.markStale()
        activeHttp?.disconnect()
        activeHttp = null
        activeInputStream = null
        activeOutputStream = null
        try {
            tcpSocket?.close()
        } catch (_: Exception) {
        }
        tcpSocket = null

        try {
            unixSocket?.close()
        } catch (_: Exception) {
        }
        unixSocket = null
    }

    @Synchronized
    fun disconnect() {
        ++generation
        ++attempt
        connectionJob?.cancel()
        heartbeatJob?.cancel()
        closeSocketsOnly()
        _isConnected.value = false
        _isAmpAlive.value = false
        _connectionMode.value = null
        _statusMessage.value = "Disconnected"
    }

    fun refreshConnection() {
        connectToSerialBridge()
    }
}
