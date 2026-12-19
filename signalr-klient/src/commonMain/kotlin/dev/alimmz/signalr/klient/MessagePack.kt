package dev.alimmz.signalr.klient

import kotlinx.io.*
import kotlinx.serialization.json.*

// MessagePack subset for the shared kotlinx.serialization value model.
// Buffer reads and writes fixed-width numbers in network byte order.
internal const val MAX_PACK_SIZE = 1 shl 20
private const val MAX_DEPTH = 64

internal fun pack(value: JsonElement): ByteArray = Buffer().apply {
    putValue(value, 0)
}.readByteArray()

internal fun Buffer.byte(n: Int) = writeByte(n.toByte())

private fun Buffer.length(n: Int, fixed: Int, limit: Int, tag16: Int) {
    when {
        n < limit -> byte(fixed + n)
        limit == 32 && n < 256 -> { byte(0xd9); byte(n) }
        n <= 65535 -> { byte(tag16); writeShort(n.toShort()) }
        else -> { byte(tag16 + 1); writeInt(n) }
    }
}

internal fun Buffer.putValue(value: JsonElement, depth: Int) {
    require(depth <= MAX_DEPTH)
    when (value) {
        JsonNull -> byte(0xc0)
        is JsonObject -> {
            length(value.size, 0x80, 16, 0xde)
            for ((key, item) in value) {
                putValue(JsonPrimitive(key), depth + 1)
                putValue(item, depth + 1)
            }
        }
        is JsonArray -> {
            val special = value.specialPayload()
            if (special != null) writeSpecial(special)
            else {
                length(value.size, 0x90, 16, 0xdc)
                for (item in value) putValue(item, depth + 1)
            }
        }
        is JsonPrimitive -> when {
            value.isString -> {
                val text = value.content
                // Most IDs, method names and property keys fit in a fixstr.
                if (text.length < 32 && text.all { it.code < 128 }) {
                    byte(0xa0 + text.length)
                    writeString(text)
                } else {
                    val data = text.encodeToByteArray(throwOnInvalidSequence = true)
                    length(data.size, 0xa0, 32, 0xda)
                    write(data)
                }
            }
            value.booleanOrNull != null -> byte(if (value.boolean) 0xc3 else 0xc2)
            value.longOrNull != null -> {
                val n = value.long
                when (n) {
                    in -32L..127L -> byte(n.toInt())
                    in 128L..255L -> { byte(0xcc); byte(n.toInt()) }
                    in -128L..-33L -> { byte(0xd0); byte(n.toInt()) }
                    in Short.MIN_VALUE..Short.MAX_VALUE -> { byte(0xd1); writeShort(n.toShort()) }
                    in Int.MIN_VALUE..Int.MAX_VALUE -> { byte(0xd2); writeInt(n.toInt()) }
                    else -> { byte(0xd3); writeLong(n) }
                }
            }
            value.content.toULongOrNull() != null -> { byte(0xcf); writeLong(value.content.toULong().toLong()) }
            else -> {
                val number = value.double
                require(number.isFinite() && value.content.any { it in ".eE" })
                byte(0xcb)
                writeLong(number.toBits())
            }
        }
    }
    require(size <= MAX_PACK_SIZE)
}

internal fun unpack(bytes: ByteArray): JsonElement {
    require(bytes.size in 1..MAX_PACK_SIZE)
    return unpack(Buffer().apply { write(bytes) })
}

internal fun unpack(buffer: Buffer): JsonElement {
    return buffer.value(0).also { require(buffer.exhausted()) }
}

private fun Buffer.u8() = readByte().toInt() and 255
private fun Buffer.u16() = readShort().toInt() and 65535

private fun Buffer.value(depth: Int): JsonElement {
    require(depth <= MAX_DEPTH)
    fun checked(n: Int): Int = n.also { require(it >= 0 && it <= size) }
    fun string(n: Int) = JsonPrimitive(readByteArray(checked(n)).decodeToString(throwOnInvalidSequence = true))
    fun array(n: Int) = buildJsonArray {
        repeat(checked(n)) { add(value(depth + 1)) }
    }
    fun map(n: Int) = buildJsonObject {
        repeat(checked(n)) {
            val key = value(depth + 1).jsonPrimitive
            require(key.isString && put(key.content, value(depth + 1)) == null)
        }
    }
    return when (val tag = u8()) {
        in 0..127 -> JsonPrimitive(tag)
        in 0x80..0x8f -> map(tag and 15)
        in 0x90..0x9f -> array(tag and 15)
        in 0xa0..0xbf -> string(tag and 31)
        0xc0 -> JsonNull
        0xc2, 0xc3 -> JsonPrimitive(tag == 0xc3)
        in 0xc4..0xc6 -> {
            val n = when (tag) { 0xc4 -> u8(); 0xc5 -> u16(); else -> readInt() }
            checkNotNull(specialValue(readByteArray(checked(n))))
        }
        0xc7 -> readExtension(u8())
        0xc8 -> readExtension(u16())
        0xc9 -> readExtension(readInt())
        in 0xd4..0xd8 -> readExtension(1 shl (tag - 0xd4))
        0xca -> JsonPrimitive(Float.fromBits(readInt()).also { require(it.isFinite()) })
        0xcb -> JsonPrimitive(Double.fromBits(readLong()).also { require(it.isFinite()) })
        0xcc -> JsonPrimitive(u8())
        0xcd -> JsonPrimitive(u16())
        0xce -> JsonPrimitive(readInt().toLong() and 0xffffffffL)
        0xcf -> Json.parseToJsonElement(readLong().toULong().toString())
        0xd0 -> JsonPrimitive(readByte())
        0xd1 -> JsonPrimitive(readShort())
        0xd2 -> JsonPrimitive(readInt())
        0xd3 -> JsonPrimitive(readLong())
        0xd9 -> string(u8())
        0xda -> string(u16())
        0xdb -> string(readInt())
        0xdc -> array(u16())
        0xdd -> array(readInt())
        0xde -> map(u16())
        0xdf -> map(readInt())
        in 0xe0..0xff -> JsonPrimitive(tag - 256)
        else -> throw IllegalArgumentException("Unsupported MessagePack tag")
    }
}
