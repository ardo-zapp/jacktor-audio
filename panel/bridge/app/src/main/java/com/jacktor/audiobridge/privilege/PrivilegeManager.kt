package com.jacktor.audiobridge.privilege

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import rikka.shizuku.Shizuku

enum class PrivilegeMode(val label: String) {
    NON_ROOT("Non-Root (USB Host)"),
    SHIZUKU("Shizuku Enhanced"),
    STANDARD_ROOT("Standard Root (No APatch)")
}

data class CapabilityStatus(
    val mode: PrivilegeMode,
    val shizukuAvailable: Boolean,
    val shizukuGranted: Boolean,
    val hasStandardRoot: Boolean,
    val batteryUnrestricted: Boolean
)

object PrivilegeManager {
    fun detect(context: Context): CapabilityStatus {
        val shizukuAvail = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        val shizukuGranted = shizukuAvail && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { false }

        val hasRoot = checkStandardRoot()
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val unrestricted = pm.isIgnoringBatteryOptimizations(context.packageName)

        val mode = when {
            hasRoot -> PrivilegeMode.STANDARD_ROOT
            shizukuGranted -> PrivilegeMode.SHIZUKU
            else -> PrivilegeMode.NON_ROOT
        }

        return CapabilityStatus(
            mode = mode,
            shizukuAvailable = shizukuAvail,
            shizukuGranted = shizukuGranted,
            hasStandardRoot = hasRoot,
            batteryUnrestricted = unrestricted
        )
    }

    fun requestShizukuPermission(requestCode: Int = 1001) {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (_: Exception) {}
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    fun applyPort80Forward(bridgePort: Int): Pair<Boolean, String> {
        if (!checkStandardRoot()) return false to "Standard root not available"
        return try {
            val cmd = "iptables -t nat -C PREROUTING -p tcp --dport 80 -j REDIRECT --to-ports $bridgePort 2>/dev/null || " +
                "iptables -t nat -A PREROUTING -p tcp --dport 80 -j REDIRECT --to-ports $bridgePort"
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val code = proc.waitFor()
            (code == 0) to if (code == 0) "Forwarded port 80 -> $bridgePort" else "iptables exited $code"
        } catch (e: Exception) {
            false to (e.message ?: "iptables error")
        }
    }

    private fun checkStandardRoot(): Boolean {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor() == 0 && out.contains("uid=0")
        } catch (_: Exception) {
            false
        }
    }
}
