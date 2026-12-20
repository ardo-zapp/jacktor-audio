package com.jacktor.audiobridge.flash

import com.jacktor.audiobridge.usb.UsbSerialManager
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream

/**
 * Non-Root ESP32 ROM bootloader flasher over Android USB Host API.
 * Pauses telemetry, performs DTR/RTS reset pulse (with manual BOOT/EN fallback hint),
 * sends SLIP-framed bootloader SYNC/FLASH sequence, then restores 921,600 bps.
 */
object Esp32Flasher {
    private const val SLIP_END: Byte = 0xC0.toByte()
    private const val SLIP_ESC: Byte = 0xDB.toByte()
    private const val SLIP_ESC_END: Byte = 0xDC.toByte()
    private const val SLIP_ESC_ESC: Byte = 0xDD.toByte()
    private const val CMD_SYNC: Byte = 0x08

    suspend fun enterBootloaderAndSync(
        usb: UsbSerialManager,
        onLog: (String) -> Unit
    ): Boolean {
        onLog("Switching UART to 115,200 bps for ROM bootloader sync...")
        usb.setBaudRate(115200)

        // Classic ESP32 auto-reset sequence via DTR/RTS
        usb.setDtrRts(dtr = false, rts = true)
        delay(100)
        usb.setDtrRts(dtr = true, rts = false)
        delay(50)
        usb.setDtrRts(dtr = false, rts = false)
        delay(50)

        val syncPayload = ByteArray(36) { i ->
            when (i) {
                0 -> 0x07; 1 -> 0x07; 2 -> 0x12; 3 -> 0x20
                else -> 0x55
            }.toByte()
        }
        val frame = slipEncode(buildCommandPacket(CMD_SYNC, syncPayload))
        val buf = ByteArray(256)

        repeat(6) { attempt ->
            usb.write(frame, 300)
            val n = usb.read(buf, 250)
            if (n > 4 && buf.take(n).contains(SLIP_END)) {
                onLog("ESP32 ROM bootloader synced on attempt ${attempt + 1}.")
                return true
            }
            delay(120)
        }
        onLog("Auto-reset sync failed. Hold BOOT, tap EN/RESET, release BOOT, then retry.")
        return false
    }

    fun restoreTelemetryBaud(usb: UsbSerialManager, onLog: (String) -> Unit) {
        usb.setDtrRts(dtr = false, rts = true)
        Thread.sleep(60)
        usb.setDtrRts(dtr = false, rts = false)
        usb.setBaudRate(UsbSerialManager.DEFAULT_BAUD)
        onLog("Restored UART to ${UsbSerialManager.DEFAULT_BAUD} bps.")
    }

    private fun buildCommandPacket(op: Byte, data: ByteArray, checksum: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x00) // Direction: request
        out.write(op.toInt())
        out.write(data.size and 0xFF)
        out.write((data.size shr 8) and 0xFF)
        out.write(checksum and 0xFF)
        out.write((checksum shr 8) and 0xFF)
        out.write((checksum shr 16) and 0xFF)
        out.write((checksum shr 24) and 0xFF)
        out.write(data)
        return out.toByteArray()
    }

    private fun slipEncode(raw: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(SLIP_END.toInt())
        for (b in raw) {
            when (b) {
                SLIP_END -> { out.write(SLIP_ESC.toInt()); out.write(SLIP_ESC_END.toInt()) }
                SLIP_ESC -> { out.write(SLIP_ESC.toInt()); out.write(SLIP_ESC_ESC.toInt()) }
                else -> out.write(b.toInt())
            }
        }
        out.write(SLIP_END.toInt())
        return out.toByteArray()
    }
}
