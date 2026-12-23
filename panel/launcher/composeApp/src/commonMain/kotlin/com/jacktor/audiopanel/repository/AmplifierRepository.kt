package com.jacktor.audiopanel.repository

import com.jacktor.audiopanel.service.BluetoothLink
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
import com.jacktor.audiopanel.terminal.TerminalLogFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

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

    private val _bluetoothLink = MutableStateFlow(BluetoothLink())
    val bluetoothLink = _bluetoothLink.asStateFlow()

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
    private var latestTimeStr = ""
    private var powerOnCommandTimestampMs = 0L
    private var hasSeenMcuPowerConfirm = false
    private var hasStepWarn = false
    private var hasStepFail = false
    private val lenientPacketJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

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
        val fromIso = TerminalLogFormatter.extractHmsFromIso(_slowData.value.time ?: latestTimeStr)
        if (!fromIso.isNullOrBlank()) return fromIso
        return PlatformClock.localTimeHms()
    }

    fun markStale() {
        _bluetoothLink.value = BluetoothLink()
        _stale.value = true
        _isPowerOn.value = false
        lastKnownPower = null
        lastKnownInitializing = false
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
        hasStepWarn = false
        hasStepFail = false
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
        hasStepWarn = false
        hasStepFail = false
        val firstLine = TerminalLogFormatter.appendWithDedup(
            logs = emptyList(),
            nextIdProvider = { nextLogId++ },
            timestamp = currentTimeBadge(),
            rawText = "LOG[SETUP] [Step 0] $initialMsg (RUNNING)",
            step = 0,
            status = "RUNNING"
        )
        // Keep power state unverified (false/red) until live MCU telemetry confirms ON.
        _setupState.value = SetupTerminalState(
            isActive = true,
            currentStep = 0,
            totalSteps = totalSetupSteps,
            overallStatus = "RUNNING",
            smpsV = null,
            btRssiDbm = null,
            btRssiLabel = null,
            reportReceived = false,
            logs = firstLine
        )
    }

    fun dismissSetupTerminal() {
        powerOnCommandTimestampMs = 0L
        _setupState.value = _setupState.value.copy(isActive = false)
    }

    fun recordTxCommand(cmd: String) {
        val cur = _setupState.value
        if (!cur.isActive || cmd.isBlank()) return
        val updated = TerminalLogFormatter.appendWithDedup(
            logs = cur.logs,
            nextIdProvider = { nextLogId++ },
            timestamp = PlatformClock.localTimeHms(),
            rawText = "TX -> $cmd",
            step = cur.currentStep,
            status = "INFO"
        )
        _setupState.value = cur.copy(logs = updated)
    }

    fun logRtcSyncInfo(msg: String) {
        val cur = _setupState.value
        if (!cur.isActive || msg.isBlank()) return
        val updated = TerminalLogFormatter.appendWithDedup(
            logs = cur.logs,
            nextIdProvider = { nextLogId++ },
            timestamp = PlatformClock.localTimeHms(),
            rawText = "LOG[INFO][PANEL] $msg",
            step = cur.currentStep,
            status = "INFO"
        )
        _setupState.value = cur.copy(logs = updated)
    }

    private fun appendFormattedLine(
        rawText: String,
        customTs: String? = null,
        step: Int? = null,
        status: String = "INFO",
        smpsV: Float? = null,
        overallOverride: String? = null,
        btRssiDbm: Int? = null,
        btRssiLabel: String? = null,
        reportReceived: Boolean? = null
    ) {
        val cur = _setupState.value
        val baseLogs = if (!cur.isActive || (step == 0 && status == "RUNNING" && cur.overallStatus != "RUNNING")) {
            if (step == 0 && status == "RUNNING") {
                hasStepWarn = false
                hasStepFail = false
            }
            emptyList()
        } else {
            cur.logs
        }

        val ts = customTs ?: currentTimeBadge()
        var updatedLogs = TerminalLogFormatter.appendWithDedup(
            logs = baseLogs,
            nextIdProvider = { nextLogId++ },
            timestamp = ts,
            rawText = rawText,
            step = step,
            status = status
        )
        val newSmpsV = smpsV ?: cur.smpsV
        if (smpsV != null && smpsV > 10.0f) {
            updatedLogs = TerminalLogFormatter.updateStep3LogLine(updatedLogs, smpsV)
        }

        val newStep = if (step != null && step > cur.currentStep) step else cur.currentStep
        val newOverall = overallOverride ?: when {
            status == "FAIL" || status == "ERROR" -> {
                hasStepFail = true
                "FAIL"
            }
            cur.overallStatus == "FAIL" -> "FAIL"
            cur.overallStatus == "IDLE" || !cur.isActive -> "RUNNING"
            else -> cur.overallStatus
        }

        if (status == "WARN" || status == "WARN_BYPASSED") {
            hasStepWarn = true
        }

        _setupState.value = SetupTerminalState(
            isActive = true,
            currentStep = newStep,
            totalSteps = totalSetupSteps,
            overallStatus = newOverall,
            smpsV = newSmpsV,
            btRssiDbm = btRssiDbm ?: cur.btRssiDbm,
            btRssiLabel = btRssiLabel ?: cur.btRssiLabel,
            reportReceived = reportReceived ?: cur.reportReceived,
            logs = updatedLogs
        )
    }

    /**
     * Parses a raw stream payload using `TerminalLogFormatter` (full `cmd.py` parity).
     * Returns `true` if the line carried `rt` or `hz1` telemetry.
     */
    fun processRawStreamLine(payload: String): Boolean {
        var sawTelemetry = false
        TerminalLogFormatter.extractAndProcessLine(
            rawLine = payload,
            onJson = { obj, slice ->
                val type = obj["type"]?.jsonPrimitive?.contentOrNull
                val isMcuAlive = obj.containsKey("rt") || obj.containsKey("hz1") ||
                    type == "log" || type == "ack" || type == "setup_progress" ||
                    type == "selftest_progress" || type == "setup_report" || type == "selftest_report"
                if (isMcuAlive) sawTelemetry = true

                val packet = try {
                    lenientPacketJson.decodeFromString<TelemetryPacket>(slice)
                } catch (_: Exception) {
                    null
                }

                if (packet != null) {
                    if (type == "setup_report" || type == "selftest_report") {
                        processSetupReportObject(packet, obj)
                    } else if (type == "setup_progress" || type == "selftest_progress") {
                        processPacket(packet)
                    } else if (type == "log" || type == "ack" || type == "ota" ||
                        type == "features" || type == "analyzer" || type == "commands_list"
                    ) {
                        val cur = _setupState.value
                        if (type == "log") {
                            val msg = packet.msg ?: ""
                            val isRebootLog = (msg.contains("[BOOT]", ignoreCase = true) && !msg.contains("SMPS valid", ignoreCase = true)) ||
                                msg.contains("ResetReason", ignoreCase = true) ||
                                msg.contains("Clearing latched error", ignoreCase = true) ||
                                msg.contains("reboot...", ignoreCase = true)
                            if (isRebootLog) resetMcuSession()
                        }
                        if (type == "analyzer") processPacket(packet)
                        if (cur.isActive || type == "log") {
                            val entries = TerminalLogFormatter.formatJsonEvent(obj)
                            if (cur.isActive) {
                                entries.forEach { e ->
                                    appendFormattedLine(
                                        rawText = e.text,
                                        customTs = e.customTs,
                                        step = e.step ?: cur.currentStep,
                                        status = e.status
                                    )
                                }
                            }
                        }
                    } else {
                        processPacket(packet)
                    }
                } else if (_setupState.value.isActive) {
                    TerminalLogFormatter.formatJsonEvent(obj).forEach { e ->
                        appendFormattedLine(
                            rawText = e.text,
                            customTs = e.customTs,
                            step = e.step ?: _setupState.value.currentStep,
                            status = e.status
                        )
                    }
                }
            },
            onRaw = { raw ->
                val cur = _setupState.value
                if (!cur.isActive) return@extractAndProcessLine
                val formatted = TerminalLogFormatter.filterAndPrefixRawLine(raw) ?: return@extractAndProcessLine
                // Only surface critical raw error lines (panics, Guru Meditation, Backtrace, FAULT).
                if (!formatted.startsWith("LOG[ERROR][RAW]")) return@extractAndProcessLine
                appendFormattedLine(
                    rawText = formatted,
                    customTs = PlatformClock.localTimeHms(),
                    step = cur.currentStep,
                    status = "FAIL"
                )
            }
        )
        return sawTelemetry
    }

    private fun processSetupReportObject(packet: TelemetryPacket, obj: JsonObject) {
        hasSeenMcuPowerConfirm = true

        val repStatus = (packet.status ?: "FAIL").uppercase()
        val res = packet.results
        val resultsObj = obj["results"] as? JsonObject

        var smpsFromReport = res?.smpsV
        var rssiDbm: Int? = null
        var rssiLabel: String? = null

        val rssiPrim = res?.bluetoothGaiaRssiDbm
        if (rssiPrim != null) {
            if (!rssiPrim.isString) {
                rssiDbm = rssiPrim.intOrNull
                if (rssiDbm != null) rssiLabel = "$rssiDbm dBm"
            } else {
                rssiLabel = rssiPrim.content.uppercase()
            }
        }

        appendFormattedLine(
            rawText = "LOG[SETUP] --- SYSTEM DIAGNOSTICS & SETUP REPORT ---",
            step = totalSetupSteps,
            status = "INFO",
            smpsV = smpsFromReport,
            btRssiDbm = rssiDbm,
            btRssiLabel = rssiLabel,
            reportReceived = true
        )

        resultsObj?.entries?.forEach { (k, v) ->
            appendFormattedLine(
                rawText = TerminalLogFormatter.formatReportEntry(k, v),
                step = totalSetupSteps,
                status = "INFO"
            )
        }

        val mandatoryFailed = listOf(
            res?.ads1115?.lowercase() to false,
            res?.smps?.lowercase() to false,
            res?.spkProtect?.lowercase() to true,
            res?.bluetoothGaia?.lowercase() to true
        ).any { (statusVal, allowDisabled) ->
            when {
                statusVal == null -> true
                allowDisabled && statusVal == "disabled" -> false
                else -> statusVal != "pass"
            }
        }

        val optionalWarn = (res?.rtc?.lowercase() == "fail") ||
            (res?.ds18b20?.lowercase() == "fail") ||
            hasStepWarn ||
            _setupState.value.logs.any { it.status == "WARN_BYPASSED" }

        val hardFail = hasStepFail || repStatus != "PASS" || mandatoryFailed
        val finalOverall = when {
            hardFail -> "FAIL"
            optionalWarn -> "WARN"
            else -> "PASS"
        }
        val reportAllowsOn = (finalOverall != "FAIL")
        _isPowerOn.value = reportAllowsOn
        lastKnownPower = reportAllowsOn
        lastKnownInitializing = false

        val finalMsg = when (finalOverall) {
            "PASS" -> "LOG[SETUP] [Step $totalSetupSteps] All Self-Test Diagnostics Passed [ PASS ] — Entering Runtime Mode (PASS)"
            "WARN" -> "LOG[SETUP] [Step $totalSetupSteps] Diagnostics completed with warnings [ WARN ] — Review log before dismissing (WARN)"
            else -> "LOG[SETUP] [Step $totalSetupSteps] Self-Test Diagnostics Failed [ FAIL ] — Protection Active (FAIL)"
        }

        appendFormattedLine(
            rawText = finalMsg,
            step = totalSetupSteps,
            status = finalOverall,
            overallOverride = finalOverall,
            smpsV = smpsFromReport,
            btRssiDbm = rssiDbm,
            btRssiLabel = rssiLabel,
            reportReceived = true
        )
    }

    fun processPacket(packet: TelemetryPacket) {
        _bluetoothLink.value = _bluetoothLink.value.update(packet)
        if (packet.rt != null || packet.hz1 != null) _stale.value = false
        packet.totalSteps?.takeIf { it > 0 }?.let { totalSetupSteps = it }

        when (packet.type ?: "") {
            "setup_progress", "selftest_progress" -> {
                hasSeenMcuPowerConfirm = true
                lastKnownInitializing = true
                _isPowerOn.value = false
                val step = packet.step ?: 0
                if (step == 0) clearAlertsAndErrors()
                val msg = packet.msg ?: ""
                val status = (packet.status ?: "RUNNING").uppercase()
                val extractedVolt = packet.smpsV ?: Regex("""SMPS\s*=\s*([0-9.]+)\s*V""").find(msg)?.groupValues?.get(1)?.toFloatOrNull()
                appendFormattedLine(
                    rawText = "LOG[SETUP] [Step $step] $msg ($status)",
                    step = step,
                    status = status,
                    smpsV = extractedVolt
                )
                return
            }

            "setup_report", "selftest_report" -> {
                hasSeenMcuPowerConfirm = true
                val repStatus = (packet.status ?: "FAIL").uppercase()
                val res = packet.results
                val rssiPrim = res?.bluetoothGaiaRssiDbm
                val rssiDbm = rssiPrim?.takeIf { !it.isString }?.intOrNull
                val rssiLabel = when {
                    rssiDbm != null -> "$rssiDbm dBm"
                    rssiPrim != null -> rssiPrim.content.uppercase()
                    else -> null
                }
                appendFormattedLine(
                    rawText = "LOG[SETUP] --- SYSTEM DIAGNOSTICS & SETUP REPORT ---",
                    step = totalSetupSteps,
                    status = "INFO",
                    smpsV = res?.smpsV,
                    btRssiDbm = rssiDbm,
                    btRssiLabel = rssiLabel,
                    reportReceived = true
                )
                res?.let { r ->
                    listOf(
                        "RTC" to r.rtc?.uppercase(),
                        "ADS1115" to r.ads1115?.uppercase(),
                        "DS18B20" to r.ds18b20?.uppercase(),
                        "SMPS" to r.smps?.uppercase(),
                        "SPK_PROTECT" to r.spkProtect?.uppercase(),
                        "BLUETOOTH_GAIA" to r.bluetoothGaia?.uppercase()
                    ).forEach { (k, v) ->
                        if (v != null) {
                            appendFormattedLine("LOG[SETUP]  * $k: $v", step = totalSetupSteps, status = "INFO")
                        }
                    }
                    r.smpsV?.let {
                        appendFormattedLine("LOG[SETUP]  * SMPS_V: ${TerminalLogFormatter.formatOneDecimal(it.toDouble())} V", step = totalSetupSteps, status = "INFO")
                    }
                    rssiLabel?.let {
                        appendFormattedLine("LOG[SETUP]  * BLUETOOTH_GAIA_RSSI_DBM: ${rssiDbm?.toString() ?: it}", step = totalSetupSteps, status = "INFO")
                    }
                }
                val mandatoryFailed = listOf(
                    res?.ads1115?.lowercase() to false,
                    res?.smps?.lowercase() to false,
                    res?.spkProtect?.lowercase() to true,
                    res?.bluetoothGaia?.lowercase() to true
                ).any { (statusVal, allowDisabled) ->
                    when {
                        statusVal == null -> true
                        allowDisabled && statusVal == "disabled" -> false
                        else -> statusVal != "pass"
                    }
                }
                val optionalWarn = (res?.rtc?.lowercase() == "fail") ||
                    (res?.ds18b20?.lowercase() == "fail") ||
                    hasStepWarn ||
                    _setupState.value.logs.any { it.status == "WARN_BYPASSED" }
                val hardFail = hasStepFail || repStatus != "PASS" || mandatoryFailed
                val finalOverall = when {
                    hardFail -> "FAIL"
                    optionalWarn -> "WARN"
                    else -> "PASS"
                }
                val reportPassed = (repStatus == "PASS") && (finalOverall != "FAIL")
                _isPowerOn.value = reportPassed
                lastKnownPower = reportPassed
                lastKnownInitializing = false
                val finalMsg = when (finalOverall) {
                    "PASS" -> "LOG[SETUP] [Step $totalSetupSteps] All Self-Test Diagnostics Passed [ PASS ] — Entering Runtime Mode (PASS)"
                    "WARN" -> "LOG[SETUP] [Step $totalSetupSteps] Diagnostics completed with warnings [ WARN ] — Review log before dismissing (WARN)"
                    else -> "LOG[SETUP] [Step $totalSetupSteps] Self-Test Diagnostics Failed [ FAIL ] — Protection Active (FAIL)"
                }
                appendFormattedLine(
                    rawText = finalMsg,
                    step = totalSetupSteps,
                    status = finalOverall,
                    overallOverride = finalOverall,
                    smpsV = res?.smpsV,
                    btRssiDbm = rssiDbm,
                    btRssiLabel = rssiLabel,
                    reportReceived = true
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
                if (cur.isActive && msg.isNotBlank()) {
                    val lvl = (packet.lvl ?: "info").uppercase()
                    val origin = (packet.origin ?: "AMPLIFIER").uppercase()
                    val customTs = TerminalLogFormatter.extractHmsFromIso(packet.time)
                    val formatted = when {
                        packet.offsetSec != null -> "LOG[$lvl][$origin] $msg (offset ${packet.offsetSec}s)"
                        !packet.reason.isNullOrEmpty() -> "LOG[$lvl][$origin] $msg - ${packet.reason}"
                        else -> "LOG[$lvl][$origin] $msg"
                    }
                    val st = when (lvl) {
                        "ERROR", "ERR" -> "FAIL"
                        "WARN", "WARNING" -> "WARN"
                        else -> "INFO"
                    }
                    appendFormattedLine(rawText = formatted, customTs = customTs, step = cur.currentStep, status = st)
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
                if (!pwrNow) lastKnownInitializing = false
                if (pwrNow || !inPowerOnGraceWindow) {
                    val prev = lastKnownPower
                    lastKnownPower = pwrNow
                    _isPowerOn.value = pwrNow && !lastKnownInitializing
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
                    lastKnownPower = st.on
                    lastKnownInitializing = st.initializing
                    _isPowerOn.value = st.on && !st.initializing

                    if (st.on && st.initializing && !_setupState.value.isActive) {
                        startPowerOnTerminal("Amplifier Initializing — Running Power-On Self-Test...")
                    } else if (!st.on && _setupState.value.isActive && _setupState.value.overallStatus == "RUNNING") {
                        // Do not auto-dismiss FAIL/WARN; only dismiss RUNNING if power returns to standby without report
                        if (prevPwr == true) {
                            dismissSetupTerminal()
                        }
                    }
                }
            }
        }
    }
}
