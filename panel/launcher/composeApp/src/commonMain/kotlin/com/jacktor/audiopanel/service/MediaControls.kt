package com.jacktor.audiopanel.service

import com.jacktor.audiopanel.model.NvsSettings
import com.jacktor.audiopanel.model.TelemetryPacket
import com.jacktor.audiopanel.parser.TelemetryParser

enum class ControlMode { BLUETOOTH, LOCAL_SYSTEM, STEREOLAB_API }
enum class MediaBackend { ANDROID, ROOT_CGI, QCC, STEREOLAB_API, DISABLED }
enum class MediaAction { PREVIOUS, PLAY_PAUSE, NEXT, VOLUME_DOWN, VOLUME_UP, CHANNEL, BASS, AUDIO_3D, EQ_PRESET }

fun interface StereoLabAdapter {
    fun send(action: MediaAction)
}

// The firmware debounces the QCC status pin. SPP alone only proves a control link.
data class BluetoothLink(
    val powered: Boolean = false,
    val spp: Boolean = false,
    val audioInput: Boolean = false,
    val fault: Boolean = false,
    val streaming: Boolean? = null
) {
    val isBtModuleReady get() = powered && spp && !fault
    val isBtAudioConnected get() = powered && audioInput && !fault

    fun update(packet: TelemetryPacket): BluetoothLink {
        val rt = packet.rt
        val slow = packet.hz1
        if (rt == null && slow == null) {
            if (!isBtAudioConnected || !isBtModuleReady || packet.type != "log") return this
            // Optional GAIA event 5. Never infer playback from Android metadata.
            return when (packet.msg?.trim()) {
                "Desc: Device Status -> STREAMING AUDIO (A2DP)" -> copy(streaming = true)
                "Desc: Device Status -> CONNECTED" -> copy(streaming = false)
                else -> this
            }
        }
        if ((rt?.pwr ?: slow?.states?.on) == false) return BluetoothLink()
        val next = copy(
            powered = rt?.qccPwr ?: slow?.bt?.qccPwr ?: powered,
            spp = rt?.sppConnected ?: slow?.bt?.sppConnected ?: spp,
            audioInput = (rt?.btState ?: rt?.input)?.let { it == "bt" } ?: slow?.inputs?.bt ?: audioInput,
            fault = rt?.qccFault ?: fault
        )
        return if (next.isBtModuleReady && next.isBtAudioConnected) next else next.copy(streaming = null)
    }
}

data class RootChannel(val endpoint: String, val mode: Int)

data class MediaControlCapabilities(
    val mode: ControlMode,
    val transport: MediaBackend,
    val volume: MediaBackend,
    val channelMode: MediaBackend,
    val bassBoost: MediaBackend,
    val audio3d: MediaBackend,
    val eqPreset: MediaBackend
) {
    fun target(action: MediaAction) = when (action) {
        MediaAction.PREVIOUS, MediaAction.PLAY_PAUSE, MediaAction.NEXT -> transport
        MediaAction.VOLUME_DOWN, MediaAction.VOLUME_UP -> volume
        MediaAction.CHANNEL -> channelMode
        MediaAction.BASS -> bassBoost
        MediaAction.AUDIO_3D -> audio3d
        MediaAction.EQ_PRESET -> eqPreset
    }
}

data class MediaControls(
    val link: BluetoothLink,
    val nvs: NvsSettings?,
    val root: RootChannel?,
    val androidAvailable: Boolean
) {
    private val bt = link.isBtAudioConnected
    private val disabled = MediaBackend.DISABLED
    private val qcc = if (bt && link.isBtModuleReady) MediaBackend.QCC else disabled
    private val transport = if (!bt && androidAvailable) MediaBackend.ANDROID else qcc
    val channel = nvs?.chMode?.takeIf { it in 0..3 } ?: root?.mode?.takeUnless { bt }
    val preset = nvs?.eqPreset?.takeIf { it in 0..6 }
    val capabilities = MediaControlCapabilities(
        mode = if (bt) ControlMode.BLUETOOTH else ControlMode.LOCAL_SYSTEM,
        transport = transport,
        volume = transport,
        channelMode = when {
            channel == null -> disabled
            bt -> qcc
            root != null -> MediaBackend.ROOT_CGI
            else -> disabled
        },
        bassBoost = if (nvs?.bassBoost != null) qcc else disabled,
        audio3d = if (nvs?.audio3d != null) qcc else disabled,
        eqPreset = if (preset != null) qcc else disabled
    )

    fun dispatch(
        action: MediaAction,
        playing: Boolean,
        android: (MediaAction) -> Unit,
        rootChannel: (RootChannel) -> Unit,
        amplifier: (String) -> Unit,
        stereoLab: StereoLabAdapter? = null
    ) {
        when (capabilities.target(action)) {
            MediaBackend.DISABLED -> return
            MediaBackend.ANDROID -> android(action)
            MediaBackend.ROOT_CGI -> rootChannel(requireNotNull(root).copy(mode = (requireNotNull(channel) + 1) % 4))
            MediaBackend.STEREOLAB_API -> stereoLab?.send(action)
            MediaBackend.QCC -> amplifier(when (action) {
                MediaAction.PREVIOUS -> TelemetryParser.buildMediaCommand("prev")
                MediaAction.PLAY_PAUSE -> TelemetryParser.buildMediaCommand(if (playing) "pause" else "play")
                MediaAction.NEXT -> TelemetryParser.buildMediaCommand("next")
                MediaAction.VOLUME_DOWN -> TelemetryParser.buildMediaCommand("voldown")
                MediaAction.VOLUME_UP -> TelemetryParser.buildMediaCommand("volup")
                MediaAction.CHANNEL -> TelemetryParser.buildMediaCommand("setchannel", (requireNotNull(channel) + 1) % 4)
                MediaAction.BASS -> TelemetryParser.buildMediaCommand("setbass", if (nvs?.bassBoost == true) 0 else 1)
                MediaAction.AUDIO_3D -> TelemetryParser.buildMediaCommand("set3d", if (nvs?.audio3d == true) 0 else 1)
                MediaAction.EQ_PRESET -> TelemetryParser.buildMediaCommand("setpreset", (requireNotNull(preset) + 1) % 7)
            })
        }
    }
}
