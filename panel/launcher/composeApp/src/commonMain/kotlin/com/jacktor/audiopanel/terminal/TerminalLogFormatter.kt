package com.jacktor.audiopanel.terminal

import com.jacktor.audiopanel.model.SetupLogLine
import com.jacktor.audiopanel.model.TerminalLogColor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure KMP terminal formatter achieving full parity with `tools/cmd.py`:
 * - inline JSON extraction & raw line filtering
 * - exact log formatting (`log`, `ack`, `setup_progress`, `setup_report`, `ota`, `features`, `analyzer`, `commands_list`)
 * - consecutive deduplication with `[Nx]`
 * - in-place Step 3 SMPS voltage update
 * - color classification matching `cmd.py`'s `draw_log`
 * - pure-Kotlin ISO wall-clock parsing for RTC auto-sync
 */
object TerminalLogFormatter {

    const val MIN_VALID_YEAR = 2026
    const val RTC_SYNC_THRESHOLD_SEC = 3L
    const val MAX_LOG_LINES = 200

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val telemetryFragmentTokens = listOf(
        "\"type\":", "\"hz1\":", "\"rt\":", "\"fw_ver\":", "\"ota_ready\":", "\"bands_",
        "\"errors\":", "\"warnings\":", "\"analyzer\":", "\"buzzer\":", "\"nvs\":",
        "\"inputs\":", "\"states\":", "\"temp_c\":", "\"v_smps\":", "\"smps_bypass\":",
        "\"fan_mode\":", "\"last_tone\":", "\"last_ms\":", "\"quiet_now\":",
        "\"name\":", "\"desc\":", "\"cmd\":", "\"items\":", "\"categories\":", "\"commands\":",
        "\"tx_ms\":", "\"rx_ms\":", "\"bt_state\":", "\"input\":", "\"link\":"
    )

    private val btNoiseTokens = listOf(
        "BT_HCI", "BT_RFCOMM", "BT_APPL", "hcif mode change", "sniff:"
    )

    private val allowedPunctuation = " []:=.,-_()/°%+:;*#<>!@&$'\""

    fun extractAndProcessLine(
        rawLine: String,
        onJson: (JsonObject, String) -> Unit,
        onRaw: (String) -> Unit
    ) {
        val line = rawLine.trim()
        if (line.isEmpty()) return

        var pos = 0
        var foundAnyJson = false
        var hadDecodeError = false
        var lastEnd = 0

        while (pos < line.length) {
            val start = line.indexOf('{', pos)
            if (start == -1) {
                val trailing = line.substring(lastEnd).trim()
                if (trailing.isNotEmpty() && foundAnyJson && !hadDecodeError) {
                    onRaw(trailing)
                }
                break
            }

            if (!hadDecodeError) {
                val leading = line.substring(lastEnd, start).trim()
                if (leading.isNotEmpty()) {
                    onRaw(leading)
                }
            }

            val end = findMatchingBraceEnd(line, start)
            if (end > start) {
                val slice = line.substring(start, end + 1)
                val parsed = try {
                    lenientJson.parseToJsonElement(slice).jsonObject
                } catch (_: Exception) {
                    null
                }
                if (parsed != null && (
                        parsed.containsKey("type") ||
                            parsed.containsKey("ver") ||
                            parsed.containsKey("cmd") ||
                            parsed.containsKey("status")
                        )
                ) {
                    foundAnyJson = true
                    hadDecodeError = false
                    onJson(parsed, slice)
                    lastEnd = end + 1
                    pos = end + 1
                    continue
                }
            }

            hadDecodeError = true
            val nextVer = line.indexOf("{\"ver\":", start + 1)
            val nextType = line.indexOf("{\"type\":", start + 1)
            val candidates = listOf(nextVer, nextType).filter { it != -1 }
            if (candidates.isNotEmpty()) {
                val nextStart = candidates.min()
                lastEnd = nextStart
                pos = nextStart
            } else {
                break
            }
        }

        if (!foundAnyJson && !line.startsWith("{")) {
            onRaw(line)
        }
    }

