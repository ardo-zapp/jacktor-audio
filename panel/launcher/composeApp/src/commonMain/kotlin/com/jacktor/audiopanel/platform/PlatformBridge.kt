package com.jacktor.audiopanel.platform

import com.jacktor.audiopanel.model.AppShortcutInfo
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.model.PanelPermissionStatus
import com.jacktor.audiopanel.service.MediaAction
import com.jacktor.audiopanel.model.MediaTrackInfo
import com.jacktor.audiopanel.model.SerialBridgeStatus
import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure KMP platform clock (no java.lang.System dependency in commonMain).
 */
expect object PlatformClock {
    fun nowMs(): Long
    fun localOffsetSeconds(): Long
    fun localTimeHms(): String
}

/**
 * Pure KMP logger abstraction.
 */
expect object PlatformLogger {
    fun d(tag: String, message: String)
    fun i(tag: String, message: String)
    fun w(tag: String, message: String)
    fun e(tag: String, message: String)
}

/**
 * Platform-specific Ktor HttpClient factory (Android engine on Android, OkHttp on desktop).
 */
expect fun createPlatformHttpClient(): HttpClient

/**
 * Platform key-value storage (SharedPreferences on Android, Properties file on Desktop).
 */
interface PlatformStorage {
    fun getString(key: String, defaultValue: String): String
    fun putString(key: String, value: String)
    fun getInt(key: String, defaultValue: Int): Int
    fun putInt(key: String, value: Int)
    fun getFloat(key: String, defaultValue: Float): Float
    fun putFloat(key: String, value: Float)
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

/**
 * Authentication / session store for Jacktor API (Port 80 root modules or Port 8080 bridge).
 * Android can read the local module session token. Other endpoints use HTTP login.
 */
open class PanelSessionStore(protected val storage: PlatformStorage) {
    open fun getAuthToken(baseUrl: String): String? =
        storage.getString("session_token:$baseUrl", "").takeIf { it.isNotBlank() }

    fun clearAuthToken(baseUrl: String) = storage.putString("session_token:$baseUrl", "")

    suspend fun login(client: HttpClient, baseUrl: String, username: String, password: String): Boolean {
        val response = client.submitForm("$baseUrl/cgi-bin/jacktor-api", parameters {
            append("action", "auth_login")
            append("user", username)
            append("pass", password)
        })
        if (!response.status.isSuccess()) return false
        val data = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        if (data["success"]?.jsonPrimitive?.content != "true") return false
        val token = data["token"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return false
        storage.putString("session_token:$baseUrl", token)
        return true
    }
}

/**
 * Optional local TCP (127.0.0.1:7777) or Unix domain socket bridge fallback.
 */
interface LocalSocketClient {
    val isSupported: Boolean
    fun readTcpLines(host: String, port: Int): Flow<String>
    suspend fun sendTcpLine(host: String, port: Int, line: String): Boolean
    fun readUnixLines(socketPath: String): Flow<String>
    suspend fun sendUnixLine(socketPath: String, line: String): Boolean
    suspend fun querySerialBridgeStatus(): SerialBridgeStatus?
    fun checkUsbHardwarePresent(portPath: String): Boolean
}

/**
 * Platform capabilities for media playback, app drawer, and Android-only system actions.
 */
interface PlatformDeviceController {
    val platformName: String
    val supportsAppDrawer: Boolean
    val supportsRootShell: Boolean
    val supportsScreenPolicy: Boolean

    val mediaTrack: StateFlow<MediaTrackInfo>
    val coverBitmap: StateFlow<ImageBitmap?>

    val supportsLocalMedia: Boolean get() = false
    fun sendLocalMedia(action: MediaAction): Boolean = false
    fun getInstalledApps(): List<InstalledAppInfo>
    fun getAppShortcuts(packageName: String): List<AppShortcutInfo> = emptyList()
    fun launchAppShortcut(packageName: String, shortcutId: String): Boolean = false
    suspend fun loadAppIcon(packageName: String): ImageBitmap? = null
    suspend fun loadShortcutIcon(packageName: String, shortcutId: String): ImageBitmap? = null
    fun launchApp(packageName: String): Boolean
    fun openAppInfo(packageName: String): Boolean
    fun uninstallApp(packageName: String): Boolean
    fun forceStopApp(packageName: String): Boolean
    fun resetPanelPasswordToDefault(): Boolean
    fun keepScreenOn(enabled: Boolean)
    fun canDrawOverlays(): Boolean = false
    fun openOverlaySettings(): Boolean = false
    fun openSystemSettings(): Boolean = false
    fun openHomeSettings(): Boolean = false
    val permissionStatus: StateFlow<PanelPermissionStatus>
    fun refreshPermissionStatus() {}
    fun attemptAutoGrantPermissions() {}
    fun requestNotificationPermission(): Boolean = false
    fun openNotificationListenerSettings(): Boolean = false
    fun openBatteryOptimizationSettings(): Boolean = false
    fun requestShizukuPermission(): Boolean = false
    fun openShizukuApp(): Boolean = false
    fun runShellCommand(command: String): Pair<Int, String>
}

/**
 * Injected dependency bundle supplied by :androidApp or :desktopApp.
 */
interface PlatformContext {
    val storage: PlatformStorage
    val sessionStore: PanelSessionStore
    val socketClient: LocalSocketClient
    val deviceController: PlatformDeviceController
    val httpClient: HttpClient
}
