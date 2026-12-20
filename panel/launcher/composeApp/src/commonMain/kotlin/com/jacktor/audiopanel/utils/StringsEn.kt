package com.jacktor.audiopanel.utils

object StringsEn : AppDictionary {
    override val tabAudioMedia = "AUDIO & MEDIA"
    override val tabSystemAmp = "SYSTEM & AMP"
    override val channelStereo = "STEREO (L/R)"
    override val channelLeft = "LEFT (L-CH)"
    override val channelRight = "RIGHT (R-CH)"
    override val channelMono = "MONO (L+R)"
    override val channelModeTitle = "Audio Channel Routing (R/L)"
    override val channelModeDesc = "Select stereo output channel routing mode."

    override fun channelButtonText(mode: Int): String = when (mode) {
        1 -> "CH: LEFT (L)"
        2 -> "CH: RIGHT (R)"
        3 -> "CH: MONO"
        else -> "CH: STEREO"
    }

    override val settingsTabEndpoint = "CONNECTION & PANEL"
    override val settingsTabAudio = "AUDIO & DSP"
    override val settingsTabAmp = "AMPLIFIER & BT"
    override val settingsTabAnalyzer = "ANALYZER & ADC"
    override val settingsTabThermal = "THERMAL & FAN"
    override val noTrackTitle = "No Music Playing"
    override val noTrackArtist = "Ready for local or Bluetooth media"
    override val appLanguageTitle = "APP LANGUAGE"
    override val selectLanguage = "Select interface language:"
    override val apiEndpointTitle = "JACKTOR API ENDPOINT"
    override val apiEndpointDesc = "Port 80 for root modules (realme-bengal / universal), Port 8080 for non-root bridge, or panel LAN IP."
    override val securityPasswordTitle = "SECURITY & PASSWORD RESET"
    override val cancel = "CANCEL"
    override val confirm = "CONFIRM"
}
