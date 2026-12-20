package com.jacktor.audiopanel

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jacktor.audiopanel.platform.AndroidPlatformContext
import com.jacktor.audiopanel.service.MediaNotificationListenerService
import com.jacktor.audiopanel.ui.screens.DashboardApp

/**
 * Thin Android shell hosting the shared KMP Compose Multiplatform launcher (`:composeApp`).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        val platformContext = AndroidPlatformContext(this)
        setContent {
            val track by MediaNotificationListenerService.mediaState.collectAsState()
            LaunchedEffect(track) {
                platformContext.deviceController.syncMediaState(
                    track = track,
                    bitmap = MediaNotificationListenerService.getCover()
                )
            }
            DashboardApp(platformContext)
        }
    }
}
