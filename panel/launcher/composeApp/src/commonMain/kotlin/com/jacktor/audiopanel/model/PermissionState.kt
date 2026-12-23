package com.jacktor.audiopanel.model

enum class PermissionTier {
    MODULE_OR_READY,
    ROOT,
    SHIZUKU,
    MANUAL
}

data class PanelPermissionStatus(
    val overlayGranted: Boolean = true,
    val notificationsGranted: Boolean = true,
    val mediaListenerGranted: Boolean = true,
    val batteryIgnored: Boolean = true,
    val tier: PermissionTier = PermissionTier.MODULE_OR_READY,
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val lastMessage: String = ""
) {
    val allGranted: Boolean
        get() = overlayGranted && notificationsGranted && mediaListenerGranted && batteryIgnored

    val grantedCount: Int
        get() = listOf(overlayGranted, notificationsGranted, mediaListenerGranted, batteryIgnored).count { it }

    val totalCount: Int = 4
}