    private fun findMatchingBraceEnd(text: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    fun filterAndPrefixRawLine(rawLine: String): String? {
        val clean = rawLine.trim().filter { it.code in 32..126 || it == '\t' || it == '°' }.trim()
        if (clean.length < 3) return null

        val validChars = clean.count { it.isLetterOrDigit() || it in allowedPunctuation }
        if (validChars.toFloat() / clean.length.toFloat() < 0.7f) return null

        if (clean.startsWith("?") || clean.startsWith("\uFFFD")) return null
        if (telemetryFragmentTokens.any { clean.contains(it) }) return null

        if (clean.startsWith(",") || clean.startsWith("}") || clean.startsWith("{") ||
            clean.endsWith("}}") || clean.endsWith("}")
        ) {
            if (!clean.contains("Guru Meditation") &&
                !clean.startsWith("E (") &&
                !clean.startsWith("W (") &&
                !clean.startsWith("I (")
            ) {
                return null
            }
        }

        if (btNoiseTokens.any { clean.contains(it) }) return null

        val upper = clean.uppercase()
        var isRealErr = clean.startsWith("E (") ||
            clean.contains("Guru Meditation") ||
            clean.contains("Backtrace:") ||
            upper.contains("PANIC")

        if (!isRealErr && (upper.contains("ERROR") || upper.contains("FAULT"))) {
            if (!clean.contains("\"errors\":") && !clean.contains("\"warnings\":") && !clean.contains(",\"")) {
                isRealErr = true
            }
        }

        return when {
            isRealErr -> "LOG[ERROR][RAW] $clean"
            clean.startsWith("W (") || upper.contains("WARN") -> "LOG[WARN][RAW] $clean"
            clean.startsWith("I (") || upper.contains("INFO") || clean.startsWith("[") -> "LOG[INFO][RAW] $clean"
            else -> "LOG[RAW] $clean"
        }
    }

    fun classifyColor(line: String): TerminalLogColor = when {
        line.contains("LOG[ERROR]") ||
            line.contains("LOG[CRASH]") ||
            line.contains("Guru Meditation") ||
            line.contains("Backtrace:") ||
            line.contains("ACK ERR:") ||
            line.contains("FAILED") ||
            line.contains("FAIL") -> TerminalLogColor.RED
        line.contains("LOG[WARN]") || line.contains("WARNING") -> TerminalLogColor.YELLOW
        line.contains("LOG[INFO]") ||
            line.contains("LOG[SETUP]") ||
            line.contains("LOG[SELFTEST]") ||
            line.contains("[BOOT]") -> TerminalLogColor.CYAN
        line.contains("ACK OK:") ||
            line.contains("SUCCESS") ||
            line.contains("CONNECTED") ||
            line.contains("[ PASS ]") -> TerminalLogColor.GREEN
        line.contains("TX ->") || line.contains("TX RAW") -> TerminalLogColor.MAGENTA
        else -> TerminalLogColor.WHITE
    }

    fun extractHmsFromIso(iso: String?): String? {
        if (iso.isNullOrBlank() || !iso.contains("T")) return null
        val part = iso.substringAfter("T").replace("Z", "")
        return if (part.length >= 8) part.substring(0, 8) else null
    }

    fun formatOneDecimal(value: Double): String {
        val scaled = (value * 10.0).roundToInt()
        val absScaled = abs(scaled)
        val sign = if (scaled < 0) "-" else ""
        return "$sign${absScaled / 10}.${absScaled % 10}"
    }

    fun formatReportEntry(key: String, value: JsonElement?): String {
        val kStr = key.uppercase()
        val isVoltKey = kStr.contains("_V") || kStr.contains("V_") || kStr.contains("VOLT") || kStr.endsWith("_V")
        if (value == null) return "LOG[SETUP]  * $kStr: NULL"

        if (value is JsonPrimitive) {
            if (!value.isString) {
                val raw = value.content
                val intVal = value.intOrNull
                val dblVal = value.doubleOrNull
                if (raw.contains('.') && dblVal != null) {
                    return if (isVoltKey) {
                        "LOG[SETUP]  * $kStr: ${formatOneDecimal(dblVal)} V"
                    } else {
                        "LOG[SETUP]  * $kStr: ${formatOneDecimal(dblVal)}"
                    }
                }
                if (intVal != null) {
                    return "LOG[SETUP]  * $kStr: $intVal"
                }
                if (dblVal != null) {
                    return if (isVoltKey) {
                        "LOG[SETUP]  * $kStr: ${formatOneDecimal(dblVal)} V"
                    } else {
                        "LOG[SETUP]  * $kStr: ${formatOneDecimal(dblVal)}"
                    }
                }
                return "LOG[SETUP]  * $kStr: ${raw.uppercase()}"
            } else {
                val str = value.content
                val asDouble = str.toDoubleOrNull()
                return if (isVoltKey && asDouble != null) {
                    "LOG[SETUP]  * $kStr: ${formatOneDecimal(asDouble)} V"
                } else {
                    "LOG[SETUP]  * $kStr: ${str.uppercase()}"
                }
            }
        }
        return "LOG[SETUP]  * $kStr: ${value.toString().uppercase()}"
    }

    fun formatJsonEvent(obj: JsonObject): List<FormattedLogEntry> {
        val msgType = obj["type"]?.jsonPrimitive?.contentOrNull ?: return emptyList()
        return when (msgType) {
            "log" -> {
                val lvl = (obj["lvl"]?.jsonPrimitive?.contentOrNull ?: "info").uppercase()
                val msg = obj["msg"]?.jsonPrimitive?.contentOrNull ?: ""
                val origin = (obj["origin"]?.jsonPrimitive?.contentOrNull ?: "AMPLIFIER").uppercase()
                val reason = obj["reason"]?.jsonPrimitive?.contentOrNull ?: ""
                val offset = obj["offset_sec"]?.jsonPrimitive?.intOrNull
                val customTs = extractHmsFromIso(obj["time"]?.jsonPrimitive?.contentOrNull)
                val text = when {
                    offset != null -> "LOG[$lvl][$origin] $msg (offset ${offset}s)"
                    reason.isNotEmpty() -> "LOG[$lvl][$origin] $msg - $reason"
                    else -> "LOG[$lvl][$origin] $msg"
                }
                listOf(FormattedLogEntry(text = text, customTs = customTs, status = lvl))
            }

            "ack" -> {
                val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
                val changed = obj["changed"]?.jsonPrimitive?.contentOrNull ?: ""
                val value = obj["value"]?.let { if (it is JsonPrimitive) it.content else it.toString() } ?: ""
                val error = obj["error"]?.jsonPrimitive?.contentOrNull ?: ""
                val text = if (ok) "ACK OK: $changed = $value" else "ACK ERR: $changed: $error"
                listOf(FormattedLogEntry(text = text, status = if (ok) "PASS" else "FAIL"))
            }

            "ota" -> {
                val evt = obj["evt"]?.jsonPrimitive?.contentOrNull ?: ""
                listOf(FormattedLogEntry(text = "OTA: $evt", status = "INFO"))
            }

            "features" -> {
                listOf(FormattedLogEntry(text = "FEATURES received (boot snapshot)", status = "INFO"))
            }

            "analyzer" -> {
                val evt = obj["evt"]?.jsonPrimitive?.contentOrNull ?: ""
                val an = obj["data"]?.let { it as? JsonObject }
                val vuL = an?.get("vu_l")?.jsonPrimitive?.intOrNull ?: 0
                val vuR = an?.get("vu_r")?.jsonPrimitive?.intOrNull ?: 0
                val gainL = an?.get("gain_l")?.jsonPrimitive?.doubleOrNull ?: 1.0
                val gainR = an?.get("gain_r")?.jsonPrimitive?.doubleOrNull ?: 1.0
                listOf(
                    FormattedLogEntry(
                        text = "ANALYZER [$evt]: VU L=$vuL R=$vuR | Gain L=${formatOneDecimal(gainL)} R=${formatOneDecimal(gainR)}",
                        status = "INFO"
                    )
                )
            }

            "setup_progress", "selftest_progress" -> {
                val step = obj["step"]?.jsonPrimitive?.intOrNull ?: 0
                val msg = obj["msg"]?.jsonPrimitive?.contentOrNull ?: ""
                val status = (obj["status"]?.jsonPrimitive?.contentOrNull ?: "RUNNING").uppercase()
                listOf(
                    FormattedLogEntry(
                        text = "LOG[SETUP] [Step $step] $msg ($status)",
                        step = step,
                        status = status
                    )
                )
            }

            "setup_report", "selftest_report" -> {
                val entries = mutableListOf<FormattedLogEntry>()
                entries.add(FormattedLogEntry(text = "LOG[SETUP] --- SYSTEM DIAGNOSTICS & SETUP REPORT ---", status = "INFO"))
                val results = obj["results"] as? JsonObject
                results?.entries?.forEach { (k, v) ->
                    entries.add(FormattedLogEntry(text = formatReportEntry(k, v), status = "INFO"))
                }
                entries
            }

            "commands_list" -> {
                val origin = (obj["origin"]?.jsonPrimitive?.contentOrNull ?: "UNKNOWN").uppercase()
                val cats = obj["categories"] as? JsonArray
                val cmds = obj["commands"] as? JsonArray
                val totalCmds = cmds?.size ?: 0
                val totalCats = cats?.size ?: 0
                listOf(
                    FormattedLogEntry(
                        text = "LOG[INFO][$origin] Command capability list received ($totalCmds commands in $totalCats categories from $origin)",
                        status = "INFO"
                    )
                )
            }

            else -> emptyList()
        }
    }

    fun appendWithDedup(
        logs: List<SetupLogLine>,
        nextIdProvider: () -> Long,
        timestamp: String,
        rawText: String,
        step: Int? = null,
        status: String = "INFO"
    ): List<SetupLogLine> {
        val clean = rawText.trim()
        if (clean.isEmpty()) return logs

        val color = classifyColor(clean)
        val last = logs.lastOrNull()
        if (last != null && last.rawText == clean) {
            val count = last.repeatCount + 1
            val updated = last.copy(
                repeatCount = count,
                message = "$clean [${count}x]",
                color = color
            )
            return logs.dropLast(1) + updated
        }

        val entry = SetupLogLine(
            id = nextIdProvider(),
            timestamp = timestamp,
            step = step,
            message = clean,
            status = status,
            rawText = clean,
            repeatCount = 1,
            color = color
        )
        return (logs + entry).takeLast(MAX_LOG_LINES)
    }

    fun updateStep3LogLine(logs: List<SetupLogLine>, volt: Float): List<SetupLogLine> {
        if (volt <= 10.0f) return logs
        val target = "[Step 3] Checking SMPS"
        val idx = logs.indexOfLast { it.rawText.contains(target) || it.message.contains(target) }
        if (idx < 0) return logs
        val updatedText = "LOG[SETUP] [Step 3] Checking SMPS Main Power Relay: SMPS = ${formatOneDecimal(volt.toDouble())} V (Protection Normal)... [ PASS ] (PASS)"
        val copy = logs.toMutableList()
        copy[idx] = copy[idx].copy(
            message = updatedText,
            rawText = updatedText,
            status = "PASS",
            color = classifyColor(updatedText)
        )
        return copy
    }

    /**
     * Parses `YYYY-MM-DDTHH:MM:SS` (optional trailing `Z`) as wall-clock epoch seconds
     * (no timezone shift applied). Returns null if malformed.
     */
    fun parseIsoWallClockEpoch(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val clean = iso.trim().removeSuffix("Z")
        val parts = clean.split('T', ' ')
        if (parts.size != 2) return null
        val d = parts[0].split('-')
        val t = parts[1].split(':')
        if (d.size != 3 || t.size < 3) return null
        val year = d[0].toIntOrNull() ?: return null
        val month = d[1].toIntOrNull() ?: return null
        val day = d[2].toIntOrNull() ?: return null
        val hour = t[0].toIntOrNull() ?: return null
        val min = t[1].toIntOrNull() ?: return null
        val sec = t[2].substringBefore('.').toIntOrNull() ?: return null
        if (year < 1970 || month !in 1..12 || day !in 1..31 || hour !in 0..23 || min !in 0..59 || sec !in 0..59) {
            return null
        }
        var days = 0L
        for (y in 1970 until year) {
            days += if (isLeapYear(y)) 366L else 365L
        }
        val monthDays = intArrayOf(31, if (isLeapYear(year)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        for (m in 1 until month) {
            days += monthDays[m - 1]
        }
        days += (day - 1)
        return days * 86400L + hour * 3600L + min * 60L + sec
    }

    fun epochYear(epochSec: Long): Int {
        if (epochSec <= 0L) return 1970
        var days = epochSec / 86400L
        var year = 1970
        while (true) {
            val yDays = if (isLeapYear(year)) 366L else 365L
            if (days < yDays) break
            days -= yDays
            year++
        }
        return year
    }

    fun shouldAutoSyncRtc(panelLocalEpochSec: Long, espIsoTime: String?): Pair<Boolean, Long?> {
        if (epochYear(panelLocalEpochSec) < MIN_VALID_YEAR) return false to null
        val espEpoch = parseIsoWallClockEpoch(espIsoTime)
        if (espEpoch == null || epochYear(espEpoch) < MIN_VALID_YEAR) {
            return true to espEpoch?.let { panelLocalEpochSec - it }
        }
        val diff = panelLocalEpochSec - espEpoch
        return (abs(diff) > RTC_SYNC_THRESHOLD_SEC) to diff
    }

    private fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)
}

data class FormattedLogEntry(
    val text: String,
    val customTs: String? = null,
    val step: Int? = null,
    val status: String = "INFO"
)
