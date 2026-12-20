package com.jacktor.audiopanel.repository

import com.jacktor.audiopanel.model.NvsSettings
import com.jacktor.audiopanel.model.RealtimeTelemetry
import com.jacktor.audiopanel.model.SetupLogLine
import com.jacktor.audiopanel.model.SetupTerminalState
import com.jacktor.audiopanel.model.SmpsData
import com.jacktor.audiopanel.model.SlowTelemetry
import com.jacktor.audiopanel.model.TelemetryPacket
import com.jacktor.audiopanel.model.TempScannedSensor
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.platform.PlatformClock
import com.jacktor.audiopanel.platform.PlatformLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure Kotlin Multiplatform telemetry repository.
 * Preserves:
 * - dynamic `total_steps` from setup_progress / setup_report packets
 * - auto-close of "Executing step..." on setup_report completion
 * - partial merge of `rt` vs `hz1` thermal readings with 5s hold-last-valid grace period
 */
class AmplifierRepository {

    companion object {
        private const val DEFAULT_TOTAL_SETUP_STEPS = 5
        private const val TEMP_HOLD_GRACE_MS = 5000L
        private const val TAG = "JacktorTerminal"
    }

    private val _realtimeData = MutableStateFlow(RealtimeTelemetry())
    val realtimeData: StateFlow<RealtimeTelemetry> = _realtimeData.asStateFlow()

    private val _spectrumBands = MutableStateFlow(IntArray(32))
    val spectrumBands: StateFlow<IntArray> = _spectrumBands.asStateFlow()

    private val _slowData = MutableStateFlow(SlowTelemetry())
    val slowData: StateFlow<SlowTelemetry> = _slowData.asStateFlow()

    private val _nvsSettings = MutableStateFlow(NvsSettings())
    val nvsSettings: StateFlow<NvsSettings> = _nvsSettings.asStateFlow()

    private val _scannedTempSensors = MutableStateFlow<List<TempScannedSensor>>(emptyList())
    val scannedTempSensors: StateFlow<List<TempScannedSensor>> = _scannedTempSensors.asStateFlow()

    private val _isPowerOn = MutableStateFlow(false)
    val isPowerOn: StateFlow<Boolean> = _isPowerOn.asStateFlow()

    private val _setupState = MutableStateFlow(SetupTerminalState())
    val setupState: StateFlow<SetupTerminalState> = _setupState.asStateFlow()

    private val _stale = MutableStateFlow(true)
    val stale: StateFlow<Boolean> = _stale.asStateFlow()

    private var nextLogId = 1L
    private var totalSetupSteps = DEFAULT_TOTAL_SETUP_STEPS
    private var lastKnownPower: Boolean? = null
    private var lastKnownInitializing = false
    private var latestTimeStr = "00:00:00"
    private var powerOnCommandTimestampMs = 0L
    private var hasSeenMcuPowerConfirm = false

    private var lastValidHeatC: Float? = null
    private var lastValidHeatCAtMs = 0L
    private var lastValidHeatAb: Float? = null
    private var lastValidHeatAbAtMs = 0L
    private var lastValidHeatD: Float? = null
    private var lastValidHeatDAtMs = 0L
    private var lastValidHeatSmps: Float? = null
    private var lastValidHeatSmpsAtMs = 0L

    private fun resolveTemp(incoming: Float?, lastVal: Float?, lastAtMs: Long, nowMs: Long): Pair<Float?, Long> {
        if (incoming != null && incoming.isFinite() && incoming > -55f && incoming < 125f) {
            return incoming to nowMs
        }
        if (lastVal != null && lastAtMs > 0L && (nowMs - lastAtMs) < TEMP_HOLD_GRACE_MS) {
            return lastVal to lastAtMs
        }
        return null to 0L
    }

    private fun resetTempCache() {
        lastValidHeatC = null; lastValidHeatCAtMs = 0L
        lastValidHeatAb = null; lastValidHeatAbAtMs = 0L
        lastValidHeatD = null; lastValidHeatDAtMs = 0L
        lastValidHeatSmps = null; lastValidHeatSmpsAtMs = 0L
    }

