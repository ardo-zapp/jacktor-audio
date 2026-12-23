package com.jacktor.audiopanel

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jacktor.audiopanel.service.MediaNotificationListenerService
import com.jacktor.audiopanel.ui.screens.DashboardApp
import rikka.shizuku.Shizuku

/**
 * Thin Android shell hosting the shared KMP Compose Multiplatform launcher (`:composeApp`).
 */
class MainActivity : ComponentActivity() {
    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == PanelPermissionManager.REQ_SHIZUKU_PERMISSION) {
            val pCtx = PanelRuntimeHolder.platformContext ?: return@OnRequestPermissionResultListener
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                PanelPermissionManager.attemptAutoGrant(this, pCtx.deviceController)
            } else {
                PanelPermissionManager.refresh(this, pCtx.deviceController, "Shizuku permission denied")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        val (platformContext, sharedRuntime) = PanelRuntimeHolder.ensureInitialized(this)
        val controller = platformContext.deviceController
        controller.attachActivity(this)
        controller.onRefreshPermissions = {
            PanelPermissionManager.refresh(this, controller)
        }
        controller.onAttemptAutoGrant = {
            PanelPermissionManager.attemptAutoGrant(this, controller)
        }
        controller.onRequestNotificationPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    PanelPermissionManager.REQ_POST_NOTIFICATIONS
                )
                true
            } else {
                false
            }
        }
        controller.onRequestShizukuPermission = {
            PanelPermissionManager.requestShizukuPermission()
        }

        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        PanelPermissionManager.attemptAutoGrant(this, controller)
        runCatching { startService(Intent(this, PanelOverlayService::class.java)) }

        setContent {
            val track by MediaNotificationListenerService.mediaState.collectAsState()
            LaunchedEffect(track) {
                controller.syncMediaState(
                    track = track,
                    bitmap = MediaNotificationListenerService.getCover()
                )
            }
            DashboardApp(
                ctx = platformContext,
                sharedRuntime = sharedRuntime,
                onOverlayEnabledChanged = { enabled ->
                    PanelRuntimeHolder.overlayEnabled.value = enabled
                }
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PanelPermissionManager.REQ_POST_NOTIFICATIONS) {
            PanelRuntimeHolder.platformContext?.deviceController?.let {
                PanelPermissionManager.refresh(this, it)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val pCtx = PanelRuntimeHolder.platformContext
        pCtx?.deviceController?.attachActivity(this)
        if (pCtx != null) {
            PanelPermissionManager.refresh(this, pCtx.deviceController)
        }
        PanelRuntimeHolder.isActivityForeground.value = true
    }

    override fun onPause() {
        PanelRuntimeHolder.isActivityForeground.value = false
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        PanelRuntimeHolder.platformContext?.deviceController?.attachActivity(null)
        super.onDestroy()
    }
}
