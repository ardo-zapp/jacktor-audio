package com.jacktor.audiopanel.service

import com.jacktor.audiopanel.model.NvsSettings
import com.jacktor.audiopanel.model.TelemetryPacket
import com.jacktor.audiopanel.parser.TelemetryParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaControlsTest {
    private val nvs = NvsSettings(chMode = 3, eqPreset = 6, bassBoost = true, audio3d = false)
    private val root = RootChannel("panel", 2)
    private val ready = BluetoothLink(powered = true, spp = true)
    private val local = MediaControls(ready, nvs, root, true)
    private val bt = local.copy(link = ready.copy(audioInput = true))

    private fun MediaControls.route(action: MediaAction, playing: Boolean = false) = buildList<String> {
        dispatch(action, playing, { add("android:$it") }, { add("root:${it.mode}") },
            { add(it) }, StereoLabAdapter { add("stereolab") })
    }

    @Test fun sppAloneNeverRoutesMediaToQcc() {
        val packet = TelemetryParser.parseLine("""{"rt":{"qcc_pwr":true,"spp_connected":true,"bt_status":"active","bt_state":"aux"}}""")!!
        val link = BluetoothLink().update(packet)
        assertTrue(link.isBtModuleReady)
        assertFalse(link.isBtAudioConnected)
        assertEquals(ControlMode.LOCAL_SYSTEM, local.capabilities.mode)
        for (key in MediaAction.entries) {
            val expected = when (key) {
                MediaAction.CHANNEL -> listOf("root:0")
                MediaAction.EQ_PRESET, MediaAction.BASS, MediaAction.AUDIO_3D -> emptyList()
                else -> listOf("android:$key")
            }
            assertEquals(expected, local.route(key))
        }
    }

    @Test fun qccGetsExactlyOneCommandPerButton() {
        val commands = listOf("prev" to true, "play" to true, "next" to true, "voldown" to true,
            "volup" to true, "setchannel" to 0, "setbass" to 0, "set3d" to 1, "setpreset" to 0)
        assertEquals(ControlMode.BLUETOOTH, bt.capabilities.mode)
        assertEquals(commands.size, MediaAction.entries.size)
        for ((key, command) in MediaAction.entries.zip(commands)) {
            val (name, value) = command
            assertEquals("""{"type":"cmd","cmd":{"$name":$value}}""", bt.route(key).single())
        }
        assertEquals("""{"type":"cmd","cmd":{"pause":true}}""", bt.route(MediaAction.PLAY_PAUSE, true).single())
    }

    @Test fun profileAndNvsGateControlsIndependently() {
        assertTrue(local.copy(root = null).route(MediaAction.CHANNEL).isEmpty())
        assertEquals(listOf("root:3"), local.copy(nvs = null).route(MediaAction.CHANNEL))
        assertTrue(local.copy(androidAvailable = false).route(MediaAction.NEXT).isEmpty())
        val partial = bt.copy(root = null, nvs = NvsSettings())
        assertTrue(partial.route(MediaAction.CHANNEL).isEmpty())
        assertTrue(partial.route(MediaAction.BASS).isEmpty())
        assertTrue(partial.route(MediaAction.AUDIO_3D).isEmpty())
        assertTrue(partial.route(MediaAction.EQ_PRESET).isEmpty())
        assertEquals(1, partial.route(MediaAction.NEXT).size)
        assertEquals(2, TelemetryParser.parsePanelStatus("""{"success":true,"channel_mode":2}""")?.channelMode)
        assertEquals(null, TelemetryParser.parsePanelStatus("""{"success":true,"mode":"bridge"}""")?.channelMode)
    }

    @Test fun inputTransitionsAndLinkLoss() {
        val slow = TelemetryParser.parseLine("""{"hz1":{"bt":{"qcc_pwr":true,"spp_connected":true},"inputs":{"bt":true}}}""")!!
        val link = BluetoothLink().update(slow)
        assertTrue(link.isBtAudioConnected)
        val streaming = link.update(TelemetryPacket(type = "log", msg = "  Desc: Device Status -> STREAMING AUDIO (A2DP)"))
        assertEquals(true, streaming.streaming)
        val lost = streaming.update(TelemetryParser.parseLine("""{"rt":{"spp_connected":false,"input":"bt"}}""")!!)
        assertTrue(lost.isBtAudioConnected)
        assertFalse(lost.isBtModuleReady)
        assertTrue(MediaAction.entries.all { local.copy(link = lost).route(it).isEmpty() })
        val aux = lost.update(TelemetryParser.parseLine("""{"rt":{"input":"aux"}}""")!!)
        assertEquals(ControlMode.LOCAL_SYSTEM, local.copy(link = aux).capabilities.mode)
        assertEquals(BluetoothLink(), link.update(TelemetryParser.parseLine("""{"rt":{"pwr":false}}""")!!))
    }

    @Test fun channelAndPresetUseReportedValues() {
        val slow = TelemetryParser.parseLine("""{"hz1":{"nvs":{"eq_preset":0,"ch_mode":1,"bass_boost":false,"audio_3d":true}}}""")!!
        val board = bt.copy(nvs = slow.hz1?.nvs, root = null)
        assertEquals("""{"type":"cmd","cmd":{"setpreset":1}}""", board.route(MediaAction.EQ_PRESET).single())
        assertEquals("""{"type":"cmd","cmd":{"setchannel":2}}""", board.route(MediaAction.CHANNEL).single())
        assertEquals("""{"type":"cmd","cmd":{"setbass":1}}""", board.route(MediaAction.BASS).single())
        assertEquals("""{"type":"cmd","cmd":{"set3d":0}}""", board.route(MediaAction.AUDIO_3D).single())
        assertTrue(bt.copy(nvs = NvsSettings(eqPreset = 7)).route(MediaAction.EQ_PRESET).isEmpty())
    }
}
