package com.jacktor.audiopanel.service

import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.AudioDacStatus
import com.jacktor.audiopanel.model.FlashProgressState
import com.jacktor.audiopanel.model.SerialBridgeStatus
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.platform.PlatformClock
import com.jacktor.audiopanel.platform.PlatformContext
import com.jacktor.audiopanel.platform.PlatformLogger
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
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
 * Multiplatform status poller using Ktor Client + kotlinx.serialization.
 * Switches automatically between 2.5s status polling and 250ms flash_status polling.
 */
class StatusFetcher(private val ctx: PlatformContext) {

    private val tag = "StatusFetcher"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var fetchJob: Job? = null

    private val _serialBridgeStatus = MutableStateFlow<SerialBridgeStatus?>(null)
    val serialBridgeStatus: StateFlow<SerialBridgeStatus?> = _serialBridgeStatus.asStateFlow()

    private val _audioDacStatus = MutableStateFlow<AudioDacStatus?>(null)
    val audioDacStatus: StateFlow<AudioDacStatus?> = _audioDacStatus.asStateFlow()

    private val _panelIp = MutableStateFlow<String?>(null)
    val panelIp: StateFlow<String?> = _panelIp.asStateFlow()

    private val _flashProgress = MutableStateFlow(FlashProgressState())
    val flashProgress: StateFlow<FlashProgressState> = _flashProgress.asStateFlow()

    private var flashDoneShownAtMs = 0L

    private fun baseUrl(): String =
        ctx.storage.getString("api_base_url", AppConfig.DEFAULT_API_BASE_URL).trimEnd('/')

    fun dismissFlashError() {
        val cur = _flashProgress.value
        if (!cur.active && cur.phase == "error") {
            _flashProgress.value = FlashProgressState()
        }
    }

    fun start() {
        fetchJob?.cancel()
        fetchJob = scope.launch {
            fetchStatus()
            while (isActive) {
                val cur = _flashProgress.value
                if (cur.active) {
                    delay(250)
                    if (isActive) fetchFlashStatusFast()
                } else {
                    if (cur.phase == "done" && flashDoneShownAtMs > 0L &&
                        PlatformClock.nowMs() - flashDoneShownAtMs >= 2500L
                    ) {
                        _flashProgress.value = FlashProgressState()
                        flashDoneShownAtMs = 0L
                    }
                    delay(2500)
                    if (isActive) fetchStatus()
                }
            }
        }
    }

    fun stop() {
        fetchJob?.cancel()
        fetchJob = null
    }

    private fun applyFlashProgress(incoming: FlashProgressState?) {
        if (incoming == null) return
        val prev = _flashProgress.value
        if (!incoming.active && incoming.phase == "idle") {
            if (prev.phase == "done" && flashDoneShownAtMs > 0L &&
                PlatformClock.nowMs() - flashDoneShownAtMs < 2500L
            ) return
            if (prev.phase == "error") return
            if (prev.active || prev.phase != "idle") {
                _flashProgress.value = FlashProgressState()
            }
            return
        }
        if (incoming.phase == "done" && prev.phase != "done") {
            flashDoneShownAtMs = PlatformClock.nowMs()
        }
        _flashProgress.value = incoming.copy(percent = incoming.percent.coerceIn(0, 100))
    }

    private suspend fun fetchFlashStatusFast() {
        try {
            val url = "${baseUrl()}/cgi-bin/jacktor-api?action=flash_status"
            val token = ctx.sessionStore.getAuthToken(baseUrl())
            val res = ctx.httpClient.get(url) {
                if (!token.isNullOrBlank()) header("X-Jacktor-Token", token)
            }
            if (res.status.isSuccess()) {
                val parsed = TelemetryParser.parsePanelStatus(res.bodyAsText())
                if (parsed?.success == true) {
                    applyFlashProgress(parsed.flashProgress)
                }
            }
        } catch (_: Exception) {
        }
    }

    private suspend fun fetchStatus() {
        var apiFetched = false
        try {
            val base = baseUrl()
            val url = "$base/cgi-bin/jacktor-api?action=status"
            val token = ctx.sessionStore.getAuthToken(base)
            val res = ctx.httpClient.get(url) {
                if (!token.isNullOrBlank()) header("X-Jacktor-Token", token)
            }
            if (res.status.isSuccess()) {
                val parsed = TelemetryParser.parsePanelStatus(res.bodyAsText())
                if (parsed?.success == true) {
                    applyFlashProgress(parsed.flashProgress)
                    parsed.ip?.takeIf { it.isNotEmpty() && !it.startsWith("127.") }?.let {
                        _panelIp.value = it
                    }
                    parsed.dac?.let { _audioDacStatus.value = it }
                    parsed.serialBridge?.let { sb ->
                        val hasUsb = baseUrl() == AppConfig.DEFAULT_API_BASE_URL && ctx.socketClient.checkUsbHardwarePresent(sb.hwPort)
                        _serialBridgeStatus.value = if (hasUsb && sb.hwExists == 0) sb.copy(hwExists = 1) else sb
                        apiFetched = true
                    }
                }
            }
        } catch (e: Exception) {
            PlatformLogger.d(tag, "API status unavailable: ${e.message}")
        }

        if (!apiFetched && baseUrl() == AppConfig.DEFAULT_API_BASE_URL && ctx.socketClient.isSupported) {
            val sb = ctx.socketClient.querySerialBridgeStatus()
            if (sb != null) {
                val hasUsb = baseUrl() == AppConfig.DEFAULT_API_BASE_URL && ctx.socketClient.checkUsbHardwarePresent(sb.hwPort)
                _serialBridgeStatus.value = if (hasUsb && sb.hwExists == 0) sb.copy(hwExists = 1) else sb
                apiFetched = true
            }
        }
        if (!apiFetched) _serialBridgeStatus.value = null
    }
}
