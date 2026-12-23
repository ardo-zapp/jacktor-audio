package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import com.jacktor.audiopanel.service.MediaAction
import com.jacktor.audiopanel.service.MediaBackend
import com.jacktor.audiopanel.service.MediaControls
import com.jacktor.audiopanel.utils.AppLanguage
import com.jacktor.audiopanel.utils.LanguageController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.model.BluetoothTelemetry
import com.jacktor.audiopanel.model.MediaTrackInfo
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.InterSans
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import com.jacktor.audiopanel.utils.PanelStrings

@Composable
fun MediaPlaybackCard(
    trackInfo: MediaTrackInfo,
    coverBitmap: ImageBitmap?,
    btTelemetry: BluetoothTelemetry?,
    controls: MediaControls,
    onAction: (MediaAction, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val caps = controls.capabilities
    val link = controls.link
    val isBtConnected = link.isBtAudioConnected
    val hasActiveTrack = !isBtConnected && trackInfo.title.isNotBlank()
    val transportEnabled = caps.transport != MediaBackend.DISABLED
    val volumeEnabled = caps.volume != MediaBackend.DISABLED
    // AVRCP exposes separate play and pause commands, but no periodic playback flag.
    var requestedPlay by remember(link.streaming, isBtConnected, link.isBtModuleReady) {
        mutableStateOf(link.streaming ?: false)
    }
    val isPlaying = if (isBtConnected) requestedPlay else trackInfo.isPlaying
    fun send(action: MediaAction) {
        if (caps.target(action) == MediaBackend.DISABLED) return
        onAction(action, isPlaying)
        if (action == MediaAction.PLAY_PAUSE && isBtConnected) requestedPlay = !isPlaying
    }

    val displayTitle = when {
        hasActiveTrack -> trackInfo.title
        isBtConnected -> "Bluetooth Audio"
        else -> PanelStrings.noTrackTitle()
    }

    val displayArtist = when {
        hasActiveTrack -> trackInfo.artist.ifBlank {
            if (trackInfo.packageName.isNotBlank()) {
                trackInfo.packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            } else "Unknown Artist"
        }
        isBtConnected -> {
            val codec = btTelemetry?.codec?.takeIf { it.isNotBlank() && it != "--" }
            if (codec == null) "Qualcomm QCC5125" else "Qualcomm QCC5125 ($codec)"
        }
        else -> PanelStrings.noTrackArtist()
    }

    Column(
        modifier = modifier
            .background(IndustrialSurface, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = IndustrialPrimary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("MEDIA PLAYBACK & BLUETOOTH", color = IndustrialPrimary, fontWeight = FontWeight.Bold, fontFamily = JetBrainsMono, fontSize = 11.5.sp)
            }

            val btBadgeText = when {
                isBtConnected && link.isBtModuleReady -> "BT ON"
                isBtConnected -> "NO SPP"
                link.isBtModuleReady -> "BT READY"
                link.powered -> "BT WAIT"
                else -> "BT OFF"
            }
            val btBadgeColor = when {
                isBtConnected && link.isBtModuleReady -> IndustrialTertiary
                isBtConnected -> IndustrialSecondary
                else -> Color(0xFF90A4AE)
            }
            Box(
                modifier = Modifier
                    .background(btBadgeColor.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
                    .border(1.dp, btBadgeColor.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isBtConnected) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                        contentDescription = null,
                        tint = btBadgeColor,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(btBadgeText, color = btBadgeColor, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0D0F12), RoundedCornerShape(6.dp))
                .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(6.dp))
                .weight(1f)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(98.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF161B22))
                    .border(1.dp, Color(0xFF30363D), RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (hasActiveTrack && coverBitmap != null) {
                    Image(bitmap = coverBitmap, contentDescription = "Cover Art", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Box(
                        modifier = Modifier
                            .size(66.dp)
                            .clip(CircleShape)
                            .background(Brush.radialGradient(listOf(Color(0xFF21262D), Color(0xFF161B22), Color(0xFF0D0F12))))
                            .border(1.5.dp, Color(0xFF38BDF8).copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, tint = IndustrialPrimary, modifier = Modifier.size(20.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(displayTitle, color = Color.White, fontWeight = FontWeight.Bold, fontFamily = JetBrainsMono, fontSize = 13.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.height(3.dp))
                Text(displayArtist, color = IndustrialSecondary, fontFamily = InterSans, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.height(5.dp))
                val playbackBadgeText = when {
                    hasActiveTrack && trackInfo.isPlaying -> "PLAYING"
                    hasActiveTrack -> "PAUSED"
                    isBtConnected -> if (link.streaming == true) "STREAMING" else "BT INPUT"
                    else -> "IDLE"
                }
                val playbackBadgeColor = when {
                    hasActiveTrack && trackInfo.isPlaying -> IndustrialTertiary
                    hasActiveTrack -> Color(0xFFF59E0B)
                    isBtConnected -> IndustrialPrimary
                    else -> Color(0xFF9CA3AF)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.background(Color(0xFF1F2937), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 2.dp)) {
                        Text(playbackBadgeText, color = playbackBadgeColor, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                    if (isBtConnected && btTelemetry != null && btTelemetry.rssi != 0) {
                        Box(modifier = Modifier.background(Color(0xFF1F2937), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 2.dp)) {
                            Text("RSSI: ${btTelemetry.rssi} dBm", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0D0F12), RoundedCornerShape(6.dp))
                .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.alpha(if (transportEnabled) 1f else 0.38f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(enabled = transportEnabled, onClick = { send(MediaAction.PREVIOUS) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = IndustrialPrimary)
                }
                val playColor = if (isPlaying) IndustrialSecondary else IndustrialTertiary
                Box(
                    modifier = Modifier.size(36.dp)
                        .clip(CircleShape)
                        .background(playColor.copy(alpha = 0.2f))
                        .border(1.dp, playColor, CircleShape)
                        .clickable(enabled = transportEnabled, role = Role.Button) { send(MediaAction.PLAY_PAUSE) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Play/Pause", tint = playColor)
                }
                IconButton(enabled = transportEnabled, onClick = { send(MediaAction.NEXT) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = IndustrialPrimary)
                }
            }
            val localLabel = if (LanguageController.currentLanguage.value == AppLanguage.INDONESIAN) "LOKAL" else "LOCAL"
            Text(if (isBtConnected) "BT" else localLabel, color = IndustrialPrimary, fontFamily = JetBrainsMono, fontSize = 11.sp)
            Row(Modifier.alpha(if (volumeEnabled) 1f else 0.38f), verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = volumeEnabled, onClick = { send(MediaAction.VOLUME_DOWN) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.VolumeDown, contentDescription = "Vol Down", tint = IndustrialPrimary)
                }
                IconButton(enabled = volumeEnabled, onClick = { send(MediaAction.VOLUME_UP) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Vol Up", tint = IndustrialPrimary)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(
                controls.channel?.let { PanelStrings.channelButtonText(it) } ?: "CH: --",
                Icons.Default.SpeakerGroup, modifier = Modifier.weight(1f), enabled = caps.channelMode != MediaBackend.DISABLED
            ) { send(MediaAction.CHANNEL) }
            val preset = controls.preset
            PanelButton(
                when (preset) { null -> "EQ: --"; 0 -> "EQ: FLAT"; else -> "EQ: $preset" },
                Icons.Default.Equalizer, active = preset != null && preset > 0,
                modifier = Modifier.weight(1f), enabled = caps.eqPreset != MediaBackend.DISABLED
            ) { send(MediaAction.EQ_PRESET) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton("BASS BOOST", Icons.Default.GraphicEq, controls.nvs?.bassBoost == true, Modifier.weight(1f), enabled = caps.bassBoost != MediaBackend.DISABLED) {
                send(MediaAction.BASS)
            }
            PanelButton("3D AUDIO", Icons.Default.SurroundSound, controls.nvs?.audio3d == true, Modifier.weight(1f), enabled = caps.audio3d != MediaBackend.DISABLED) {
                send(MediaAction.AUDIO_3D)
            }
        }
    }
}
