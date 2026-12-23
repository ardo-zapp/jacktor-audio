package com.jacktor.audiopanel

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.jacktor.audiopanel.model.PanelPermissionStatus
import com.jacktor.audiopanel.model.PermissionTier
import com.jacktor.audiopanel.platform.AndroidDeviceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 4-tier permission manager:
 *   Tier 1: Root module (APatch/KernelSU/Magisk service.sh) already granted everything.
 *   Tier 2: Direct root shell (`su`) grants missing permissions automatically.
 *   Tier 3: Shizuku (if installed, running, and authorized) executes the same grant script.
 *   Tier 4: Normal/non-rooted device falls back to guided manual permission UI.
 */
object PanelPermissionManager {
    private const val TAG = "PanelPermMgr"
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    const val REQ_SHIZUKU_PERMISSION = 2041
    const val REQ_POST_NOTIFICATIONS = 2042

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun buildGrantScript(packageName: String): String {
        val listener = "$packageName/$packageName.service.MediaNotificationListenerService"
        return buildString {
            append("pm grant $packageName android.permission.POST_NOTIFICATIONS 2>/dev/null || true; ")
            append("pm grant $packageName android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true; ")
            append("pm grant $packageName android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true; ")
            append("appops set $packageName SYSTEM_ALERT_WINDOW allow 2>/dev/null || true; ")
            append("appops set $packageName WRITE_SECURE_SETTINGS allow 2>/dev/null || true; ")
            append("appops set $packageName MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true; ")
            append("appops set $packageName REQUEST_INSTALL_PACKAGES allow 2>/dev/null || true; ")
            append("appops set $packageName RUN_IN_BACKGROUND allow 2>/dev/null || true; ")
            append("appops set $packageName RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true; ")
            append("dumpsys deviceidle whitelist +$packageName 2>/dev/null || true; ")
            append("CURR=\"\$(settings get secure enabled_notification_listeners 2>/dev/null)\"; ")
            append("case \"\$CURR\" in *\"$listener\"*) ;; \"\"|\"null\") settings put secure enabled_notification_listeners \"$listener\" ;; *) settings put secure enabled_notification_listeners \"\${CURR}:$listener\" ;; esac")
        }
    }

    fun inspect(
        context: Context,
        tier: PermissionTier = PermissionTier.MANUAL,
        lastMessage: String = ""
    ): PanelPermissionStatus {
        val appCtx = context.applicationContext
        val pkg = appCtx.packageName

        val overlayGranted = Settings.canDrawOverlays(appCtx)
        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appCtx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val listenerComponent = "$pkg/$pkg.service.MediaNotificationListenerService"
        val enabledListeners = Settings.Secure.getString(
            appCtx.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val mediaListenerGranted = enabledListeners.contains(listenerComponent) ||
            enabledListeners.contains("$pkg/.service.MediaNotificationListenerService")

        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(pkg) ?: true

        val shizukuInstalled = runCatching {
            appCtx.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
            true
        }.getOrDefault(false)
        val shizukuRunning = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val shizukuGranted = if (shizukuRunning) {
            runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else {
            false
        }

        val allGranted = overlayGranted && notificationsGranted && mediaListenerGranted && batteryIgnored
        val resolvedTier = if (allGranted && tier == PermissionTier.MANUAL) {
            PermissionTier.MODULE_OR_READY
        } else {
            tier
        }

        return PanelPermissionStatus(
            overlayGranted = overlayGranted,
            notificationsGranted = notificationsGranted,
            mediaListenerGranted = mediaListenerGranted,
            batteryIgnored = batteryIgnored,
            tier = resolvedTier,
            shizukuInstalled = shizukuInstalled,
            shizukuRunning = shizukuRunning,
            shizukuPermissionGranted = shizukuGranted,
            lastMessage = lastMessage
        )
    }

    fun refresh(context: Context, controller: AndroidDeviceController, message: String = "") {
        val current = controller.permissionStatus.value
        val updated = inspect(context, tier = current.tier, lastMessage = message.ifBlank { current.lastMessage })
        controller.updatePermissionStatus(updated)
    }

    fun attemptAutoGrant(context: Context, controller: AndroidDeviceController) {
        val appCtx = context.applicationContext
        scope.launch {
            val initial = inspect(appCtx)
            if (initial.allGranted) {
                Log.i(TAG, "All permissions already granted (Module/Ready)")
                controller.updatePermissionStatus(
                    initial.copy(
                        tier = PermissionTier.MODULE_OR_READY,
                        lastMessage = "All permissions granted (Module/Ready)"
                    )
                )
                return@launch
            }

            val script = buildGrantScript(appCtx.packageName)

            // Tier 2: Root shell (`su`)
            if (hasRootAccess()) {
                Log.i(TAG, "Granting missing permissions via Root (su)...")
                runSu(script)
                val afterRoot = inspect(appCtx, tier = PermissionTier.ROOT, lastMessage = "Applied via Root (su)")
                controller.updatePermissionStatus(afterRoot)
                return@launch
            }

            // Tier 3: Shizuku (if running)
            if (initial.shizukuRunning) {
                if (initial.shizukuPermissionGranted) {
                    Log.i(TAG, "Granting missing permissions via Shizuku...")
                    val ok = runViaShizuku(script)
                    val msg = if (ok) "Applied via Shizuku" else "Shizuku grant failed"
                    val afterShizuku = inspect(
                        appCtx,
                        tier = if (ok) PermissionTier.SHIZUKU else PermissionTier.MANUAL,
                        lastMessage = msg
                    )
                    controller.updatePermissionStatus(afterShizuku)
                    return@launch
                } else {
                    Log.i(TAG, "Shizuku running; requesting permission...")
                    requestShizukuPermission()
                    controller.updatePermissionStatus(
                        initial.copy(
                            tier = PermissionTier.SHIZUKU,
                            lastMessage = "Waiting for Shizuku permission"
                        )
                    )
                    return@launch
                }
            }

            // Tier 4: Normal / non-root guided manual mode
            Log.i(TAG, "No Root/Shizuku available; switching to manual guided setup")
            controller.updatePermissionStatus(
                initial.copy(
                    tier = PermissionTier.MANUAL,
                    lastMessage = "Root & Shizuku unavailable — grant manually"
                )
            )
        }
    }

    fun requestShizukuPermission(): Boolean {
        return runCatching {
            if (!Shizuku.pingBinder()) return@runCatching false
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return@runCatching true
            Shizuku.requestPermission(REQ_SHIZUKU_PERMISSION)
            true
        }.getOrDefault(false)
    }

    private fun hasRootAccess(): Boolean {
        val (code, out) = runSu("id")
        return code == 0 && out.contains("uid=0")
    }

    private fun runSu(command: String): Pair<Int, String> {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val code = proc.waitFor()
            code to out.trim()
        } catch (_: Exception) {
            -1 to ""
        }
    }

    private fun runViaShizuku(command: String): Boolean {
        return runCatching {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            proc.waitFor() == 0
        }.getOrElse { e ->
            Log.w(TAG, "Shizuku newProcess failed", e)
            false
        }
    }
}
