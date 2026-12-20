package com.jacktor.audiopanel.platform

import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.model.MediaTrackInfo
import com.jacktor.audiopanel.model.SerialBridgeStatus
import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure KMP platform clock (no java.lang.System dependency in commonMain).
 */
expect object PlatformClock {
    fun nowMs(): Long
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
 * Platform-specific Ktor HttpClient factory (OkHttp on Android, CIO on Desktop JVM).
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
 * Android root mode can read session_token & auth.conf via su; non-root/Desktop uses HTTP login.
 */
interface PanelSessionStore {
    fun getAuthToken(baseUrl: String): String?
    fun saveAuthToken(token: String)
    fun clearAuthToken()
    fun readDefaultPassword(): String = AppConfig.DEFAULT_PASSWORD
    suspend fun login(client: HttpClient, baseUrl: String, username: String, password: String): Boolean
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

    fun sendMediaTransport(action: String): Boolean
    fun getInstalledApps(): List<InstalledAppInfo>
    fun launchApp(packageName: String): Boolean
    fun openAppInfo(packageName: String): Boolean
    fun uninstallApp(packageName: String): Boolean
    fun forceStopApp(packageName: String): Boolean
    fun resetPanelPasswordToDefault(): Boolean
    fun keepScreenOn(enabled: Boolean)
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
