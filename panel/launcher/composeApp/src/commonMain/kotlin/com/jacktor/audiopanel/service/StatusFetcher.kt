package com.jacktor.audiopanel.service

import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.AudioDacStatus
import com.jacktor.audiopanel.model.FlashProgressState
import com.jacktor.audiopanel.model.SerialBridgeStatus
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.platform.PlatformClock
import com.jacktor.audiopanel.platform.PlatformContext
import com.jacktor.audiopanel.platform.PlatformLogger
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.http.parameters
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
 * Prevents `FirmwareFlashDialog` from re-opening on lingering `done`/`error`
 * responses from `/tmp/jacktor_flash_status.json` (which `jacktor-api` retains for 5s).
 */
class FlashDialogLatch {
    private var waitForNextActiveFlash = false

    fun onDismiss() {
        waitForNextActiveFlash = true
    }

    fun resolve(current: FlashProgressState, incoming: FlashProgressState): FlashProgressState {
        if (incoming.active) {
            waitForNextActiveFlash = false
            return incoming.copy(percent = incoming.percent.coerceIn(0, 100))
        }
        if (waitForNextActiveFlash) {
            if (incoming.phase == "idle") {
                waitForNextActiveFlash = false
            }
            return FlashProgressState()
        }
        if (incoming.phase == "idle") {
            // Keep done/error visible until user or dialog countdown explicitly dismisses it.
            if (current.phase == "done" || current.phase == "error") {
                return current
            }
            return FlashProgressState()
        }
        return incoming.copy(percent = incoming.percent.coerceIn(0, 100))
    }
}

/**
 * Multiplatform status poller using Ktor Client + kotlinx.serialization.
 * Switches automatically between 1s flash_status / 3s status polling and 250ms active flash_status polling.
 */
class StatusFetcher(private val ctx: PlatformContext) {

    private val tag = "StatusFetcher"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var fetchJob: Job? = null

    private val _serialBridgeStatus = MutableStateFlow<SerialBridgeStatus?>(null)
    val serialBridgeStatus: StateFlow<SerialBridgeStatus?> = _serialBridgeStatus.asStateFlow()

    private val _rootChannel = MutableStateFlow<RootChannel?>(null)
    val rootChannel = _rootChannel.asStateFlow()

    private val _audioDacStatus = MutableStateFlow<AudioDacStatus?>(null)
    val audioDacStatus: StateFlow<AudioDacStatus?> = _audioDacStatus.asStateFlow()

    private val _panelIp = MutableStateFlow<String?>(null)
    val panelIp: StateFlow<String?> = _panelIp.asStateFlow()

    private val _flashProgress = MutableStateFlow(FlashProgressState())
    val flashProgress: StateFlow<FlashProgressState> = _flashProgress.asStateFlow()

    private val _stayOnMode = MutableStateFlow(
        if (ctx.storage.getBoolean("stay_on_standby", false)) "always" else "auto"
    )
    val stayOnMode: StateFlow<String> = _stayOnMode.asStateFlow()

    private val flashLatch = FlashDialogLatch()

    private fun baseUrl(): String =
        ctx.storage.getString("api_base_url", AppConfig.DEFAULT_API_BASE_URL).trimEnd('/')

    fun dismissFlashDialog() {
        flashLatch.onDismiss()
        _flashProgress.value = FlashProgressState()
    }

    fun dismissFlashError() {
        dismissFlashDialog()
    }

    fun setStayOnAlways(alwaysOn: Boolean, isPowerVerifiedOn: Boolean = false) {
        val targetMode = if (alwaysOn) "always" else "auto"
        _stayOnMode.value = targetMode
        ctx.storage.putBoolean("stay_on_standby", alwaysOn)
        scope.launch {
            var synced = false
            try {
                val base = baseUrl()
                val token = ctx.sessionStore.getAuthToken(base)
                if (!token.isNullOrBlank()) {
                    val res = ctx.httpClient.submitForm("$base/cgi-bin/jacktor-api", parameters {
                        append("action", "apply_tweak")
                        append("tweak", "stayon")
                        append("val", targetMode)
                    }) {
                        header("X-Jacktor-Token", token)
                    }
                    synced = res.status.isSuccess()
                }
            } catch (e: Exception) {
                PlatformLogger.d(tag, "Failed to update stayon via API: ${e.message}")
            }
            if (!synced && ctx.deviceController.supportsRootShell) {
                val lockOn = alwaysOn || isPowerVerifiedOn
                val cmd = buildString {
                    append("printf '%s\\n' '$targetMode' > /data/adb/modules/jacktor-audio-framework/config/stay_on_mode 2>/dev/null || true; ")
                    if (lockOn) {
                        append("svc power stayon true 2>/dev/null; settings put global stay_on_while_plugged_in 7 2>/dev/null; settings put system screen_off_timeout 2147483647 2>/dev/null")
                    } else {
                        append("svc power stayon false 2>/dev/null; settings put global stay_on_while_plugged_in 0 2>/dev/null; settings put system screen_off_timeout 60000 2>/dev/null")
                    }
                }
                ctx.deviceController.runShellCommand(cmd)
            }
        }
    }

    fun start() {
        fetchJob?.cancel()
        fetchJob = scope.launch {
            var tick = 0
            fetchStatus()
            while (isActive) {
                val cur = _flashProgress.value
                if (cur.active) {
                    delay(250)
                    if (isActive) fetchFlashStatusFast()
                } else {
                    delay(1000)
                    if (!isActive) break
                    tick++
                    // Poll lightweight flash_status every 1s so FirmwareFlashDialog pops up immediately.
                    fetchFlashStatusFast()
                    if (tick % 3 == 0 && !_flashProgress.value.active) {
                        fetchStatus()
                    }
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
        _flashProgress.value = flashLatch.resolve(_flashProgress.value, incoming)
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
        var channel: RootChannel? = null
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
                    // Native profiles advertise channel_mode. The USB Host Bridge does not.
                    if (!token.isNullOrBlank() && base == baseUrl()) {
                        channel = parsed.channelMode?.takeIf { it in 0..3 }?.let { RootChannel(base, it) }
                    }
                    parsed.tweaks?.let { tw ->
                        val resolved = if (tw.stayOnMode.equals("always", ignoreCase = true) || tw.stayon == 1) {
                            "always"
                        } else {
                            "auto"
                        }
                        _stayOnMode.value = resolved
                        ctx.storage.putBoolean("stay_on_standby", resolved == "always")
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

        _rootChannel.value = channel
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
