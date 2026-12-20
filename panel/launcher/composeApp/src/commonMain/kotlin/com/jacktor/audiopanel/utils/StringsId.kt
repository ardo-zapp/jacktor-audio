package com.jacktor.audiopanel.utils

object StringsId : AppDictionary {
    override val tabAudioMedia = "AUDIO & MEDIA"
    override val tabSystemAmp = "SISTEM & AMP"
    override val channelStereo = "STEREO (L/R)"
    override val channelLeft = "KIRI (L-CH)"
    override val channelRight = "KANAN (R-CH)"
    override val channelMono = "MONO (L+R)"
    override val channelModeTitle = "Routing Kanal Audio (R/L)"
    override val channelModeDesc = "Pilih mode kanal output audio stereo."

    override fun channelButtonText(mode: Int): String = when (mode) {
        1 -> "CH: KIRI (L)"
        2 -> "CH: KANAN (R)"
        3 -> "CH: MONO"
        else -> "CH: STEREO"
    }

    override val settingsTabEndpoint = "KONEKSI & PANEL"
    override val settingsTabAudio = "AUDIO & DSP"
    override val settingsTabAmp = "AMPLIFIER & BT"
    override val settingsTabAnalyzer = "ANALYZER & ADC"
    override val settingsTabThermal = "TERMAL & FAN"
    override val noTrackTitle = "Tidak Ada Musik Diputar"
    override val noTrackArtist = "Siap memutar media lokal atau Bluetooth"
    override val appLanguageTitle = "BAHASA APLIKASI"
    override val selectLanguage = "Pilih bahasa antarmuka:"
    override val apiEndpointTitle = "ENDPOINT JACKTOR API"
    override val apiEndpointDesc = "Port 80 untuk modul root (realme-bengal / universal), Port 8080 untuk panel/bridge non-root, atau IP LAN panel."
    override val securityPasswordTitle = "KEAMANAN & RESET PASSWORD"
    override val cancel = "BATAL"
    override val confirm = "KONFIRMASI"
}
