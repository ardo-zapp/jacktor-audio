package com.jacktor.audiopanel.service

import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.ConnectionMode
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.platform.PlatformClock
import com.jacktor.audiopanel.platform.PlatformContext
import com.jacktor.audiopanel.platform.PlatformLogger
import com.jacktor.audiopanel.repository.AmplifierRepository
import com.jacktor.audiopanel.terminal.TerminalLogFormatter
import io.ktor.client.request.header
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Multiplatform telemetry connection manager:
 * - Primary: Ktor HTTP Server-Sent Events (`action=stream`) against configurable Base URL (`:80`, `:8080`, or LAN IP)
 * - Fallback: Local TCP (`127.0.0.1:7777`) or Unix domain socket via injected `LocalSocketClient`
 */
class TelemetryConnectionManager(
    private val ctx: PlatformContext,
    private val repository: AmplifierRepository
) {
    private val tag = "TelemetryConnMgr"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var connJob: Job? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _statusMessage = MutableStateFlow("Disconnected")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _connectionMode = MutableStateFlow<ConnectionMode?>(null)
    val connectionMode: StateFlow<ConnectionMode?> = _connectionMode.asStateFlow()

    private val _isAmpAlive = MutableStateFlow(false)
    val isAmpAlive: StateFlow<Boolean> = _isAmpAlive.asStateFlow()

    private val _isUsbPresent = MutableStateFlow(false)
    val isUsbPresent: StateFlow<Boolean> = _isUsbPresent.asStateFlow()

    private val _apiBaseUrl = MutableStateFlow(
        ctx.storage.getString("api_base_url", AppConfig.DEFAULT_API_BASE_URL)
    )
    val apiBaseUrl: StateFlow<String> = _apiBaseUrl.asStateFlow()

    private val lastRxMs = MutableStateFlow(0L)
    private var watchdog: Job? = null
    private var needsInitialRtcSync = true
    private var lastRtcCheckMs = 0L
    private var lastRtcSyncAttemptMs = 0L

    companion object {
        private const val RTC_CHECK_INTERVAL_MS = 300_000L // 5 minutes
        private const val RTC_SYNC_COOLDOWN_MS = 60_000L   // 1 minute cooldown between writes
    }

    private fun invalidateTelemetry() {
        _isAmpAlive.value = false
        _isUsbPresent.value = false
        repository.markStale()
    }

    fun updateApiBaseUrl(newUrl: String) {
        val cleaned = newUrl.trim().trimEnd('/').ifEmpty { AppConfig.DEFAULT_API_BASE_URL }
        ctx.storage.putString("api_base_url", cleaned)
        _apiBaseUrl.value = cleaned
        refreshConnection()
    }

    fun start() {
        if (connJob?.isActive == true) return
        watchdog?.cancel()
        watchdog = scope.launch {
            while (isActive) {
                delay(250)
                if (_isAmpAlive.value && PlatformClock.nowMs() - lastRxMs.value > 5000L) {
                    invalidateTelemetry()
                }
            }
        }
        connJob = scope.launch {
            var triedDefault = false
            while (isActive) {
                val base = _apiBaseUrl.value.trimEnd('/')
                try {
                    _statusMessage.value = "Connecting $base..."
                    if (!triedDefault && ctx.sessionStore.getAuthToken(base) == null &&
                        base in listOf(AppConfig.DEFAULT_API_BASE_URL, AppConfig.DEFAULT_BRIDGE_BASE_URL)) {
                        triedDefault = !ctx.sessionStore.login(ctx.httpClient, base, AppConfig.DEFAULT_USERNAME, AppConfig.DEFAULT_PASSWORD)
                    }
                    connectSse(base)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PlatformLogger.d(tag, "SSE error: ${e.message}")
                    _isConnected.value = false
                }

                if (!isActive) break
                _isConnected.value = false
                _connectionMode.value = null
                if (base == AppConfig.DEFAULT_API_BASE_URL && ctx.socketClient.isSupported) {
                    try {
                        _statusMessage.value = "Fallback TCP :${AppConfig.DEFAULT_SERIAL_BRIDGE_PORT}..."
                        connectTcpFallback()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        PlatformLogger.d(tag, "TCP fallback error: ${e.message}")
                    }
                }

                if (!isActive) break
                _isConnected.value = false
                _connectionMode.value = null
                delay(1500)
            }
        }
    }

    fun refreshConnection() {
        stop()
        start()
    }

    fun stop() {
        watchdog?.cancel()
        invalidateTelemetry()
        connJob?.cancel()
        connJob = null
        _isConnected.value = false
        _connectionMode.value = null
    }

    private suspend fun connectSse(baseUrl: String) {
        val url = "$baseUrl/cgi-bin/jacktor-api?action=stream"
        val token = ctx.sessionStore.getAuthToken(baseUrl)
        ctx.httpClient.prepareGet(url) {
            header("Accept", "text/event-stream")
            header("Cache-Control", "no-cache")
            if (!token.isNullOrBlank()) header("X-Jacktor-Token", token)
        }.execute { response ->
            if (response.status.value == 401 || response.headers["Content-Type"]?.startsWith("text/plain") == true) {
                ctx.sessionStore.clearAuthToken(baseUrl)
                error("Session expired. Sign in from Settings.")
            }
            if (!response.status.isSuccess()) {
                _statusMessage.value = "HTTP ${response.status.value}"
                throw IllegalStateException("SSE HTTP ${response.status.value}")
            }
            _isConnected.value = true
            _connectionMode.value = ConnectionMode.API_SSE
            _statusMessage.value = "SSE Connected"
            needsInitialRtcSync = true
            val channel = response.bodyAsChannel()
            while (currentCoroutineContext().isActive && !channel.isClosedForRead) {
                val line = withTimeoutOrNull(8000) { channel.readLine() } ?: break
                handleIncomingLine(line)
            }
        }
    }

    private suspend fun connectTcpFallback() {
        val host = ctx.storage.getString("sb_tcp_host", AppConfig.DEFAULT_SERIAL_BRIDGE_HOST)
        val port = ctx.storage.getInt("sb_tcp_port", AppConfig.DEFAULT_SERIAL_BRIDGE_PORT)
        ctx.socketClient.readTcpLines(host, port).collect { line ->
            if (!_isConnected.value) {
                needsInitialRtcSync = true
            }
            _isConnected.value = true
            _connectionMode.value = ConnectionMode.SERIAL_BRIDGE_TCP
            _statusMessage.value = "TCP :$port"
            handleIncomingLine(line)
        }
    }

    private fun handleIncomingLine(rawLine: String) {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":")) return
        val payload = if (trimmed.startsWith("data:")) trimmed.removePrefix("data:").trim() else trimmed
        val sawTelemetry = repository.processRawStreamLine(payload)
        if (!sawTelemetry) return
        val nowMs = PlatformClock.nowMs()
        lastRxMs.value = nowMs
        _isAmpAlive.value = true
        _isUsbPresent.value = true
        maybeAutoSyncRtc(repository.slowData.value.time, nowMs)
    }

    private fun maybeAutoSyncRtc(espIsoTime: String?, nowMs: Long) {
        if (!needsInitialRtcSync && (nowMs - lastRtcCheckMs) < RTC_CHECK_INTERVAL_MS) return
        if (espIsoTime.isNullOrBlank()) return
        lastRtcCheckMs = nowMs
        val panelLocalEpoch = (nowMs / 1000L) + PlatformClock.localOffsetSeconds()
        val (shouldSync, diffSec) = TerminalLogFormatter.shouldAutoSyncRtc(panelLocalEpoch, espIsoTime)
        if (!shouldSync) {
            needsInitialRtcSync = false
            return
        }
        if (lastRtcSyncAttemptMs > 0L && (nowMs - lastRtcSyncAttemptMs) < RTC_SYNC_COOLDOWN_MS) {
            return
        }
        lastRtcSyncAttemptMs = nowMs
        needsInitialRtcSync = false
        val msg = if (diffSec != null) {
            "Auto-sync RTC Panel -> ESP32 (drift=${diffSec}s, epoch=$panelLocalEpoch)"
        } else {
            "Auto-sync RTC Panel -> ESP32 (epoch=$panelLocalEpoch)"
        }
        PlatformLogger.i(tag, msg)
        repository.logRtcSyncInfo(msg)
        sendCommand("{\"type\":\"cmd\",\"cmd\":{\"rtc_set_epoch\":$panelLocalEpoch}}")
    }

    fun syncRtcNow(): Boolean {
        val nowMs = PlatformClock.nowMs()
        val panelLocalEpoch = (nowMs / 1000L) + PlatformClock.localOffsetSeconds()
        if (panelLocalEpoch < 1767225600L) {
            return false // Panel clock invalid (< 2026-01-01)
        }
        lastRtcSyncAttemptMs = nowMs
        needsInitialRtcSync = false
        val msg = "Manual RTC sync Panel -> ESP32 (epoch=$panelLocalEpoch)"
        PlatformLogger.i(tag, msg)
        repository.logRtcSyncInfo(msg)
        sendCommand("{\"type\":\"cmd\",\"cmd\":{\"rtc_set_epoch\":$panelLocalEpoch}}")
        return true
    }

    fun setRootChannel(channel: RootChannel) {
        if (channel.endpoint != _apiBaseUrl.value || channel.mode !in 0..3) return
        scope.launch {
            try {
                submitPanelAction(channel.endpoint, "channel_mode", "mode", channel.mode.toString())
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "Channel update failed"
            }
        }
    }

    private suspend fun submitPanelAction(base: String, action: String, key: String, value: String) {
        val token = ctx.sessionStore.getAuthToken(base) ?: error("Sign in from Settings")
        val res = ctx.httpClient.submitForm("$base/cgi-bin/jacktor-api", parameters {
            append("action", action)
            append(key, value)
        }) { header("X-Jacktor-Token", token) }
        if (!res.status.isSuccess() || TelemetryParser.parsePanelStatus(res.bodyAsText())?.success != true) {
            error("Command rejected by panel")
        }
    }

    fun sendCommand(rawCommand: String) {
        val base = _apiBaseUrl.value
        repository.recordTxCommand(rawCommand)
        scope.launch {
            try {
                if (_connectionMode.value == ConnectionMode.SERIAL_BRIDGE_TCP && base == AppConfig.DEFAULT_API_BASE_URL) {
                    val host = ctx.storage.getString("sb_tcp_host", AppConfig.DEFAULT_SERIAL_BRIDGE_HOST)
                    val port = ctx.storage.getInt("sb_tcp_port", AppConfig.DEFAULT_SERIAL_BRIDGE_PORT)
                    if (!ctx.socketClient.sendTcpLine(host, port, rawCommand)) error("TCP command failed")
                    return@launch
                }
                submitPanelAction(base, "amp_cmd", "cmd", rawCommand)
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "Command failed"
            }
        }
    }
}
