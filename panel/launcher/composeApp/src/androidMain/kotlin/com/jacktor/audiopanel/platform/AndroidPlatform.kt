package com.jacktor.audiopanel.platform

import android.app.Activity
import android.media.AudioManager
import android.view.KeyEvent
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
import com.jacktor.audiopanel.model.AppShortcutInfo
import com.jacktor.audiopanel.model.InstalledAppInfo
import com.jacktor.audiopanel.model.MediaTrackInfo
import com.jacktor.audiopanel.model.PanelPermissionStatus
import com.jacktor.audiopanel.model.SerialBridgeStatus
import com.jacktor.audiopanel.parser.TelemetryParser
import com.jacktor.audiopanel.service.MediaAction
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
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
import java.lang.ref.WeakReference
import java.io.PrintWriter
import java.net.Socket

actual object PlatformClock {
    actual fun nowMs(): Long = System.currentTimeMillis()
    actual fun localOffsetSeconds(): Long =
        java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000L
    actual fun localTimeHms(): String {
        val cal = java.util.Calendar.getInstance()
        return String.format(
            java.util.Locale.US,
            "%02d:%02d:%02d",
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE),
            cal.get(java.util.Calendar.SECOND)
        )
    }
}

actual object PlatformLogger {
    actual fun d(tag: String, message: String) { Log.d(tag, message) }
    actual fun i(tag: String, message: String) { Log.i(tag, message) }
    actual fun w(tag: String, message: String) { Log.w(tag, message) }
    actual fun e(tag: String, message: String) { Log.e(tag, message) }
}

