package com.jacktor.audiobridge.usb

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class UsbChipType(val label: String) {
    CP210X("Silicon Labs CP210x"),
    CH34X("WCH CH340/CH341"),
    FTDI("FTDI"),
    PL2303("Prolific PL2303"),
    CDC_ACM("USB CDC-ACM")
}

data class UsbConnectionState(
    val connected: Boolean = false,
    val deviceName: String = "",
    val chipType: String = "",
    val baudRate: Int = 921600,
    val vendorId: Int = 0,
    val productId: Int = 0
)

/**
 * Pure Non-Root Android USB Host serial driver supporting CP210x, CH340/CH341, FTDI, PL2303, and CDC-ACM.
 */
class UsbSerialManager(private val context: Context) {
    companion object {
        const val ACTION_USB_PERMISSION = "com.jacktor.audiobridge.USB_PERMISSION"
        const val DEFAULT_BAUD = 921600
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var connection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var inEndpoint: UsbEndpoint? = null
    private var outEndpoint: UsbEndpoint? = null
    private var activeChip: UsbChipType? = null

    private val _state = MutableStateFlow(UsbConnectionState())
    val state: StateFlow<UsbConnectionState> = _state.asStateFlow()

    fun listSupportedDevices(): List<Pair<UsbDevice, UsbChipType>> {
        return usbManager.deviceList.values.mapNotNull { dev ->
            detectChip(dev)?.let { dev to it }
        }
    }

    fun hasPermission(device: UsbDevice): Boolean = usbManager.hasPermission(device)

    fun requestPermission(device: UsbDevice) {
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
            PendingIntent.FLAG_MUTABLE
        )
        usbManager.requestPermission(device, intent)
    }

    fun openFirstSupported(baudRate: Int = DEFAULT_BAUD): Result<UsbConnectionState> {
        val pair = listSupportedDevices().firstOrNull()
            ?: return Result.failure(IllegalStateException("No supported USB serial device found"))
        val (device, chip) = pair
        if (!hasPermission(device)) {
            requestPermission(device)
            return Result.failure(SecurityException("USB permission requested for ${device.productName ?: device.deviceName}"))
        }
        return openDevice(device, chip, baudRate)
    }

