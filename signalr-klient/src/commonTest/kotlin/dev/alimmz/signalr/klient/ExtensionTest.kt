package dev.alimmz.signalr.klient

import io.ktor.http.Url
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

class ExtensionTest {
    private val codec = object : HubProtocol {
        override val name = "compact"
        override val version = 3
        override val transferFormat = TransferFormat.Binary
        override fun encode(message: JsonObject) = byteArrayOf(message.getValue("type").jsonPrimitive.int.toByte())
        override fun newDecoder(): HubDecoder {
            var id: Int? = null
            return HubDecoder { bytes ->
                buildList {
                    for (byte in bytes) {
                        if (id == null) id = byte.toInt()
                        else {
                            add(buildJsonObject {
                                put("type", 3)
                                put("invocationId", id.toString())
                                put("result", byte.toInt())
                            })
                            id = null
                        }
                    }
                }
            }
        }
    }

    @Test fun splitHandshakeAndCoalescedBinaryMessages() {
        val reader = HubReader(false, protocol = codec)
        assertTrue(reader.feed("{".encodeToByteArray()).isEmpty())
        assertEquals(listOf(JsonObject(emptyMap())), reader.feed("}$RS".encodeToByteArray() + byteArrayOf(1)))
        val replies = reader.feed(byteArrayOf(9, 2, 10))
        assertEquals(listOf("1", "2"), replies.map { it["invocationId"]!!.jsonPrimitive.content })
        assertEquals(listOf(9, 10), replies.map { it["result"]!!.jsonPrimitive.int })
    }

    @Test fun customHandshakeAndInvocation() = runTest {
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val session = object : TransportSession {
            override suspend fun send(text: String) {
                assertEquals("""{"protocol":"compact","version":3}""" + RS, text)
                incoming.send("{}$RS".encodeToByteArray())
            }
            override suspend fun sendBinary(bytes: ByteArray) {
                assertContentEquals(byteArrayOf(1), bytes)
                incoming.send(byteArrayOf(1, 42))
            }
            override suspend fun readBytes() = incoming.receive()
            override fun shutdown() { incoming.close() }
        }
        val hub = HubConnection({ session }, protocol = codec, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        try { assertEquals(42, hub.invoke<Int>("Answer")) } finally { hub.stop() }
    }

    @Test fun customNegotiationChecksNameAndFormat() = runTest {
        val factory = object : Transport {
            override val name = "Tunnel"
            override suspend fun connect(context: TransportContext) = Fake()
        }
        val options = SocketOptions(transport = HubTransport.Custom, custom = factory, binary = true)
        val target = Destination(Url("https://example.org/hub"), null, options)
        suspend fun offer(name: String, format: String) = negotiate(target) {
            Json.parseToJsonElement("""{"connectionId":"abc","availableTransports":[
                {"transport":"$name","transferFormats":["$format"]}]}""").jsonObject
        }
        assertFails { offer("Tunnel", "Text") }
        assertFails { offer("WebSockets", "Binary") }
        assertEquals("abc", offer("Tunnel", "Binary").first.url.parameters["id"])
    }
}
