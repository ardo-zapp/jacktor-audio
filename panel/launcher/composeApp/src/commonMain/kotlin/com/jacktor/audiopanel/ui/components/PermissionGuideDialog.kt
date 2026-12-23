package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jacktor.audiopanel.model.PanelPermissionStatus
import com.jacktor.audiopanel.model.PermissionTier
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.JetBrainsMono
import com.jacktor.audiopanel.utils.AppLanguage
import com.jacktor.audiopanel.utils.LanguageController

@Composable
fun PermissionGuideDialog(
    status: PanelPermissionStatus,
    onGrantOverlay: () -> Unit,
    onGrantNotifications: () -> Unit,
    onGrantMediaListener: () -> Unit,
    onGrantBattery: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onAutoGrant: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val lang by LanguageController.currentLanguage
    val isId = lang == AppLanguage.INDONESIAN

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 520.dp)
                .background(IndustrialSurface, RoundedCornerShape(12.dp))
                .border(1.dp, IndustrialPrimary.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = IndustrialPrimary)
                    Text(
                        if (isId) "IZIN PANEL & PANDUAN" else "PANEL PERMISSIONS & GUIDE",
                        color = IndustrialPrimary,
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                Text(
                    "${status.grantedCount}/${status.totalCount}",
                    color = if (status.allGranted) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            val tierLabel = when (status.tier) {
                PermissionTier.MODULE_OR_READY -> if (isId) "MODUL / SIAP" else "MODULE / READY"
                PermissionTier.ROOT -> "ROOT (su)"
                PermissionTier.SHIZUKU -> "SHIZUKU"
                PermissionTier.MANUAL -> if (isId) "MANUAL (NON-ROOT)" else "MANUAL (NON-ROOT)"
            }
            Text(
                if (isId) {
                    "Mode aktif: $tierLabel. Urutan otomatis: Modul APatch/KernelSU -> Root -> Shizuku -> Manual."
                } else {
                    "Active mode: $tierLabel. Auto order: APatch/KernelSU Module -> Root -> Shizuku -> Manual."
                },
                color = Color(0xFFD1D5DB),
                fontSize = 11.sp
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (status.shizukuInstalled && !status.allGranted) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1E293B), RoundedCornerShape(8.dp))
                            .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Shizuku",
                                color = Color(0xFF38BDF8),
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.5.sp
                            )
                            Text(
                                when {
                                    status.shizukuRunning && status.shizukuPermissionGranted ->
                                        if (isId) "Aktif & diizinkan" else "Running & authorized"
                                    status.shizukuRunning ->
                                        if (isId) "Aktif — ketuk Izinkan untuk pemberian otomatis" else "Running — tap Grant for auto-grant"
                                    else ->
                                        if (isId) "Terpasang tapi belum berjalan" else "Installed but not running"
                                },
                                color = Color(0xFFCBD5E1),
                                fontSize = 10.5.sp
                            )
                        }
                        if (status.shizukuRunning && !status.shizukuPermissionGranted) {
                            OutlinedButton(onClick = onRequestShizuku) {
                                Text(if (isId) "IZINKAN" else "GRANT", fontFamily = JetBrainsMono, fontSize = 10.sp)
                            }
                        } else if (!status.shizukuRunning) {
                            OutlinedButton(onClick = onOpenShizuku) {
                                Text(if (isId) "BUKA" else "OPEN", fontFamily = JetBrainsMono, fontSize = 10.sp)
                            }
                        }
                    }
                }

                PermissionItemRow(
                    title = if (isId) "Tampil di Atas Aplikasi Lain (Overlay)" else "Display Over Other Apps (Overlay)",
                    instruction = if (isId) {
                        "1. Ketuk IZINKAN\n2. Pilih Jacktor Panel Launcher\n3. Aktifkan 'Izinkan tampil di atas aplikasi lain' agar terminal boot & flash selalu terlihat."
                    } else {
                        "1. Tap GRANT\n2. Select Jacktor Panel Launcher\n3. Enable 'Allow display over other apps' so boot & flash terminals appear everywhere."
                    },
                    granted = status.overlayGranted,
                    isId = isId,
                    onAction = onGrantOverlay
                )
                HorizontalDivider(color = Color(0xFF27303F))
                PermissionItemRow(
                    title = if (isId) "Notifikasi" else "Notifications",
                    instruction = if (isId) {
                        "Diperlukan agar layanan overlay latar belakang dapat berjalan tanpa dihentikan Android."
                    } else {
                        "Required so the background overlay service can stay active on Android."
                    },
                    granted = status.notificationsGranted,
                    isId = isId,
                    onAction = onGrantNotifications
                )
                HorizontalDivider(color = Color(0xFF27303F))
                PermissionItemRow(
                    title = if (isId) "Akses Notifikasi Media" else "Media Notification Listener",
                    instruction = if (isId) {
                        "1. Ketuk IZINKAN\n2. Cari Jacktor Media Listener\n3. Aktifkan agar judul lagu & cover art tampil di panel."
                    } else {
                        "1. Tap GRANT\n2. Find Jacktor Media Listener\n3. Enable so track title & album art appear on the panel."
                    },
                    granted = status.mediaListenerGranted,
                    isId = isId,
                    onAction = onGrantMediaListener
                )
                HorizontalDivider(color = Color(0xFF27303F))
                PermissionItemRow(
                    title = if (isId) "Abaikan Optimasi Baterai" else "Ignore Battery Optimization",
                    instruction = if (isId) {
                        "Ketuk IZINKAN lalu pilih 'Izinkan / Tidak dibatasi' agar koneksi telemetri & overlay tidak putus."
                    } else {
                        "Tap GRANT and choose 'Allow / Unrestricted' so telemetry & overlay stay alive."
                    },
                    granted = status.batteryIgnored,
                    isId = isId,
                    onAction = onGrantBattery
                )
            }

            if (status.lastMessage.isNotBlank()) {
                Text(status.lastMessage, color = Color(0xFF93C5FD), fontFamily = JetBrainsMono, fontSize = 10.sp)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onRefresh) {
                    Text(if (isId) "CEK ULANG" else "REFRESH", fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                }
                OutlinedButton(onClick = onAutoGrant) {
                    Text("AUTO-GRANT", fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                }
                Button(onClick = onDismiss) {
                    Text(if (isId) "TUTUP" else "CLOSE", fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                }
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    title: String,
    instruction: String,
    granted: Boolean,
    isId: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (granted) Color(0xFF4ADE80) else Color(0xFFFBBF24),
            modifier = Modifier.padding(top = 2.dp)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontFamily = JetBrainsMono, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp)
            Text(instruction, color = Color(0xFF9CA3AF), fontSize = 10.5.sp)
        }
        if (granted) {
            Text(
                if (isId) "AKTIF" else "GRANTED",
                color = Color(0xFF4ADE80),
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
        } else {
            OutlinedButton(onClick = onAction) {
                Text(if (isId) "IZINKAN" else "GRANT", fontFamily = JetBrainsMono, fontSize = 10.sp)
            }
        }
    }
}
