package dev.alimmz.signalr.klient

import kotlin.io.encoding.Base64
import kotlinx.io.*
import kotlinx.serialization.json.*

/** UTC seconds since 1970 and a positive fractional second, including before the epoch. */
public data class MessagePackTimestamp(val epochSeconds: Long, val nanoseconds: Int = 0) {
    init { require(nanoseconds in 0..999_999_999) }
}

/** Application-defined extension. Negative codes are reserved by MessagePack. */
public class MessagePackExtension(public val type: Int, public val data: ByteArray) {
    init { require(type in 0..127) }
    override fun equals(other: Any?): Boolean =
        other is MessagePackExtension && type == other.type && data.contentEquals(other.data)
    override fun hashCode(): Int = 31 * type + data.contentHashCode()
}

// Identity, never string equality, disambiguates these values from ordinary user arrays.
// A compact string avoids allocating one JsonPrimitive per byte in the shared hub model.
private val binary = JsonPrimitive("bin")
private val extension = JsonPrimitive("ext")
private val timestamp = JsonPrimitive("timestamp")

@PublishedApi
internal fun specialValue(value: Any?): JsonArray? = when (value) {
    is ByteArray -> buildJsonArray {
        require(value.size <= MAX_PACK_SIZE)
        add(binary)
        add(Base64.encode(value))
    }
    is MessagePackExtension -> buildJsonArray {
        require(value.data.size <= MAX_PACK_SIZE)
        add(extension)
        add(value.type)
        add(Base64.encode(value.data))
    }
    is MessagePackTimestamp -> buildJsonArray {
        add(timestamp)
        add(value.epochSeconds)
        add(value.nanoseconds)
    }
    else -> null
}

@PublishedApi
internal fun JsonElement.specialPayload(): Any? {
    if (this !is JsonArray) return null
    val marker = firstOrNull()
    return when {
        marker === binary -> Base64.decode(this[1].jsonPrimitive.content)
        marker === extension -> MessagePackExtension(this[1].jsonPrimitive.int, Base64.decode(this[2].jsonPrimitive.content))
        marker === timestamp -> MessagePackTimestamp(this[1].jsonPrimitive.long, this[2].jsonPrimitive.int)
        else -> null
    }
}

private fun Buffer.variableSize(tag: Int, n: Int) {
    when {
        n <= 255 -> { byte(tag); byte(n) }
        n <= 65535 -> { byte(tag + 1); writeShort(n.toShort()) }
        else -> { byte(tag + 2); writeInt(n) }
    }
}

internal fun Buffer.writeSpecial(value: Any) {
    when (value) {
        is ByteArray -> {
            variableSize(0xc4, value.size)
            write(value)
        }
        is MessagePackExtension -> {
            val n = value.data.size
            when (n) {
                1, 2, 4, 8, 16 -> byte(0xd4 + n.countTrailingZeroBits())
                else -> variableSize(0xc7, n)
            }
            byte(value.type)
            write(value.data)
        }
        is MessagePackTimestamp -> {
            val seconds = value.epochSeconds
            val nanos = value.nanoseconds
            when {
                nanos == 0 && seconds in 0..0xffffffffL -> {
                    byte(0xd6)
                    byte(-1)
                    writeInt(seconds.toInt())
                }
                seconds in 0 until (1L shl 34) -> {
                    byte(0xd7)
                    byte(-1)
                    writeLong((nanos.toLong() shl 34) or seconds)
                }
                else -> {
                    byte(0xc7)
                    byte(12)
                    byte(-1)
                    writeInt(nanos)
                    writeLong(seconds)
                }
            }
        }
        else -> error("Invalid MessagePack value")
    }
}

internal fun Buffer.readExtension(n: Int): JsonArray {
    require(n >= 0 && n < size)
    val type = readByte().toInt()
    val value = if (type != -1) MessagePackExtension(type, readByteArray(n)) else when (n) {
        4 -> MessagePackTimestamp(readInt().toLong() and 0xffffffffL)
        8 -> {
            val bits = readLong()
            MessagePackTimestamp(bits and 0x3ffffffffL, (bits ushr 34).toInt())
        }
        12 -> {
            val nanos = readInt()
            MessagePackTimestamp(readLong(), nanos)
        }
        else -> error("Invalid timestamp length")
    }
    return checkNotNull(specialValue(value))
}
