package com.jacktor.audiobridge.flash

import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class Esp32FlasherTest {
    private class FakeRom : RomPort {
        var baud = 0
        var wrongChip = false
        var corrupt = false
        val commands = mutableListOf<Int>()
        val flash = ByteArray(0x400000) { -1 }
        private val reply = ArrayDeque<Byte>()
        private var base = 0

        override fun setBaudRate(baudRate: Int) { baud = baudRate }
        override fun setDtrRts(dtr: Boolean, rts: Boolean) {}
        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
            val count = minOf(5, reply.size)
            repeat(count) { buffer[it] = reply.removeFirst() }
            return count
        }

        override fun write(data: ByteArray, timeoutMs: Int): Int {
            assertEquals(0xc0.toByte(), data.first())
            assertEquals(0xc0.toByte(), data.last())
            val packet = ByteBuffer.allocate(data.size).order(LITTLE_ENDIAN)
            var i = 1
            while (i < data.lastIndex) {
                val v = data[i++]
                packet.put(if (v != 0xdb.toByte()) v else if (data[i++] == 0xdc.toByte()) 0xc0.toByte() else 0xdb.toByte())
            }
            assertEquals(packet.position() - 8, packet.getShort(2).toInt())
            val op = packet.get(1).toInt()
            commands.add(op)
            var body = ByteArray(0)
            when (op) {
                2 -> {
                    assertEquals(921600, baud)
                    base = packet.getInt(20)
                }
                3 -> {
                    val block = packet.array().copyOfRange(24, packet.position())
                    assertEquals(1024, block.size)
                    assertEquals(packet.getInt(4), block.fold(0xef) { a, v -> a xor (v.toInt() and 255) })
                    block.copyInto(flash, base + packet.getInt(12) * 1024)
                }
                19 -> {
                    val size = packet.getInt(12)
                    val image = flash.copyOfRange(base, base + size)
                    if (corrupt) image[0] = 0
                    body = MessageDigest.getInstance("MD5").digest(image).joinToString("") { "%02x".format(it) }.toByteArray()
                }
            }
            val response = ByteBuffer.allocate(12 + body.size).order(LITTLE_ENDIAN)
                .put(1).put(op.toByte()).putShort((body.size + 4).toShort())
                .putInt(if (op == 10 && !wrongChip) 0x00f01d83 else 0).put(body).putInt(0).array()
            reply.add(0xc0.toByte())
            reply.addAll(response.toList())
            reply.add(0xc0.toByte())
            return data.size
        }
    }

    private fun images(): Map<String, ByteArray> {
        val table = ByteBuffer.allocate(96).order(LITTLE_ENDIAN)
        table.putInt(0x020150aa).putInt(0x9000).putInt(0x6000)
        table.position(32)
        table.putInt(0x50aa).putInt(0x10000).putInt(0x3f0000)
        table.position(64)
        table.putShort(0xebeb.toShort())
        table.position(80)
        table.put(MessageDigest.getInstance("MD5").digest(table.array().copyOf(64)))
        val app = ByteArray(2051) { it.toByte() }.apply { this[0] = 0xe9.toByte(); this[12] = 0; this[13] = 0 }
        return mapOf("bootloader.bin" to app.copyOf(512), "partitions.bin" to table.array(), "amplifier.bin" to app)
    }

    @Test fun writesAndVerifiesThreeImages() {
        val rom = FakeRom()
        val files = images()
        Esp32Flasher(rom).run(files) { _, _ -> }
        for ((name, addr) in Esp32Flasher.layout) {
            val bytes = files.getValue(name)
            assertArrayEquals(bytes, rom.flash.copyOfRange(addr, addr + bytes.size))
        }
        assertTrue(rom.flash.copyOfRange(0x9000, 0xf000).all { it == (-1).toByte() })
        assertEquals(3, rom.commands.count { it == 19 })
        assertEquals(4, rom.commands.last())
        assertEquals(921600, rom.baud)
    }

    @Test fun rejectsWrongChipBeforeErase() {
        val rom = FakeRom().apply { wrongChip = true }
        assertThrows(IllegalStateException::class.java) { Esp32Flasher(rom).run(images()) { _, _ -> } }
        assertFalse(2 in rom.commands)
        assertEquals(921600, rom.baud)
    }

    @Test fun abortsOnVerificationFailure() {
        val rom = FakeRom().apply { corrupt = true }
        assertThrows(IllegalStateException::class.java) { Esp32Flasher(rom).run(images()) { _, _ -> } }
        assertFalse(4 in rom.commands)
        assertEquals(921600, rom.baud)
    }

    @Test fun rejectsBadPartitionTableBeforeReset() {
        val rom = FakeRom()
        val files = images()
        files.getValue("partitions.bin")[36] = 1
        assertThrows(IllegalArgumentException::class.java) { Esp32Flasher(rom).run(files) { _, _ -> } }
        assertTrue(rom.commands.isEmpty())
    }
}
