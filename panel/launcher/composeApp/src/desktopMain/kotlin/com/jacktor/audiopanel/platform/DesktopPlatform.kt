package com.jacktor.audiopanel.platform

import androidx.compose.ui.graphics.ImageBitmap
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.model.MediaTrackInfo
import com.jacktor.audiopanel.model.SerialBridgeStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Socket
import java.util.Properties

actual object PlatformClock {
    actual fun nowMs(): Long = System.currentTimeMillis()
}

actual object PlatformLogger {
    actual fun d(tag: String, message: String) { println("[D/$tag] $message") }
    actual fun i(tag: String, message: String) { println("[I/$tag] $message") }
    actual fun w(tag: String, message: String) { System.err.println("[W/$tag] $message") }
    actual fun e(tag: String, message: String) { System.err.println("[E/$tag] $message") }
}

actual fun createPlatformHttpClient(): HttpClient = HttpClient(CIO) {
    engine {
        requestTimeout = 0 // Allow long-lived SSE streams
    }
}

class DesktopPlatformStorage : PlatformStorage {
    private val file = File(System.getProperty("user.home"), ".config/jacktor-launcher/prefs.properties")
    private val props = Properties()

    init {
        try {
            if (file.exists()) FileInputStream(file).use { props.load(it) }
        } catch (_: Exception) {}
    }

    private fun save() {
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { props.store(it, "Jacktor Audio Launcher Preferences") }
        } catch (_: Exception) {}
    }

    override fun getString(key: String, defaultValue: String): String = props.getProperty(key, defaultValue)
    override fun putString(key: String, value: String) { props.setProperty(key, value); save() }
    override fun getInt(key: String, defaultValue: Int): Int = props.getProperty(key)?.toIntOrNull() ?: defaultValue
    override fun putInt(key: String, value: Int) { props.setProperty(key, value.toString()); save() }
    override fun getFloat(key: String, defaultValue: Float): Float = props.getProperty(key)?.toFloatOrNull() ?: defaultValue
    override fun putFloat(key: String, value: Float) { props.setProperty(key, value.toString()); save() }
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = props.getProperty(key)?.toBooleanStrictOrNull() ?: defaultValue
    override fun putBoolean(key: String, value: Boolean) { props.setProperty(key, value.toString()); save() }
}

class DesktopPanelSessionStore(private val storage: PlatformStorage) : PanelSessionStore {
    override fun getAuthToken(baseUrl: String): String? =
        storage.getString("session_token", "").takeIf { it.isNotBlank() }

    override fun saveAuthToken(token: String) = storage.putString("session_token", token)
    override fun clearAuthToken() = storage.putString("session_token", "")

    override suspend fun login(client: HttpClient, baseUrl: String, username: String, password: String): Boolean {
        return try {
            val res = client.post("${baseUrl.trimEnd('/')}/cgi-bin/jacktor-api?action=login") {
                contentType(ContentType.Application.FormUrlEncoded)
                setBody("username=$username&password=$password")
            }
            if (res.status.isSuccess()) {
                val match = Regex("\"token\"\\s*:\\s*\"([^\"]+)\"").find(res.bodyAsText())
                match?.groupValues?.getOrNull(1)?.let {
                    saveAuthToken(it)
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}

class DesktopLocalSocketClient : LocalSocketClient {
    override val isSupported: Boolean = true

    override fun readTcpLines(host: String, port: Int): Flow<String> = flow {
        Socket(host, port).use { socket ->
            socket.soTimeout = 10000
            BufferedReader(InputStreamReader(socket.getInputStream())).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    emit(line)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun sendTcpLine(host: String, port: Int, line: String): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket(host, port).use { socket ->
                socket.soTimeout = 2000
                PrintWriter(socket.getOutputStream(), true).println(line)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun readUnixLines(socketPath: String): Flow<String> = emptyFlow()
    override suspend fun sendUnixLine(socketPath: String, line: String): Boolean = false
    override suspend fun querySerialBridgeStatus(): SerialBridgeStatus? = null
    override fun checkUsbHardwarePresent(portPath: String): Boolean = File(portPath).exists()
}

class DesktopDeviceController : PlatformDeviceController {
    override val platformName: String = "Desktop (${System.getProperty("os.name")})"
    override val supportsAppDrawer: Boolean = false
    override val supportsRootShell: Boolean = false
    override val supportsScreenPolicy: Boolean = false

    override val mediaTrack: StateFlow<MediaTrackInfo> = MutableStateFlow(MediaTrackInfo()).asStateFlow()
    override val coverBitmap: StateFlow<ImageBitmap?> = MutableStateFlow<ImageBitmap?>(null).asStateFlow()

    override fun sendMediaTransport(action: String): Boolean = false
    override fun getInstalledApps(): List<InstalledAppInfo> = emptyList()
    override fun launchApp(packageName: String): Boolean = false
    override fun openAppInfo(packageName: String): Boolean = false
    override fun uninstallApp(packageName: String): Boolean = false
    override fun forceStopApp(packageName: String): Boolean = false
    override fun resetPanelPasswordToDefault(): Boolean = false
    override fun keepScreenOn(enabled: Boolean) {}
    override fun runShellCommand(command: String): Pair<Int, String> = -1 to "Unsupported on Desktop"
}

class DesktopPlatformContext : PlatformContext {
    override val storage: PlatformStorage = DesktopPlatformStorage()
    override val sessionStore: PanelSessionStore = DesktopPanelSessionStore(storage)
    override val socketClient: LocalSocketClient = DesktopLocalSocketClient()
    override val deviceController: PlatformDeviceController = DesktopDeviceController()
    override val httpClient: HttpClient = createPlatformHttpClient()
}