    private fun currentTimeBadge(): String {
        val raw = _slowData.value.time ?: latestTimeStr
        val tIdx = raw.indexOf('T')
        if (tIdx >= 0 && raw.length >= tIdx + 9) {
            return raw.substring(tIdx + 1, tIdx + 9)
        }
        return latestTimeStr
    }

    fun markStale() {
        _stale.value = true
        resetTempCache()
        _realtimeData.value = RealtimeTelemetry()
        _spectrumBands.value = IntArray(_spectrumBands.value.size)
        _slowData.value = _slowData.value.copy(
            smps = null, heatC = null, heatAb = null, heatD = null, heatSmps = null,
            thermal = null, bt = null, rtcC = null, nvs = null,
            vStby = Float.NaN, vVdd = Float.NaN, vEsp = Float.NaN
        )
    }

    fun clearAlertsAndErrors() {
        val cur = _slowData.value
        if (cur.errors.isNotEmpty() || cur.warnings.isNotEmpty()) {
            _slowData.value = cur.copy(errors = emptyList(), warnings = emptyList())
            PlatformLogger.i(TAG, "Cleared errors and warnings")
        }
    }

    fun resetMcuSession() {
        clearAlertsAndErrors()
        resetTempCache()
        val cur = _slowData.value
        _slowData.value = cur.copy(
            errors = emptyList(),
            warnings = emptyList(),
            states = cur.states?.copy(on = false, standby = true, initializing = false)
        )
        _isPowerOn.value = false
        lastKnownPower = null
        lastKnownInitializing = false
        totalSetupSteps = DEFAULT_TOTAL_SETUP_STEPS
        _setupState.value = SetupTerminalState()
        _realtimeData.value = RealtimeTelemetry()
        _spectrumBands.value = IntArray(32)
    }

    fun startPowerOnTerminal(initialMsg: String = "Power-On Command Issued — Waiting for MCU Self-Test...") {
        val cur = _setupState.value
        if (cur.isActive && cur.overallStatus == "RUNNING") return
        powerOnCommandTimestampMs = PlatformClock.nowMs()
        hasSeenMcuPowerConfirm = false
        val firstLine = SetupLogLine(
            id = nextLogId++,
            timestamp = currentTimeBadge(),
            step = 0,
            message = initialMsg,
            status = "RUNNING"
        )
        _isPowerOn.value = true
        lastKnownPower = true
        _setupState.value = SetupTerminalState(
            isActive = true,
            currentStep = 0,
            totalSteps = totalSetupSteps,
            overallStatus = "RUNNING",
            smpsV = null,
            logs = listOf(firstLine)
        )
    }

    fun dismissSetupTerminal() {
        powerOnCommandTimestampMs = 0L
        _setupState.value = _setupState.value.copy(isActive = false)
    }

    private fun appendTerminalLog(
        step: Int?,
        message: String,
        status: String,
        smpsV: Float? = null,
        overallOverride: String? = null
    ) {
        val cur = _setupState.value
        val baseLogs = if (!cur.isActive || (step == 0 && status == "RUNNING" && cur.overallStatus != "RUNNING")) {
            emptyList()
        } else {
            cur.logs
        }

        val lastLine = baseLogs.lastOrNull()
        val updatedLogs = if (lastLine != null && lastLine.step == step && lastLine.message == message && lastLine.status == status) {
            baseLogs
        } else {
            (baseLogs + SetupLogLine(
                id = nextLogId++,
                timestamp = currentTimeBadge(),
                step = step,
                message = message,
                status = status
            )).takeLast(120)
        }

        val newStep = if (step != null && step > cur.currentStep) step else cur.currentStep
        val newSmpsV = smpsV ?: cur.smpsV
        val newOverall = overallOverride ?: when {
            status == "FAIL" -> "FAIL"
            step != null && step >= totalSetupSteps && status == "PASS" && (
                message.contains("Bluetooth GAIA", ignoreCase = true) ||
                    message.contains("Skipping check", ignoreCase = true)
                ) -> "PASS"
            cur.overallStatus == "IDLE" || !cur.isActive -> "RUNNING"
            else -> cur.overallStatus
        }

        _setupState.value = SetupTerminalState(
            isActive = true,
            currentStep = newStep,
            totalSteps = totalSetupSteps,
            overallStatus = newOverall,
            smpsV = newSmpsV,
            logs = updatedLogs
        )
    }

