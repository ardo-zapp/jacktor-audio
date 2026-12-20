package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    realtimeBtStatus: String?,
    bassBoost: Boolean,
    sound3d: Boolean,
    channelMode: Int = 0,
    isPowerOn: Boolean,
    onMediaTransport: (String) -> Unit,
    onCommand: (String, Any?) -> Unit,
    modifier: Modifier = Modifier
) {
    val isBtConnected = (btTelemetry?.sppConnected == true) ||
        (realtimeBtStatus?.contains("connect", ignoreCase = true) == true) ||
        (btTelemetry?.status?.contains("connect", ignoreCase = true) == true)
    val isBtPairing = btTelemetry?.sppState?.contains("pair", ignoreCase = true) == true
    val hasActiveTrack = trackInfo.title.isNotBlank()

    val displayTitle = when {
        hasActiveTrack -> trackInfo.title
        isBtConnected -> "Bluetooth Audio Stream"
        else -> PanelStrings.noTrackTitle()
    }

    val displayArtist = when {
        hasActiveTrack -> trackInfo.artist.ifBlank {
            if (trackInfo.packageName.isNotBlank()) {
                trackInfo.packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            } else "Unknown Artist"
        }
        isBtConnected -> {
            val codec = btTelemetry?.codec?.takeIf { it.isNotBlank() && it != "--" } ?: "LDAC / aptX"
            "Qualcomm QCC5125 ($codec)"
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
                isBtConnected -> "BT ON (${btTelemetry?.codec?.takeIf { it.isNotBlank() && it != "--" } ?: "QCC5125"})"
                isBtPairing -> "PAIRING..."
                isPowerOn -> "BT STANDBY"
                else -> "BT OFF"
            }
            val btBadgeColor = when {
                isBtConnected -> IndustrialTertiary
                isBtPairing -> Color(0xFFF59E0B)
                isPowerOn -> Color(0xFF8090A0)
                else -> Color(0xFF556070)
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
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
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
                    isBtConnected -> "BT STREAM"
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
                    if (btTelemetry != null && btTelemetry.rssi != 0) {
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { onMediaTransport("prev"); onCommand("prev", null) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = IndustrialPrimary)
                }
                val isPlaying = trackInfo.isPlaying
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(if (isPlaying) IndustrialSecondary.copy(alpha = 0.2f) else IndustrialTertiary.copy(alpha = 0.2f), CircleShape)
                        .border(1.dp, if (isPlaying) IndustrialSecondary else IndustrialTertiary, CircleShape)
                        .clickable {
                            val action = if (isPlaying) "pause" else "play"
                            onMediaTransport(action)
                            onCommand(action, null)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Play/Pause", tint = if (isPlaying) IndustrialSecondary else IndustrialTertiary)
                }
                IconButton(onClick = { onMediaTransport("next"); onCommand("next", null) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = IndustrialPrimary)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onCommand("voldown", null) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.VolumeDown, contentDescription = "Vol Down", tint = IndustrialPrimary)
                }
                IconButton(onClick = { onCommand("volup", null) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Vol Up", tint = IndustrialPrimary)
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
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = { onCommand("setchannel", (channelMode + 1) % 4) },
                    shape = RoundedCornerShape(4.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.requiredHeight(28.dp)
                ) {
                    Text(PanelStrings.channelButtonText(channelMode), fontSize = 10.sp, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { onCommand("setbass", if (bassBoost) 0 else 1) },
                    shape = RoundedCornerShape(4.dp),
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = if (bassBoost) Color(0xFF1D4ED8) else Color.Transparent),
                    modifier = Modifier.requiredHeight(28.dp)
                ) {
                    Text("BASS BOOST", color = if (bassBoost) Color.White else IndustrialPrimary, fontSize = 10.sp, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { onCommand("set3d", if (sound3d) 0 else 1) },
                    shape = RoundedCornerShape(4.dp),
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = if (sound3d) Color(0xFF1D4ED8) else Color.Transparent),
                    modifier = Modifier.requiredHeight(28.dp)
                ) {
                    Text("3D AUDIO", color = if (sound3d) Color.White else IndustrialPrimary, fontSize = 10.sp, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedButton(
                onClick = { onCommand("enterpairing", null) },
                shape = RoundedCornerShape(4.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.requiredHeight(28.dp)
            ) {
                Text("PAIR BT", color = IndustrialSecondary, fontSize = 10.sp, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
            }
        }
    }
}
