package com.jacktor.audiopanel.service

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.jacktor.audiopanel.model.MediaTrackInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class MediaNotificationListenerService : NotificationListenerService() {

    private val tag = "JacktorMediaListener"

    companion object {
        private val _mediaState = MutableStateFlow(MediaTrackInfo())
        val mediaState: StateFlow<MediaTrackInfo> = _mediaState.asStateFlow()

        var currentBitmap: Bitmap? = null
            private set

        private var activeController: MediaController? = null

        fun sendTransportControl(action: String): Boolean {
            val ctrl = activeController ?: return false
            return try {
                when (action.lowercase()) {
                    "play" -> {
                        ctrl.transportControls.play()
                        _mediaState.value = _mediaState.value.copy(isPlaying = true)
                        true
                    }
                    "pause" -> {
                        ctrl.transportControls.pause()
                        _mediaState.value = _mediaState.value.copy(isPlaying = false)
                        true
                    }
                    "next" -> {
                        ctrl.transportControls.skipToNext()
                        true
                    }
                    "prev" -> {
                        ctrl.transportControls.skipToPrevious()
                        true
                    }
                    else -> false
                }
            } catch (e: Exception) {
                Log.w("JacktorMediaListener", "Transport control failed: ${e.message}")
                false
            }
        }

        fun clearCoverCache(context: Context? = null) {
            currentBitmap = null
            try { context?.let { File(it.filesDir, "cover.jpg").delete() } } catch (_: Exception) {}
            try { File("/data/local/tmp/current_cover.jpg").delete() } catch (_: Exception) {}
        }

        fun clearMediaState(context: Context? = null) {
            activeController = null
            clearCoverCache(context)
            _mediaState.value = MediaTrackInfo()
        }

        fun getCover(): Bitmap? =
            if (_mediaState.value.title.isNotBlank() && _mediaState.value.hasArtwork) currentBitmap else null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        clearCoverCache(this)
        try {
            activeNotifications?.forEach { processMediaNotification(it) }
        } catch (_: Exception) {}
        if (_mediaState.value.title.isBlank()) clearMediaState(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        processMediaNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn?.packageName == _mediaState.value.packageName) {
            clearMediaState(this)
        }
    }

    private fun processMediaNotification(sbn: StatusBarNotification?) {
        val notif = sbn?.notification ?: return
        val extras = notif.extras ?: return
        val sessionToken = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) as? MediaSession.Token
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val artist = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

        if (sessionToken != null) {
            try {
                val controller = MediaController(this, sessionToken)
                activeController = controller
                val pbState = controller.playbackState
                if (pbState?.state == PlaybackState.STATE_STOPPED || pbState?.state == PlaybackState.STATE_NONE) {
                    clearMediaState(this)
                    return
                }
                val meta = controller.metadata
                val effectiveTitle = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).takeUnless { it.isNullOrBlank() } ?: title
                val effectiveArtist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).takeUnless { it.isNullOrBlank() } ?: artist
                val effectiveAlbum = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
                val metaBitmap = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)

                currentBitmap = metaBitmap
                if (currentBitmap == null) extractNotificationIcon(notif, extras)

                if (effectiveTitle.isNotBlank() || effectiveArtist.isNotBlank()) {
                    _mediaState.value = MediaTrackInfo(
                        title = effectiveTitle,
                        artist = effectiveArtist,
                        album = effectiveAlbum,
                        packageName = sbn.packageName,
                        isPlaying = pbState?.state == PlaybackState.STATE_PLAYING,
                        hasArtwork = currentBitmap != null,
                        timestamp = System.currentTimeMillis()
                    )
                    return
                }
            } catch (e: Exception) {
                Log.w(tag, "MediaController error: ${e.message}")
            }
        }

        val isMediaStyle = extras.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true
        if (isMediaStyle || notif.category == Notification.CATEGORY_TRANSPORT) {
            currentBitmap = null
            extractNotificationIcon(notif, extras)
            if (title.isNotBlank() || artist.isNotBlank()) {
                _mediaState.value = MediaTrackInfo(
                    title = title,
                    artist = artist,
                    packageName = sbn.packageName,
                    isPlaying = true,
                    hasArtwork = currentBitmap != null,
                    timestamp = System.currentTimeMillis()
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractNotificationIcon(notif: Notification, extras: android.os.Bundle) {
        val directBitmap = (extras.get(Notification.EXTRA_LARGE_ICON) as? Bitmap)
            ?: (extras.get(Notification.EXTRA_PICTURE) as? Bitmap)
        if (directBitmap != null) {
            currentBitmap = directBitmap
            return
        }
        val largeIcon: Icon? = notif.getLargeIcon() ?: (extras.get(Notification.EXTRA_LARGE_ICON) as? Icon)
        if (largeIcon != null) {
            try {
                currentBitmap = drawableToBitmap(largeIcon.loadDrawable(this))
            } catch (_: Exception) {}
        }
    }

    private fun drawableToBitmap(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable) return drawable.bitmap
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 512
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 512
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }
}