    fun processPacket(packet: TelemetryPacket) {
        if (packet.rt != null || packet.hz1 != null) _stale.value = false
        packet.totalSteps?.takeIf { it > 0 }?.let { totalSetupSteps = it }

        when (packet.type ?: "") {
            "setup_progress", "selftest_progress" -> {
                hasSeenMcuPowerConfirm = true
                _isPowerOn.value = true
                lastKnownPower = true
                val step = packet.step ?: 0
                if (step == 0) clearAlertsAndErrors()
                val msg = packet.msg ?: ""
                val status = (packet.status ?: "RUNNING").uppercase()
                appendTerminalLog(step = step, message = msg, status = status, smpsV = packet.smpsV)
                return
            }

            "setup_report", "selftest_report" -> {
                hasSeenMcuPowerConfirm = true
                _isPowerOn.value = true
                lastKnownPower = true
                val repStatus = (packet.status ?: "PASS").uppercase()
                val res = packet.results
                if (res != null) {
                    val rssiSuffix = if (res.bluetoothGaiaRssiDbm != null) " (${res.bluetoothGaiaRssiDbm} dBm)" else ""
                    appendTerminalLog(
                        step = totalSetupSteps,
                        message = "DIAG REPORT: RTC=${(res.rtc ?: "-").uppercase()} | ADS1115=${(res.ads1115 ?: "-").uppercase()} | DS18B20=${(res.ds18b20 ?: "-").uppercase()}",
                        status = "INFO"
                    )
                    appendTerminalLog(
                        step = totalSetupSteps,
                        message = "DIAG REPORT: SMPS=${(res.smps ?: "-").uppercase()} | SPK=${(res.spkProtect ?: "-").uppercase()} | BT_GAIA=${(res.bluetoothGaia ?: "-").uppercase()}$rssiSuffix",
                        status = "INFO"
                    )
                }
                val bypassed = _setupState.value.logs.any { it.status == "WARN_BYPASSED" }
                val finalMsg = when {
                    bypassed -> "Diagnostics completed with bypass warnings. Waiting for runtime telemetry."
                    repStatus == "PASS" -> "All Self-Test Diagnostics Passed [ PASS ] — Entering Runtime Mode"
                    else -> "Self-Test Diagnostics Failed [ FAIL ] — Protection Active"
                }
                appendTerminalLog(
                    step = totalSetupSteps,
                    message = finalMsg,
                    status = if (bypassed) "WARN" else repStatus,
                    overallOverride = if (bypassed) "RUNNING" else if (repStatus == "PASS") "PASS" else "FAIL"
                )
                return
            }

            "log" -> {
                val msg = packet.msg ?: ""
                val isRebootLog = (msg.contains("[BOOT]", ignoreCase = true) && !msg.contains("SMPS valid", ignoreCase = true)) ||
                    msg.contains("ResetReason", ignoreCase = true) ||
                    msg.contains("Clearing latched error", ignoreCase = true) ||
                    msg.contains("reboot...", ignoreCase = true)
                if (isRebootLog) resetMcuSession()
                val cur = _setupState.value
                if (cur.isActive && cur.overallStatus == "RUNNING" && msg.isNotBlank()) {
                    val lvl = (packet.lvl ?: "info").uppercase()
                    val st = when (lvl) {
                        "ERROR", "ERR" -> "FAIL"
                        "WARN", "WARNING" -> "WARN"
                        else -> "INFO"
                    }
                    appendTerminalLog(step = cur.currentStep, message = msg, status = st)
                }
                return
            }

            "analyzer" -> {
                packet.data?.let { an ->
                    _slowData.value = _slowData.value.copy(analyzer = an)
                    val curRt = _realtimeData.value
                    _realtimeData.value = curRt.copy(
                        mode = an.mode,
                        bandsLen = an.bandsLen,
                        updateMs = an.updateMs,
                        gainL = an.gainL,
                        gainR = an.gainR,
                        noiseL = an.noiseL,
                        noiseR = an.noiseR,
                        dcL = an.dcL ?: curRt.dcL,
                        dcR = an.dcR ?: curRt.dcR,
                        p2pL = an.p2pL ?: curRt.p2pL,
                        p2pR = an.p2pR ?: curRt.p2pR
                    )
                }
                return
            }

            "temp_scan_result" -> {
                _scannedTempSensors.value = packet.devices ?: packet.sensors ?: emptyList()
                packet.assigned?.let { asg ->
                    _nvsSettings.value = _nvsSettings.value.copy(
                        tempAbRom = asg.classAb,
                        tempDRom = asg.classD,
                        tempSmpsRom = asg.smps
                    )
                }
                return
            }

            "ack" -> return
        }

        val nowMs = PlatformClock.nowMs()
        val inPowerOnGraceWindow = (powerOnCommandTimestampMs > 0L) &&
            (nowMs - powerOnCommandTimestampMs < 5000L) &&
            !hasSeenMcuPowerConfirm

        packet.rt?.let { rt ->
            val terminalBusy = _setupState.value.isActive && _setupState.value.overallStatus == "RUNNING"
            if (!terminalBusy) {
                _realtimeData.value = rt
                if (!rt.bandsB64.isNullOrEmpty()) {
                    _spectrumBands.value = TelemetryParser.decodeBase64Bands(rt.bandsB64, rt.bandsLen.coerceAtLeast(8))
                } else if (_spectrumBands.value.any { it != 0 }) {
                    _spectrumBands.value = IntArray(rt.bandsLen.coerceAtLeast(32))
                }

                val curSlow = _slowData.value
                val (resolvedHeatC, cAt) = resolveTemp(rt.heatC, lastValidHeatC, lastValidHeatCAtMs, nowMs)
                lastValidHeatC = resolvedHeatC; lastValidHeatCAtMs = cAt
                val (resolvedHeatAb, abAt) = resolveTemp(rt.heatAb, lastValidHeatAb, lastValidHeatAbAtMs, nowMs)
                lastValidHeatAb = resolvedHeatAb; lastValidHeatAbAtMs = abAt
                val (resolvedHeatD, dAt) = resolveTemp(rt.heatD, lastValidHeatD, lastValidHeatDAtMs, nowMs)
                lastValidHeatD = resolvedHeatD; lastValidHeatDAtMs = dAt
                val (resolvedHeatSmps, smpsAt) = resolveTemp(rt.heatSmps, lastValidHeatSmps, lastValidHeatSmpsAtMs, nowMs)
                lastValidHeatSmps = resolvedHeatSmps; lastValidHeatSmpsAtMs = smpsAt

                val updatedSmps = (curSlow.smps ?: SmpsData()).copy(
                    v = rt.vSmps ?: curSlow.smps?.v ?: Float.NaN,
                    stage = curSlow.smps?.stage ?: if (rt.pwr == true) "armed" else "standby"
                )
                _slowData.value = curSlow.copy(
                    smps = updatedSmps,
                    vStby = rt.vStby ?: curSlow.vStby,
                    heatC = resolvedHeatC,
                    heatAb = resolvedHeatAb,
                    heatD = resolvedHeatD,
                    heatSmps = resolvedHeatSmps
                )
            }

            rt.pwr?.let { pwrNow ->
                if (pwrNow) hasSeenMcuPowerConfirm = true
                if (pwrNow || !inPowerOnGraceWindow) {
                    val prev = lastKnownPower
                    lastKnownPower = pwrNow
                    _isPowerOn.value = pwrNow
                    if (pwrNow && prev == false && !_setupState.value.isActive) {
                        startPowerOnTerminal("Hardware Power-On Detected — Starting Self-Test...")
                    } else if (!pwrNow && prev == true && _setupState.value.overallStatus != "FAIL") {
                        lastKnownInitializing = false
                        dismissSetupTerminal()
                    }
                }
            }
        }

        packet.hz1?.let { slow ->
            slow.time?.let { latestTimeStr = it }
            val (resolvedHeatC, cAt) = resolveTemp(slow.heatC, lastValidHeatC, lastValidHeatCAtMs, nowMs)
            lastValidHeatC = resolvedHeatC; lastValidHeatCAtMs = cAt
            val (resolvedHeatAb, abAt) = resolveTemp(slow.heatAb ?: slow.thermal?.classAb?.temp, lastValidHeatAb, lastValidHeatAbAtMs, nowMs)
            lastValidHeatAb = resolvedHeatAb; lastValidHeatAbAtMs = abAt
            val (resolvedHeatD, dAt) = resolveTemp(slow.heatD ?: slow.thermal?.classD?.temp, lastValidHeatD, lastValidHeatDAtMs, nowMs)
            lastValidHeatD = resolvedHeatD; lastValidHeatDAtMs = dAt
            val (resolvedHeatSmps, smpsAt) = resolveTemp(slow.heatSmps ?: slow.thermal?.smps?.temp, lastValidHeatSmps, lastValidHeatSmpsAtMs, nowMs)
            lastValidHeatSmps = resolvedHeatSmps; lastValidHeatSmpsAtMs = smpsAt

            val mergedThermal = slow.thermal?.copy(
                classAb = slow.thermal.classAb?.copy(temp = resolvedHeatAb),
                classD = slow.thermal.classD?.copy(temp = resolvedHeatD),
                smps = slow.thermal.smps?.copy(temp = resolvedHeatSmps)
            )
            _slowData.value = slow.copy(
                heatC = resolvedHeatC,
                heatAb = resolvedHeatAb,
                heatD = resolvedHeatD,
                heatSmps = resolvedHeatSmps,
                thermal = mergedThermal
            )
            slow.nvs?.let { _nvsSettings.value = it }
            slow.states?.let { st ->
                if (st.on) hasSeenMcuPowerConfirm = true
                if (st.on || !inPowerOnGraceWindow) {
                    val prevPwr = lastKnownPower
                    val prevInit = lastKnownInitializing
                    lastKnownPower = st.on
                    lastKnownInitializing = st.initializing
                    _isPowerOn.value = st.on

                    val setup = _setupState.value
                    val setupPastGrace = powerOnCommandTimestampMs == 0L || (nowMs - powerOnCommandTimestampMs >= 4000L)
                    if (st.on && !st.initializing && setup.isActive && setup.overallStatus == "RUNNING") {
                        if (setup.logs.any { it.status == "WARN_BYPASSED" }) {
                            appendTerminalLog(totalSetupSteps, "Running with bypass warnings", "WARN", overallOverride = "WARN")
                        } else if (prevInit || setup.currentStep >= totalSetupSteps || setupPastGrace) {
                            appendTerminalLog(
                                step = totalSetupSteps,
                                message = "System Self-Test Complete [ PASS ] — Entering Runtime Mode",
                                status = "PASS",
                                overallOverride = "PASS"
                            )
                        }
                    } else if (st.on && (st.initializing || prevPwr == false)) {
                        if (!_setupState.value.isActive && st.initializing) {
                            startPowerOnTerminal("Amplifier Initializing — Running Power-On Self-Test...")
                        }
                    } else if (!st.on && _setupState.value.isActive && _setupState.value.overallStatus != "FAIL") {
                        dismissSetupTerminal()
                    }
                }
            }
        }
    }
}
