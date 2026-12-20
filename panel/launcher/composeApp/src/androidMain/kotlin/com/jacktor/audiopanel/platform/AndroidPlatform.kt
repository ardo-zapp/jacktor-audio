package com.jacktor.audiopanel.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.jacktor.audiopanel.AppConfig
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.model.MediaTrackInfo
import com.jacktor.audiopanel.model.SerialBridgeStatus
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.service.MediaNotificationListenerService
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Socket

actual object PlatformClock {
    actual fun nowMs(): Long = System.currentTimeMillis()
}

actual object PlatformLogger {
    actual fun d(tag: String, message: String) { Log.d(tag, message) }
    actual fun i(tag: String, message: String) { Log.i(tag, message) }
    actual fun w(tag: String, message: String) { Log.w(tag, message) }
    actual fun e(tag: String, message: String) { Log.e(tag, message) }
}

actual fun createPlatformHttpClient(): HttpClient = HttpClient(CIO) {
    engine {
        requestTimeout = 0 // Allow long-lived SSE streams
    }
}

class AndroidPlatformStorage(context: Context) : PlatformStorage {
    private val prefs = context.getSharedPreferences("JacktorPanelPrefs", Context.MODE_PRIVATE)
    override fun getString(key: String, defaultValue: String): String = prefs.getString(key, defaultValue) ?: defaultValue
    override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun getInt(key: String, defaultValue: Int): Int = prefs.getInt(key, defaultValue)
    override fun putInt(key: String, value: Int) { prefs.edit().putInt(key, value).apply() }
    override fun getFloat(key: String, defaultValue: Float): Float = prefs.getFloat(key, defaultValue)
    override fun putFloat(key: String, value: Float) { prefs.edit().putFloat(key, value).apply() }
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = prefs.getBoolean(key, defaultValue)
    override fun putBoolean(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
}

class AndroidPanelSessionStore(private val storage: PlatformStorage) : PanelSessionStore {
    @Volatile
    private var cachedToken: String? = null

    override fun getAuthToken(baseUrl: String): String? {
        cachedToken?.takeIf { it.isNotBlank() }?.let { return it }
        val saved = storage.getString("session_token", "")
        if (saved.isNotBlank()) {
            cachedToken = saved
            return saved
        }
        // Optional root token lookup for local port 80 APatch/Magisk modules
        if (baseUrl.contains("127.0.0.1:80") || baseUrl.contains("localhost:80") || baseUrl.endsWith("127.0.0.1")) {
            val (code, out) = runSu("cat ${AppConfig.MODULE_DIR}/config/session_token 2>/dev/null | head -n 1")
            if (code == 0 && out.isNotBlank()) {
                val tok = out.trim()
                cachedToken = tok
                storage.putString("session_token", tok)
                return tok
            }
        }
        return null
    }

    override fun saveAuthToken(token: String) {
        cachedToken = token
        storage.putString("session_token", token)
    }

    override fun clearAuthToken() {
        cachedToken = null
        storage.putString("session_token", "")
    }

