package com.jacktor.audiobridge.flash

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.security.MessageDigest

interface RomPort {
    fun setBaudRate(baudRate: Int)
    fun setDtrRts(dtr: Boolean, rts: Boolean)
    fun read(buffer: ByteArray, timeoutMs: Int): Int
    fun write(data: ByteArray, timeoutMs: Int = 500): Int
}

/** ESP32 ROM protocol for the project's 4 MiB factory layout. */
class Esp32Flasher(private val usb: RomPort) {
    companion object {
        private const val BLOCK = 1024
        val layout = linkedMapOf("bootloader.bin" to 0x1000, "partitions.bin" to 0x8000, "amplifier.bin" to 0x10000)
        val limits = mapOf("bootloader.bin" to 0x7000, "partitions.bin" to 0x1000, "amplifier.bin" to 0x3f0000)

        fun validate(name: String, data: ByteArray) {
            require(data.size in 32..limits.getValue(name)) { "Invalid image size" }
            if (name == "partitions.bin") {
                val table = ByteBuffer.wrap(data).order(LITTLE_ENDIAN)
                require(data.size >= 96 && table.getInt(0) == 0x020150aa &&
                    table.getInt(4) == 0x9000 && table.getInt(8) == 0x6000 &&
                    table.getInt(32) == 0x50aa && table.getInt(36) == 0x10000 &&
                    table.getInt(40) == 0x3f0000 && table.getShort(64) == 0xebeb.toShort()) {
                    "Unexpected ESP32 partition layout"
                }
                val checksum = MessageDigest.getInstance("MD5").digest(data.copyOf(64))
                require(checksum.contentEquals(data.copyOfRange(80, 96))) { "Invalid partition checksum" }
            } else {
                require(data[0] == 0xe9.toByte() && data[12].toInt() == 0 && data[13].toInt() == 0) {
                    "Expected a classic ESP32 image"
                }
            }
        }
    }

    private fun words(vararg values: Int): ByteArray =
        ByteBuffer.allocate(4 * values.size).order(LITTLE_ENDIAN).apply { values.forEach { putInt(it) } }.array()

    private fun request(op: Int, data: ByteArray, checksum: Int = 0, timeout: Int = 1500): ByteArray {
        val frame = ByteArrayOutputStream()
        frame.write(0xc0)
        for (byte in words((data.size shl 16) or (op shl 8), checksum) + data) {
            when (val v = byte.toInt() and 255) {
                0xc0 -> { frame.write(0xdb); frame.write(0xdc) }
                0xdb -> { frame.write(0xdb); frame.write(0xdd) }
                else -> frame.write(v)
            }
        }
        frame.write(0xc0)
        val tx = frame.toByteArray()
        check(usb.write(tx, 1000) == tx.size) { "Incomplete USB write" }
        val deadline = System.nanoTime() + timeout * 1_000_000L
        val rx = ByteArray(512)
        val packet = ByteArrayOutputStream()
        var started = false
        var escaped = false
        while (System.nanoTime() < deadline) {
            val count = usb.read(rx, 200)
            for (i in 0 until count) {
                val v = rx[i].toInt() and 255
                if (v == 0xc0) {
                    val bytes = packet.toByteArray()
                    if (started && !escaped && bytes.size >= 12 && bytes[0].toInt() == 1 && bytes[1].toInt() == op &&
                        ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN).getShort(2).toInt() == bytes.size - 8) {
                        check(bytes[bytes.size - 4].toInt() == 0) { "ROM rejected command $op" }
                        return bytes
                    }
                    started = true
                    escaped = false
                    packet.reset()
                } else if (started) {
                    if (escaped) {
                        when (v) {
                            0xdc -> packet.write(0xc0)
                            0xdd -> packet.write(0xdb)
                            else -> started = false
                        }
                        escaped = false
                    } else if (v == 0xdb) escaped = true
                    else packet.write(v)
                    if (packet.size() > 1024) started = false
                }
            }
        }
        error("ROM response timeout for command $op")
    }

    fun run(images: Map<String, ByteArray>, progress: (Int, String) -> Unit) {
        if (images.isNotEmpty()) {
            require(images.keys == layout.keys) { "Incomplete firmware transaction" }
            images.forEach { (name, bytes) -> validate(name, bytes) }
        }
        try {
            usb.setBaudRate(115200)
            usb.setDtrRts(false, true)
            Thread.sleep(100)
            usb.setDtrRts(true, false)
            Thread.sleep(50)
            usb.setDtrRts(false, false)
            Thread.sleep(50)
            val sync = byteArrayOf(7, 7, 0x12, 0x20) + ByteArray(32) { 0x55 }
            for (attempt in 1..6) {
                try {
                    request(8, sync, timeout = 400)
                    break
                } catch (e: IllegalStateException) {
                    if (attempt == 6) throw e
                }
            }
            val chip = request(10, words(0x40001000))
            check(ByteBuffer.wrap(chip).order(LITTLE_ENDIAN).getInt(4) == 0x00f01d83) { "Unsupported chip" }
            progress(0, "ESP32 ROM synchronized")
            if (images.isEmpty()) return
            request(15, words(921600, 0))
            usb.setBaudRate(921600)
            Thread.sleep(50)
            request(13, words(0, 0))
            request(11, words(0, 4194304, 65536, 4096, 256, 0xffff))
            val total = images.values.sumOf { it.size }
            var sent = 0
            var last = -1
            for ((name, address) in layout) {
                val image = images.getValue(name)
                val blocks = (image.size + BLOCK - 1) / BLOCK
                request(2, words(blocks * BLOCK, blocks, BLOCK, address), timeout = 30000)
                for (seq in 0 until blocks) {
                    val offset = seq * BLOCK
                    val size = minOf(BLOCK, image.size - offset)
                    val block = ByteArray(BLOCK) { -1 }
                    image.copyInto(block, 0, offset, offset + size)
                    val checksum = block.fold(0xef) { sum, byte -> sum xor (byte.toInt() and 255) }
                    request(3, words(BLOCK, seq, 0, 0) + block, checksum)
                    sent += size
                    val percent = sent * 99 / total
                    if (percent != last) {
                        progress(percent, "Writing $name")
                        last = percent
                    }
                }
                // The ROM returns a hex MD5 checksum for transfer integrity.
                val reply = request(19, words(address, image.size, 0, 0), timeout = 15000)
                val expected = MessageDigest.getInstance("MD5").digest(image).joinToString("") { "%02x".format(it) }
                check(reply.size == 44 && String(reply, 8, 32, Charsets.US_ASCII).equals(expected, true)) {
                    "Flash verification failed for $name"
                }
            }
            request(4, words(1))
            progress(100, "Flash verified")
        } finally {
            try {
                usb.setDtrRts(false, true)
                Thread.sleep(60)
            } finally {
                try { usb.setDtrRts(false, false) } finally { usb.setBaudRate(921600) }
            }
        }
    }
}
