package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.serialization.json.*

class MessagePackValuesTest {
    private fun encode(value: Any) = pack(checkNotNull(specialValue(value)))

    @Test fun binaryBoundaries() {
        for (n in listOf(0, 1, 255, 256, 65535, 65536)) {
            val data = ByteArray(n) { it.toByte() }
            val encoded = encode(data)
            assertEquals(when (n) {
                in 0..255 -> 0xc4
                in 256..65535 -> 0xc5
                else -> 0xc6
            }, encoded.first().toInt() and 255)
            assertContentEquals(data, unpack(encoded).specialPayload() as ByteArray)
        }
    }

    @Test fun extensionHeaders() {
        for ((n, tag) in mapOf(0 to 0xc7, 1 to 0xd4, 2 to 0xd5, 4 to 0xd6, 8 to 0xd7,
            16 to 0xd8, 255 to 0xc7, 256 to 0xc8, 65536 to 0xc9)) {
            val value = MessagePackExtension(127, ByteArray(n) { it.toByte() })
            val bytes = encode(value)
            assertEquals(tag, bytes.first().toInt() and 255)
            assertEquals(value, unpack(bytes).specialPayload())
        }
    }

    @Test fun timestampFormats() {
        assertContentEquals(byteArrayOf(-42, -1, 0, 0, 0, 1), encode(MessagePackTimestamp(1)))
        assertContentEquals(byteArrayOf(-41, -1, 0, 0, 0, 4, 0, 0, 0, 1), encode(MessagePackTimestamp(1, 1)))
        for ((seconds, length) in mapOf(0xffffffffL to 6, 0x100000000L to 10,
            0x3ffffffffL to 10, 0x400000000L to 15, -1L to 15, Long.MIN_VALUE to 15)) {
            val date = MessagePackTimestamp(seconds)
            assertEquals(length, encode(date).size)
            assertEquals(date, unpack(encode(date)).specialPayload())
        }
        val fractional = MessagePackTimestamp(-1, 999999999)
        assertEquals(fractional, unpack(encode(fractional)).specialPayload())
    }

    @Test fun malformedValues() {
        assertFails { MessagePackTimestamp(0, 1000000000) }
        assertFails { MessagePackExtension(-1, byteArrayOf()) }
        for (bytes in listOf(byteArrayOf(-60, 2, 0), byteArrayOf(-44, -1, 0),
            byteArrayOf(-44, -2, 0), byteArrayOf(-55, -1, -1, -1, -1, 42),
            byteArrayOf(-41, -1, -1, -1, -1, -1, 0, 0, 0, 1))) {
            assertFails { unpack(bytes) }
        }
    }

    @Test fun ordinaryArraysStayArrays() {
        val data = Json.parseToJsonElement("""[["bin","QQ=="],["timestamp",1,0],["ext",2,""]]""").jsonArray
        assertEquals(data, unpack(pack(data)))
        unpack(pack(data)).jsonArray.forEach { assertNull(it.specialPayload()) }
    }
}
