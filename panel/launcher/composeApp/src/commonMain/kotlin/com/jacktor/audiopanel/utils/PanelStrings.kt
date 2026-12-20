package com.jacktor.audiopanel.utils

import androidx.compose.runtime.mutableStateOf
import com.jacktor.audiopanel.platform.PlatformStorage

enum class AppLanguage(val code: String, val displayName: String) {
    INDONESIAN("id", "Bahasa Indonesia"),
    ENGLISH("en", "English");

    companion object {
        fun fromCode(code: String?): AppLanguage = when (code?.lowercase()) {
            "en" -> ENGLISH
            else -> INDONESIAN
        }
    }
}

object LanguageController {
    val currentLanguage = mutableStateOf(AppLanguage.INDONESIAN)

    fun init(storage: PlatformStorage) {
        currentLanguage.value = AppLanguage.fromCode(storage.getString("app_language", "id"))
    }

    fun setLanguage(storage: PlatformStorage, lang: AppLanguage) {
        currentLanguage.value = lang
        storage.putString("app_language", lang.code)
    }
}

interface AppDictionary {
    val tabAudioMedia: String
    val tabSystemAmp: String
    val channelStereo: String
    val channelLeft: String
    val channelRight: String
    val channelMono: String
    val channelModeTitle: String
    val channelModeDesc: String
    fun channelButtonText(mode: Int): String
    val settingsTabEndpoint: String
    val settingsTabAudio: String
    val settingsTabAmp: String
    val settingsTabAnalyzer: String
    val settingsTabThermal: String
    val noTrackTitle: String
    val noTrackArtist: String
    val appLanguageTitle: String
    val selectLanguage: String
    val apiEndpointTitle: String
    val apiEndpointDesc: String
    val securityPasswordTitle: String
    val cancel: String
    val confirm: String
}

object PanelStrings {
    fun current(lang: AppLanguage = LanguageController.currentLanguage.value): AppDictionary =
        if (lang == AppLanguage.INDONESIAN) StringsId else StringsEn

    fun tabAudioMedia(lang: AppLanguage = LanguageController.currentLanguage.value) = current(lang).tabAudioMedia
    fun tabSystemAmp(lang: AppLanguage = LanguageController.currentLanguage.value) = current(lang).tabSystemAmp
    fun channelButtonText(mode: Int, lang: AppLanguage = LanguageController.currentLanguage.value) = current(lang).channelButtonText(mode)
    fun noTrackTitle(lang: AppLanguage = LanguageController.currentLanguage.value) = current(lang).noTrackTitle
    fun noTrackArtist(lang: AppLanguage = LanguageController.currentLanguage.value) = current(lang).noTrackArtist
}

fun formatDecimal(value: Float, decimals: Int = 1): String {
    if (!value.isFinite()) return "--"
    val factor = when (decimals) {
        0 -> 1.0
        1 -> 10.0
        2 -> 100.0
        else -> 10.0
    }
    val rounded = kotlin.math.round(value * factor).toLong()
    val sign = if (rounded < 0) "-" else ""
    val absVal = kotlin.math.abs(rounded)
    val factorLong = factor.toLong()
    val intPart = absVal / factorLong
    if (decimals == 0) return "$sign$intPart"
    val fracPart = (absVal % factorLong).toString().padStart(decimals, '0')
    return "$sign$intPart.$fracPart"
}