actual fun createPlatformHttpClient(): HttpClient = HttpClient(Android) {
    engine {
        // BusyBox CGI streams responses until the connection closes.
        connectTimeout = 4000
        socketTimeout = 10000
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

class AndroidPanelSessionStore(storage: PlatformStorage) : PanelSessionStore(storage) {
    override fun getAuthToken(baseUrl: String): String? {
        super.getAuthToken(baseUrl)?.let { return it }
        if (baseUrl != AppConfig.DEFAULT_API_BASE_URL) return null
        val (_, token) = runSu("cat ${AppConfig.MODULE_DIR}-universal/config/session_token 2>/dev/null || cat ${AppConfig.MODULE_DIR}/config/session_token 2>/dev/null")
        return token.trim().takeIf { it.matches(Regex("[a-fA-F0-9]{32,64}")) }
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
        val (code, out) = runSu("serial-bridge status 2>/dev/null")
        if (code == 0 && out.isNotBlank()) TelemetryParser.parseSerialBridgeStatus(out) else null
    }

    override fun checkUsbHardwarePresent(portPath: String): Boolean {
        return try { File(portPath).exists() } catch (_: Exception) { false }
    }
}

class AndroidDeviceController(private val appContext: Context) : PlatformDeviceController {
    private var hostActivityRef: WeakReference<Activity>? = null

    fun attachActivity(activity: Activity?) {
        hostActivityRef = if (activity != null) WeakReference(activity) else null
    }

    private fun startIntentSafe(intent: Intent): Boolean = try {
        val host = hostActivityRef?.get()
        if (host != null) {
            host.startActivity(intent)
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }
        true
    } catch (_: Exception) {
        false
    }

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

    override val supportsLocalMedia = true

    override fun sendLocalMedia(action: MediaAction): Boolean {
        val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return try {
            when (action) {
                MediaAction.VOLUME_DOWN, MediaAction.VOLUME_UP -> {
                    val direction = if (action == MediaAction.VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
                }
                else -> {
                    val code = when (action) {
                        MediaAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                        MediaAction.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        MediaAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                        else -> return false
                    }
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
            }
            true
        } catch (e: SecurityException) {
            Log.w("JacktorMedia", "Media action rejected: $action", e)
            false
        }
    }

    override fun getInstalledApps(): List<InstalledAppInfo> {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map {
                val pkg = it.activityInfo.packageName
                val label = it.loadLabel(pm).toString()
                val isSys = (it.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                InstalledAppInfo(label = label, packageName = pkg, isSystemApp = isSys)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    override fun getAppShortcuts(packageName: String): List<AppShortcutInfo> {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) return emptyList()
        return try {
            val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? android.content.pm.LauncherApps
                ?: return emptyList()
            val query = android.content.pm.LauncherApps.ShortcutQuery().apply {
                setPackage(packageName)
                setQueryFlags(
                    android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                )
            }
            val list = launcherApps.getShortcuts(query, android.os.Process.myUserHandle()) ?: return emptyList()
            list.take(6).mapNotNull { info ->
                val lbl = (info.shortLabel ?: info.longLabel)?.toString()?.trim().orEmpty()
                if (lbl.isEmpty()) null
                else AppShortcutInfo(id = info.id, packageName = info.`package`, label = lbl)
            }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun launchAppShortcut(packageName: String, shortcutId: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) return false
        return try {
            val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? android.content.pm.LauncherApps
                ?: return false
            launcherApps.startShortcut(packageName, shortcutId, null, null, android.os.Process.myUserHandle())
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun loadAppIcon(packageName: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val icon = appContext.packageManager.getApplicationIcon(packageName)
            val bitmap = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, bitmap.width, bitmap.height)
            icon.draw(android.graphics.Canvas(bitmap))
            bitmap.asImageBitmap()
        }.getOrNull()
    }

    override suspend fun loadShortcutIcon(packageName: String, shortcutId: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) return@withContext null
        runCatching {
            val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? android.content.pm.LauncherApps
                ?: return@runCatching null
            val query = android.content.pm.LauncherApps.ShortcutQuery().apply {
                setPackage(packageName)
                setShortcutIds(listOf(shortcutId))
                setQueryFlags(
                    android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                )
            }
            val info = launcherApps.getShortcuts(query, android.os.Process.myUserHandle())?.firstOrNull()
                ?: return@runCatching null
            val drawable = launcherApps.getShortcutIconDrawable(info, android.util.DisplayMetrics.DENSITY_XHIGH)
                ?: return@runCatching null
            val bitmap = android.graphics.Bitmap.createBitmap(72, 72, android.graphics.Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            drawable.draw(android.graphics.Canvas(bitmap))

            // Inspect inner-circle opacity and perceived luminance of visible pixels
            val cx = 36
            val cy = 36
            val rSq = 914 // r = 30.24
            var totalInCircle = 0
            var opaqueInCircle = 0
            var visibleCount = 0
            var lumaSum = 0.0
            val pixels = IntArray(72 * 72)
            bitmap.getPixels(pixels, 0, 72, 0, 0, 72, 72)
            for (y in 0 until 72) {
                val dy = y - cy
                for (x in 0 until 72) {
                    val dx = x - cx
                    val c = pixels[y * 72 + x]
                    val a = (c ushr 24) and 0xFF
                    if (dx * dx + dy * dy <= rSq) {
                        totalInCircle++
                        if (a >= 200) opaqueInCircle++
                    }
                    if (a >= 64) {
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        lumaSum += 0.299 * r + 0.587 * g + 0.114 * b
                        visibleCount++
                    }
                }
            }
            val needsBg = visibleCount > 0 && totalInCircle > 0 &&
                (opaqueInCircle.toFloat() / totalInCircle.toFloat()) < 0.78f
            if (needsBg) {
                val avgLuma = (lumaSum / visibleCount).toFloat()
                val bgColor = if (avgLuma < 120f) 0xFFE5E7EB.toInt() else 0xFF252D3A.toInt()
                val outBitmap = android.graphics.Bitmap.createBitmap(72, 72, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(outBitmap)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = bgColor
                    style = android.graphics.Paint.Style.FILL
                }
                canvas.drawCircle(36f, 36f, 36f, paint)
                drawable.setBounds(12, 12, 60, 60)
                drawable.draw(canvas)
                bitmap.recycle()
                outBitmap.asImageBitmap()
            } else {
                bitmap.asImageBitmap()
            }
        }.getOrNull()
    }

    override fun launchApp(packageName: String): Boolean {
        val intent = appContext.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return startIntentSafe(intent)
    }

    override fun openAppInfo(packageName: String): Boolean =
        startIntentSafe(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    override fun uninstallApp(packageName: String): Boolean =
        startIntentSafe(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")))

    override fun forceStopApp(packageName: String): Boolean =
        runSu("am force-stop $packageName").first == 0

    override fun resetPanelPasswordToDefault(): Boolean {
        val cmd = "printf 'username=${AppConfig.DEFAULT_USERNAME}\\npassword=${AppConfig.DEFAULT_PASSWORD}\\n' > ${AppConfig.AUTH_CONF_PATH} && chmod 600 ${AppConfig.AUTH_CONF_PATH}"
        return runSu(cmd).first == 0
    }

    override fun keepScreenOn(enabled: Boolean) {
        val host = hostActivityRef?.get() ?: return
        host.runOnUiThread {
            if (enabled) host.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else host.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private val _permissionStatus = MutableStateFlow(PanelPermissionStatus())
    override val permissionStatus: StateFlow<PanelPermissionStatus> = _permissionStatus.asStateFlow()

    var onRefreshPermissions: (() -> Unit)? = null
    var onAttemptAutoGrant: (() -> Unit)? = null
    var onRequestNotificationPermission: (() -> Boolean)? = null
    var onRequestShizukuPermission: (() -> Boolean)? = null

    fun updatePermissionStatus(status: PanelPermissionStatus) {
        _permissionStatus.value = status
    }

    override fun refreshPermissionStatus() {
        onRefreshPermissions?.invoke()
    }

    override fun attemptAutoGrantPermissions() {
        onAttemptAutoGrant?.invoke()
    }

    override fun requestNotificationPermission(): Boolean =
        onRequestNotificationPermission?.invoke() ?: false

    override fun openNotificationListenerSettings(): Boolean =
        startIntentSafe(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    override fun openBatteryOptimizationSettings(): Boolean {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${appContext.packageName}")
        )
        return startIntentSafe(direct) ||
            startIntentSafe(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    override fun requestShizukuPermission(): Boolean =
        onRequestShizukuPermission?.invoke() ?: false

    override fun openShizukuApp(): Boolean =
        launchApp("moe.shizuku.privileged.api")

    override fun canDrawOverlays(): Boolean =
        Settings.canDrawOverlays(appContext)

    override fun openOverlaySettings(): Boolean =
        startIntentSafe(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${appContext.packageName}")))

    override fun openSystemSettings(): Boolean =
        startIntentSafe(Intent(Settings.ACTION_SETTINGS))

    override fun openHomeSettings(): Boolean =
        startIntentSafe(Intent(Settings.ACTION_HOME_SETTINGS))

    override fun runShellCommand(command: String): Pair<Int, String> = runSu(command)
}

class AndroidPlatformContext(context: Context) : PlatformContext {
    private val appContext: Context = context.applicationContext
    override val storage: PlatformStorage = AndroidPlatformStorage(appContext)
    override val sessionStore: PanelSessionStore = AndroidPanelSessionStore(storage)
    override val socketClient: LocalSocketClient = AndroidLocalSocketClient()
    override val deviceController: AndroidDeviceController = AndroidDeviceController(appContext).apply {
        if (context is Activity) attachActivity(context)
    }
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
