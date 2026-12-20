package com.jacktor.audiopanel.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.jacktor.audiopanel.platform.DesktopPlatformContext
import com.jacktor.audiopanel.ui.screens.DashboardApp

fun main() = application {
    val ctx = DesktopPlatformContext()
    Window(
        onCloseRequest = ::exitApplication,
        title = "Jacktor Audio Launcher",
        state = rememberWindowState(width = 1024.dp, height = 600.dp)
    ) {
        DashboardApp(ctx)
    }
}
