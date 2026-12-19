package dev.alimmz.signalr.klient

import kotlinx.io.*
import kotlinx.serialization.json.*

internal const val PACK_HANDSHAKE = """{"protocol":"messagepack","version":1}"""
internal val pingMessage = buildJsonObject { put("type", 6) }

internal fun encodeHubMessage(message: JsonObject): ByteArray {
    val type = message.getValue("type").jsonPrimitive.int
    val body = Buffer()
    body.putValue(buildJsonArray {
        add(type)
        if (type in 1..5) {
            addJsonObject {}
            add(message["invocationId"] ?: JsonNull)
        }
        when (type) {
            1, 4 -> {
                add(message.getValue("target"))
                add(message.getValue("arguments"))
                add(message["streamIds"] ?: JsonArray(emptyList()))
            }
            2 -> add(message.getValue("item"))
            3 -> when {
                "error" in message -> { add(1); add(message.getValue("error")) }
                "result" in message -> { add(3); add(message.getValue("result")) }
                else -> add(2)
            }
            5, 6 -> Unit
            8, 9 -> add(message.getValue("sequenceId"))
            else -> error("Unsupported outgoing hub message")
        }
    }, 0)
    return Buffer().apply {
        var length = body.size.toInt()
        while (length >= 128) {
            writeByte((length or 128).toByte())
            length = length ushr 7
        }
        writeByte(length.toByte())
        write(body, body.size)
    }.readByteArray()
}

internal fun decodeHubMessage(bytes: ByteArray): JsonObject = decodeFields(unpack(bytes).jsonArray)

private fun decodeFields(fields: JsonArray): JsonObject = buildJsonObject {
    val type = fields.first().jsonPrimitive.int
    put("type", type)
    if (type in 1..5) {
        require(fields[1] is JsonObject)
        if (type != 1 || fields[2] != JsonNull) {
            require(fields[2].jsonPrimitive.isString)
            put("invocationId", fields[2])
        }
    }
    when (type) {
        1, 4 -> {
            require(fields[3].jsonPrimitive.isString)
            put("target", fields[3])
            put("arguments", fields[4].jsonArray)
            fields.getOrNull(5)?.let { put("streamIds", it.jsonArray) }
        }
        2 -> put("item", fields[3])
        3 -> when (fields[3].jsonPrimitive.int) {
            1 -> {
                require(fields[4].jsonPrimitive.isString)
                put("error", fields[4])
            }
            2 -> Unit
            3 -> put("result", fields[4])
            else -> error("Invalid completion kind")
        }
        8, 9 -> put("sequenceId", fields[1])
        7 -> {
            put("error", fields[1])
            fields.getOrNull(2)?.let { put("allowReconnect", it) }
        }
    }
}

internal class InvalidHubPayload : Exception()

/** Per-connection parser. The JSON handshake may share a read with the first binary message. */
internal class HubReader(
    messagePack: Boolean,
    private var handshake: Boolean = true,
    protocol: HubProtocol = if (messagePack) MessagePackHubProtocol else JsonHubProtocol,
) {
    private val binary = protocol.transferFormat == TransferFormat.Binary
    private val text = if (protocol === JsonHubProtocol) Framer() else null
    private val decoder = if (text == null && protocol !== MessagePackHubProtocol) protocol.newDecoder() else null
    private val pending = Buffer()
    private var length = 0
    private var shift = 0

    suspend fun read(socket: TransportSession): List<JsonObject> {
        // Only transport failures can be recovered by replaying the same session.
        if (text != null) {
            val chunk = socket.read()
            return decode { text.feed(chunk).map { Json.parseToJsonElement(it).jsonObject } }
        }
        val bytes = if (binary) socket.readBytes() else socket.read().encodeToByteArray()
        return decode { feed(bytes) }
    }

    private inline fun decode(block: () -> List<JsonObject>): List<JsonObject> = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        throw InvalidHubPayload()
    }

    internal fun feed(bytes: ByteArray): List<JsonObject> = buildList {
        var offset = 0
        if (handshake) {
            val end = bytes.indexOf(RS.code.toByte())
            val count = if (end < 0) bytes.size else end
            require(pending.size + count <= MAX_PACK_SIZE)
            pending.write(bytes, 0, count)
            if (end < 0) return@buildList
            add(Json.parseToJsonElement(pending.readByteArray().decodeToString(throwOnInvalidSequence = true)).jsonObject)
            handshake = false
            offset = end + 1
        }
        if (decoder != null) {
            if (offset < bytes.size) addAll(decoder.feed(if (offset == 0) bytes else bytes.copyOfRange(offset, bytes.size)))
            return@buildList
        }
        while (offset < bytes.size) {
            // A 1 MiB cap allows at most three 7-bit length groups.
            if (shift >= 0) {
                val b = bytes[offset++].toInt() and 255
                length = length or ((b and 127) shl shift)
                if (b >= 128) {
                    require(shift < 14)
                    shift += 7
                    continue
                }
                require(length in 1..MAX_PACK_SIZE)
                shift = -1
            }
            val end = offset + minOf(bytes.size - offset, length - pending.size.toInt())
            pending.write(bytes, offset, end)
            offset = end
            if (pending.size == length.toLong()) {
                add(decodeFields(unpack(pending).jsonArray))
                length = 0
                shift = 0
            }
        }
    }
}