    override suspend fun login(client: HttpClient, baseUrl: String, username: String, password: String): Boolean {
        return try {
            val res = client.post("${baseUrl.trimEnd('/')}/cgi-bin/jacktor-api?action=login") {
                contentType(ContentType.Application.FormUrlEncoded)
                setBody("username=$username&password=$password")
            }
            if (res.status.isSuccess()) {
                val body = res.bodyAsText()
                val match = Regex("\"token\"\\s*:\\s*\"([^\"]+)\"").find(body)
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

class AndroidLocalSocketClient : LocalSocketClient {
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

    override fun readUnixLines(socketPath: String): Flow<String> = flow {
        LocalSocket().use { socket ->
            socket.connect(LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM))
            BufferedReader(InputStreamReader(socket.inputStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    emit(line)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun sendUnixLine(socketPath: String, line: String): Boolean = withContext(Dispatchers.IO) {
        try {
            LocalSocket().use { socket ->
                socket.connect(LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM))
                PrintWriter(socket.outputStream, true).println(line)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun querySerialBridgeStatus(): SerialBridgeStatus? = withContext(Dispatchers.IO) {
        val (code, out) = runSu("${AppConfig.MODULE_DIR}/system/bin/serial-bridge status 2>/dev/null")
        if (code == 0 && out.isNotBlank()) TelemetryParser.parseSerialBridgeStatus(out) else null
    }

    override fun checkUsbHardwarePresent(portPath: String): Boolean {
        return try { File(portPath).exists() } catch (_: Exception) { false }
    }
}

class AndroidDeviceController(private val activity: Activity) : PlatformDeviceController {
    override val platformName: String = "Android (${android.os.Build.MODEL})"
    override val supportsAppDrawer: Boolean = true
    override val supportsRootShell: Boolean = true
    override val supportsScreenPolicy: Boolean = true

    private val _mediaTrack = MutableStateFlow(MediaTrackInfo())
    override val mediaTrack: StateFlow<MediaTrackInfo> = _mediaTrack.asStateFlow()

    private val _coverBitmap = MutableStateFlow<ImageBitmap?>(null)
    override val coverBitmap: StateFlow<ImageBitmap?> = _coverBitmap.asStateFlow()

    fun syncMediaState(track: MediaTrackInfo, bitmap: android.graphics.Bitmap?) {
        _mediaTrack.value = track
        _coverBitmap.value = if (track.title.isNotBlank() && track.hasArtwork && bitmap != null) {
            bitmap.asImageBitmap()
        } else {
            null
        }
    }

    override fun sendMediaTransport(action: String): Boolean =
        MediaNotificationListenerService.sendTransportControl(action)

    override fun getInstalledApps(): List<InstalledAppInfo> {
        val pm = activity.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map {
                val pkg = it.activityInfo.packageName
                val label = it.loadLabel(pm).toString()
                InstalledAppInfo(label = label, packageName = pkg, isSystemApp = false)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    override fun launchApp(packageName: String): Boolean = try {
        val intent = activity.packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            activity.startActivity(intent)
            true
        } else false
    } catch (_: Exception) { false }

    override fun openAppInfo(packageName: String): Boolean = try {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        activity.startActivity(intent)
        true
    } catch (_: Exception) { false }

    override fun uninstallApp(packageName: String): Boolean = try {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
        activity.startActivity(intent)
        true
    } catch (_: Exception) { false }

    override fun forceStopApp(packageName: String): Boolean =
        runSu("am force-stop $packageName").first == 0

    override fun resetPanelPasswordToDefault(): Boolean {
        val cmd = "printf 'username=${AppConfig.DEFAULT_USERNAME}\\npassword=${AppConfig.DEFAULT_PASSWORD}\\n' > ${AppConfig.AUTH_CONF_PATH} && chmod 600 ${AppConfig.AUTH_CONF_PATH}"
        return runSu(cmd).first == 0
    }

    override fun keepScreenOn(enabled: Boolean) {
        activity.runOnUiThread {
            if (enabled) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun runShellCommand(command: String): Pair<Int, String> = runSu(command)
}

class AndroidPlatformContext(activity: Activity) : PlatformContext {
    override val storage: PlatformStorage = AndroidPlatformStorage(activity.applicationContext)
    override val sessionStore: PanelSessionStore = AndroidPanelSessionStore(storage)
    override val socketClient: LocalSocketClient = AndroidLocalSocketClient()
    override val deviceController: AndroidDeviceController = AndroidDeviceController(activity)
    override val httpClient: HttpClient = createPlatformHttpClient()
}

private fun runSu(command: String): Pair<Int, String> {
    return try {
        val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        val code = proc.waitFor()
        code to out.trim()
    } catch (_: Exception) {
        -1 to ""
    }
}