    @Synchronized
    fun openDevice(device: UsbDevice, chip: UsbChipType, baudRate: Int = DEFAULT_BAUD): Result<UsbConnectionState> {
        close()
        val conn = usbManager.openDevice(device)
            ?: return Result.failure(IllegalStateException("Failed to open USB device"))

        var foundIface: UsbInterface? = null
        var epIn: UsbEndpoint? = null
        var epOut: UsbEndpoint? = null

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            var tIn: UsbEndpoint? = null
            var tOut: UsbEndpoint? = null
            for (j in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(j)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) tIn = ep
                    else tOut = ep
                }
            }
            if (tIn != null && tOut != null) {
                foundIface = iface
                epIn = tIn
                epOut = tOut
                break
            }
        }

        if (foundIface == null || epIn == null || epOut == null || !conn.claimInterface(foundIface, true)) {
            conn.close()
            return Result.failure(IllegalStateException("Failed to claim USB bulk endpoints"))
        }

        connection = conn
        usbInterface = foundIface
        inEndpoint = epIn
        outEndpoint = epOut
        activeChip = chip

        initChip(chip, baudRate)

        val newState = UsbConnectionState(
            connected = true,
            deviceName = device.productName ?: device.deviceName,
            chipType = chip.label,
            baudRate = baudRate,
            vendorId = device.vendorId,
            productId = device.productId
        )
        _state.value = newState
        return Result.success(newState)
    }

    private fun initChip(chip: UsbChipType, baudRate: Int) {
        val conn = connection ?: return
        when (chip) {
            UsbChipType.CP210X -> {
                conn.controlTransfer(0x41, 0x00, 0x0001, 0, null, 0, 300) // IFC_ENABLE
                conn.controlTransfer(0x41, 0x03, 0x0800, 0, null, 0, 300) // 8N1
            }
            UsbChipType.CH34X -> {
                conn.controlTransfer(0x40, 0xA1, 0x0000, 0x0000, null, 0, 300)
            }
            UsbChipType.FTDI -> {
                conn.controlTransfer(0x40, 0x00, 0x0000, 0, null, 0, 300) // Reset
            }
            else -> Unit
        }
        setBaudRate(baudRate)
    }

    fun setBaudRate(baudRate: Int) {
        val conn = connection ?: return
        val chip = activeChip ?: return
        when (chip) {
            UsbChipType.CP210X -> {
                val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(baudRate).array()
                conn.controlTransfer(0x41, 0x1E, 0, 0, buf, 4, 300)
            }
            UsbChipType.CH34X -> {
                val factor = when (baudRate) {
                    115200 -> 0xCC03
                    230400 -> 0xE603
                    460800 -> 0xF303
                    921600 -> 0xF307
                    else -> 0xCC03
                }
                conn.controlTransfer(0x40, 0x9A, 0x1312, factor, null, 0, 300)
                conn.controlTransfer(0x40, 0x9A, 0x0F2C, 0x0000, null, 0, 300)
            }
            UsbChipType.FTDI -> {
                val divisor = when (baudRate) {
                    115200 -> 0x001A
                    230400 -> 0x000D
                    460800 -> 0x4006
                    921600 -> 0x8003
                    else -> 0x001A
                }
                conn.controlTransfer(0x40, 0x03, divisor, 0, null, 0, 300)
            }
            UsbChipType.PL2303 -> {
                val buf = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(baudRate).put(0).put(0).put(8).array()
                conn.controlTransfer(0x21, 0x20, 0, 0, buf, 7, 300)
            }
            UsbChipType.CDC_ACM -> {
                val buf = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(baudRate).put(0).put(0).put(8).array()
                conn.controlTransfer(0x21, 0x20, 0, 0, buf, 7, 300)
            }
        }
        _state.value = _state.value.copy(baudRate = baudRate)
    }

    fun setDtrRts(dtr: Boolean, rts: Boolean) {
        val conn = connection ?: return
        when (activeChip) {
            UsbChipType.CP210X -> {
                var value = 0x0300 // Write DTR & RTS bits
                if (dtr) value = value or 0x0001
                if (rts) value = value or 0x0002
                conn.controlTransfer(0x41, 0x07, value, 0, null, 0, 300)
            }
            UsbChipType.CH34X -> {
                var value = 0
                if (dtr) value = value or (1 shl 5)
                if (rts) value = value or (1 shl 6)
                conn.controlTransfer(0x40, 0xA4, value.inv() and 0xFFFF, 0, null, 0, 300)
            }
            UsbChipType.FTDI -> {
                var value = 0x0300 // High bytes enable DTR & RTS writes
                if (dtr) value = value or 0x0001
                if (rts) value = value or 0x0002
                conn.controlTransfer(0x40, 0x01, value, 0, null, 0, 300)
            }
            UsbChipType.PL2303, UsbChipType.CDC_ACM -> {
                var value = 0
                if (dtr) value = value or 0x01
                if (rts) value = value or 0x02
                conn.controlTransfer(0x21, 0x22, value, 0, null, 0, 300)
            }
            null -> Unit
        }
    }

    fun read(buffer: ByteArray, timeoutMs: Int = 200): Int {
        val conn = connection ?: return -1
        val ep = inEndpoint ?: return -1
        return conn.bulkTransfer(ep, buffer, buffer.size, timeoutMs)
    }

    fun write(data: ByteArray, timeoutMs: Int = 500): Int {
        val conn = connection ?: return -1
        val ep = outEndpoint ?: return -1
        return conn.bulkTransfer(ep, data, data.size, timeoutMs)
    }

    @Synchronized
    fun close() {
        try {
            usbInterface?.let { connection?.releaseInterface(it) }
            connection?.close()
        } catch (_: Exception) {}
        connection = null
        usbInterface = null
        inEndpoint = null
        outEndpoint = null
        activeChip = null
        _state.value = UsbConnectionState()
    }

    private fun detectChip(device: UsbDevice): UsbChipType? = when (device.vendorId) {
        0x10C4 -> UsbChipType.CP210X
        0x1A86 -> UsbChipType.CH34X
        0x0403 -> UsbChipType.FTDI
        0x067B -> UsbChipType.PL2303
        0x303A -> UsbChipType.CDC_ACM
        else -> {
            var hasCdc = false
            for (i in 0 until device.interfaceCount) {
                if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_COMM) {
                    hasCdc = true; break
                }
            }
            if (hasCdc) UsbChipType.CDC_ACM else null
        }
    }
}
