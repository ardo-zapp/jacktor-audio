package com.jacktor.audiopanel.terminal

import com.jacktor.audiopanel.model.FlashProgressState
import com.jacktor.audiopanel.model.TerminalLogColor
import com.jacktor.audiopanel.repository.AmplifierRepository
import com.jacktor.audiopanel.service.FlashDialogLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupTerminalAndRtcTest {

    @Test
    fun colorClassificationMatchesCmdPy() {
        assertEquals(TerminalLogColor.RED, TerminalLogFormatter.classifyColor("LOG[ERROR][AMPLIFIER] smps_fault"))
        assertEquals(TerminalLogColor.RED, TerminalLogFormatter.classifyColor("ACK ERR: rtc_set_epoch: invalid"))
        assertEquals(TerminalLogColor.RED, TerminalLogFormatter.classifyColor("LOG[SETUP] [Step 5] QCC failed (FAIL)"))
        assertEquals(TerminalLogColor.YELLOW, TerminalLogFormatter.classifyColor("LOG[WARN][AMPLIFIER] thermal warning"))
        assertEquals(TerminalLogColor.CYAN, TerminalLogFormatter.classifyColor("LOG[SETUP] [Step 3] SMPS = 62.4 V [ PASS ] (PASS)"))
        assertEquals(TerminalLogColor.GREEN, TerminalLogFormatter.classifyColor("ACK OK: power = true"))
        assertEquals(TerminalLogColor.MAGENTA, TerminalLogFormatter.classifyColor("TX -> {\"type\":\"cmd\",\"cmd\":{\"power\":true}}"))
        assertEquals(TerminalLogColor.WHITE, TerminalLogFormatter.classifyColor("Plain diagnostic text"))
    }

    @Test
    fun rawFilterSuppressesNoiseAndFragments() {
        assertNull(TerminalLogFormatter.filterAndPrefixRawLine("{\"rt\":{\"vu\":10}}"))
        assertNull(TerminalLogFormatter.filterAndPrefixRawLine("BT_HCI: hcif mode change"))
        assertNull(TerminalLogFormatter.filterAndPrefixRawLine(",\"input\":\"aux\"}}"))
        assertEquals("LOG[ERROR][RAW] Guru Meditation Error: Core 0", TerminalLogFormatter.filterAndPrefixRawLine("Guru Meditation Error: Core 0"))
        assertEquals("LOG[WARN][RAW] W (123) TAG: low", TerminalLogFormatter.filterAndPrefixRawLine("W (123) TAG: low"))
    }

    @Test
    fun dedupAppendsNxCounter() {
        var id = 1L
        var logs = TerminalLogFormatter.appendWithDedup(emptyList(), { id++ }, "12:00:00", "LOG[INFO][AMPLIFIER] hello")
        logs = TerminalLogFormatter.appendWithDedup(logs, { id++ }, "12:00:01", "LOG[INFO][AMPLIFIER] hello")
        assertEquals(1, logs.size)
        assertEquals("LOG[INFO][AMPLIFIER] hello [2x]", logs.first().message)
        assertEquals(2, logs.first().repeatCount)
    }

    @Test
    fun failPathStaysRedAndNeverSynthesizesPass() {
        val repo = AmplifierRepository()
        repo.startPowerOnTerminal("Starting...")
        repo.processRawStreamLine("""{"type":"setup_progress","step":3,"msg":"Checking SMPS Main Power Relay","status":"RUNNING"}""")
        repo.processRawStreamLine("""{"type":"setup_progress","step":3,"msg":"Checking SMPS Main Power Relay: SMPS = 62.5 V [ PASS ]","status":"PASS","smps_v":62.5}""")
        repo.processRawStreamLine("""{"type":"setup_progress","step":5,"msg":"Bluetooth GAIA connection failed","status":"FAIL"}""")
        repo.processRawStreamLine("""{"type":"setup_report","status":"FAIL","results":{"rtc":"pass","ads1115":"pass","ds18b20":"pass","smps":"pass","smps_v":62.5,"spk_protect":"pass","bluetooth_gaia":"fail","bluetooth_gaia_rssi_dbm":"DISCONNECTED"}}""")
        // Subsequent runtime telemetry must NOT turn FAIL into PASS or dismiss terminal
        repo.processRawStreamLine("""{"type":"telemetry","hz1":{"time":"2026-12-20T14:20:00","states":{"on":true,"standby":false,"initializing":false}}}""")

        val st = repo.setupState.value
        assertTrue(st.isActive)
        assertEquals("FAIL", st.overallStatus)
        assertEquals("DISCONNECTED", st.btRssiLabel)
        assertTrue(st.reportReceived)
        assertEquals(62.5f, st.smpsV)
        assertTrue(st.logs.any { it.message.contains("SMPS = 62.5 V") })
        assertTrue(st.logs.any { it.message.contains("BLUETOOTH_GAIA_RSSI_DBM: DISCONNECTED") })
    }

    @Test
    fun passRequiresValidSetupReport() {
        val repo = AmplifierRepository()
        repo.startPowerOnTerminal("Starting...")
        // Even with states.on=true & initializing=false, no synthetic PASS without setup_report
        repo.processRawStreamLine("""{"type":"telemetry","hz1":{"time":"2026-12-20T14:20:00","states":{"on":true,"standby":false,"initializing":false}}}""")
        assertEquals("RUNNING", repo.setupState.value.overallStatus)
        assertFalse(repo.setupState.value.reportReceived)

        repo.processRawStreamLine("""{"type":"setup_report","status":"PASS","results":{"rtc":"pass","ads1115":"pass","ds18b20":"pass","smps":"pass","smps_v":63.1,"spk_protect":"pass","bluetooth_gaia":"pass","bluetooth_gaia_rssi_dbm":-54}}""")
        val st = repo.setupState.value
        assertEquals("PASS", st.overallStatus)
        assertTrue(st.reportReceived)
        assertEquals(-54, st.btRssiDbm)
        assertEquals("-54 dBm", st.btRssiLabel)
    }

    @Test
    fun repositorySuppressesNonCriticalRawLinesButShowsErrors() {
        val repo = AmplifierRepository()
        repo.startPowerOnTerminal("Starting...")
        repo.processRawStreamLine("random informational boot chatter")
        repo.processRawStreamLine("W (123) TAG: minor warning")
        repo.processRawStreamLine("Guru Meditation Error: Core 0 panic")

        val messages = repo.setupState.value.logs.map { it.message }
        assertFalse(messages.any { it.contains("random informational boot chatter") })
        assertFalse(messages.any { it.contains("minor warning") })
        assertTrue(messages.any { it.contains("LOG[ERROR][RAW] Guru Meditation Error: Core 0 panic") })
        assertEquals("FAIL", repo.setupState.value.overallStatus)
    }

    @Test
    fun rtcDriftAndValidityChecks() {
        val parsed = TerminalLogFormatter.parseIsoWallClockEpoch("2026-12-20T14:20:00")
        assertNotNull(parsed)
        assertEquals(2026, TerminalLogFormatter.epochYear(parsed))

        // Within 3s -> no sync
        assertFalse(TerminalLogFormatter.shouldAutoSyncRtc(parsed + 2L, "2026-12-20T14:20:00").first)
        // > 3s -> sync
        assertTrue(TerminalLogFormatter.shouldAutoSyncRtc(parsed + 10L, "2026-12-20T14:20:00").first)
        // Invalid panel year < 2026 -> never sync
        val oldEpoch = TerminalLogFormatter.parseIsoWallClockEpoch("2024-01-01T00:00:00")!!
        assertFalse(TerminalLogFormatter.shouldAutoSyncRtc(oldEpoch, "2026-12-20T14:20:00").first)
    }

    @Test
    fun flashDialogLatchPreventsDoubleAppearAfterDoneDismiss() {
        val latch = FlashDialogLatch()
        var cur = FlashProgressState()
        val active = FlashProgressState(active = true, phase = "flashing", percent = 40)
        val done = FlashProgressState(active = false, phase = "done", percent = 100)
        val idle = FlashProgressState()

        cur = latch.resolve(cur, active)
        assertTrue(cur.active)

        cur = latch.resolve(cur, done)
        assertEquals("done", cur.phase)

        // User or countdown closes the dialog while jacktor-api still keeps done for 5s
        latch.onDismiss()
        cur = FlashProgressState()

        // Lingering done polls must NOT re-open the dialog
        cur = latch.resolve(cur, done)
        assertEquals("idle", cur.phase)
        assertFalse(cur.active)

        // Server returns idle, clearing the latch
        cur = latch.resolve(cur, idle)
        assertEquals("idle", cur.phase)

        // Next real flash opens normally again
        cur = latch.resolve(cur, active)
        assertTrue(cur.active)
        assertEquals("flashing", cur.phase)
    }
}
