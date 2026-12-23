package com.jacktor.audiopanel

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.jacktor.audiopanel.platform.AndroidPlatformContext
import com.jacktor.audiopanel.repository.AmplifierRepository
import com.jacktor.audiopanel.service.PanelSharedRuntime
import com.jacktor.audiopanel.service.StatusFetcher
import com.jacktor.audiopanel.service.TelemetryConnectionManager
import com.jacktor.audiopanel.ui.screens.PanelOverlayContent
import com.jacktor.audiopanel.utils.LanguageController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Process-wide runtime holder so MainActivity and PanelOverlayService share one
 * telemetry connection, repository, and flash status poller without restarts.
 */
object PanelRuntimeHolder {
    @Volatile
    var platformContext: AndroidPlatformContext? = null
        private set

    @Volatile
    var sharedRuntime: PanelSharedRuntime? = null
        private set

    val isActivityForeground = MutableStateFlow(false)
    val overlayEnabled = MutableStateFlow(true)

    @Synchronized
    fun ensureInitialized(context: Context): Pair<AndroidPlatformContext, PanelSharedRuntime> {
        val existingCtx = platformContext
        val existingRt = sharedRuntime
        if (existingCtx != null && existingRt != null) {
            return existingCtx to existingRt
        }
        val appCtx = context.applicationContext
        val pCtx = AndroidPlatformContext(appCtx)
        LanguageController.init(pCtx.storage)
        overlayEnabled.value = pCtx.storage.getBoolean("overlay_enabled", true)

        val repo = AmplifierRepository()
        val connMgr = TelemetryConnectionManager(pCtx, repo)
        val statusFetcher = StatusFetcher(pCtx)
        connMgr.start()
        statusFetcher.start()

        val rt = PanelSharedRuntime(repo, connMgr, statusFetcher)
        platformContext = pCtx
        sharedRuntime = rt
        return pCtx to rt
    }
}

private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    fun onCreate() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}

/**
 * Foreground service that renders Amplifier Boot Terminal and ESP32 Flash Terminal
 * as a system overlay (TYPE_APPLICATION_OVERLAY) whenever another app is in front.
 */
class PanelOverlayService : Service() {
    companion object {
        private const val TAG = "PanelOverlayService"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayView: ComposeView? = null
    private var overlayLifecycleOwner: OverlayLifecycleOwner? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager

        val (_, runtime) = PanelRuntimeHolder.ensureInitialized(this)
        scope.launch {
            combine(
                PanelRuntimeHolder.isActivityForeground,
                PanelRuntimeHolder.overlayEnabled,
                runtime.repository.setupState,
                runtime.statusFetcher.flashProgress
            ) { isForeground, enabled, setupState, flashState ->
                val showSetup = setupState.isActive
                val showFlash = flashState.active || flashState.phase == "done" || flashState.phase == "error"
                !isForeground && enabled && (showSetup || showFlash) && Settings.canDrawOverlays(this@PanelOverlayService)
            }.collect { shouldShow ->
                if (shouldShow) attachOverlay(runtime) else detachOverlay()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        detachOverlay()
        scope.cancel()
        super.onDestroy()
    }

    private fun attachOverlay(runtime: PanelSharedRuntime) {
        if (overlayView != null) return
        val wm = windowManager ?: return
        if (!Settings.canDrawOverlays(this)) return

        val owner = OverlayLifecycleOwner().apply { onCreate() }
        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                PanelOverlayContent(runtime)
            }
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            wm.addView(composeView, params)
            overlayView = composeView
            overlayLifecycleOwner = owner
            Log.i(TAG, "System overlay attached")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach system overlay", e)
            owner.onDestroy()
        }
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        try {
            windowManager?.removeView(view)
            Log.i(TAG, "System overlay detached")
        } catch (e: Exception) {
            Log.w(TAG, "Error removing system overlay", e)
        }
        overlayLifecycleOwner?.onDestroy()
        overlayLifecycleOwner = null
        overlayView = null
    }
}
