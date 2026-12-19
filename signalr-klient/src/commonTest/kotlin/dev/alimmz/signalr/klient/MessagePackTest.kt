package dev.alimmz.signalr.klient

import io.ktor.http.Url
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

class MessagePackTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private val handshake = "{}$RS".encodeToByteArray()
    private val ping = bytes(2, 0x91, 6)

    @Test fun wireVectors() {
        assertContentEquals(ping, encodeHubMessage(pingMessage))
        assertContentEquals(bytes(8, 0x96, 1, 0x80, 0xc0, 0xa1, 65, 0x90, 0x90),
            encodeHubMessage(invocation("A", emptyList(), null)))
        assertContentEquals(bytes(6, 0x94, 3, 0x80, 0xa1, 49, 2), encodeHubMessage(uploadCompletion("1")))
        val result = decodeHubMessage(bytes(0x95, 3, 0x80, 0xa1, 49, 3, 0xc0))
        assertEquals(JsonNull, result["result"])
        assertContentEquals(bytes(7, 0x95, 3, 0x80, 0xa1, 49, 3, 0xc0), encodeHubMessage(result))
        assertEquals(JsonPrimitive(true), decodeHubMessage(bytes(0x93, 7, 0xc0, 0xc3))["allowReconnect"])
        assertEquals(JsonPrimitive("x"), decodeHubMessage(bytes(0x95, 3, 0x80, 0xa1, 49, 1, 0xa1, 120))["error"])
    }

    @Test fun nestedValuesAndStreams() {
        val item = Json.parseToJsonElement("""{"name":"سلام","list":[null,true,false,-33,-129,128,65536,-9223372036854775808,18446744073709551615,1.5]}""")
        assertEquals(item, unpack(pack(item)))
        assertEquals(JsonPrimitive(4294967295L), unpack(bytes(0xce,255,255,255,255)))
        for (msg in listOf(uploadItem("2", item), cancelInvocation("2"), uploadCompletion("2", true),
            invocation("Sum", listOf(item), "1", streaming = true, uploadIds = listOf("2")))) {
            val reader = HubReader(true)
            assertEquals(msg, reader.feed(handshake + encodeHubMessage(msg)).last())
        }
    }

    @Test fun splitHandshakeVarintAndPayload() {
        val item = uploadItem("1", JsonPrimitive("$RS".repeat(300)))
        val data = handshake + encodeHubMessage(item) + ping + ping
        val expected = listOf(JsonObject(emptyMap()), item, pingMessage, pingMessage)
        assertEquals(expected, HubReader(true).feed(data))
        val reader = HubReader(true)
        assertEquals(expected, data.flatMap { reader.feed(byteArrayOf(it)) })
    }

    @Test fun rejectsInvalidFrames() {
        for (data in listOf(bytes(0), bytes(128,128,128), bytes(129,128,64), bytes(2,0x91,0xc1),
            bytes(3,0x91,6,0), bytes(1,0x90), bytes(5,0xdd,255,255,255,255))) {
            assertFails { HubReader(true).feed(handshake + data) }
        }
        assertFails { unpack(ByteArray(70) { 0x91.toByte() } + bytes(0xc0)) }
    }

    @Test fun requiresBinaryNegotiation() = runTest {
        val initial = Destination(Url("https://example.org/hub"), null, SocketOptions(binary = true))
        val offer = Json.parseToJsonElement("""{"connectionId":"id","availableTransports":[
            {"transport":"WebSockets","transferFormats":["Text"]},
            {"transport":"LongPolling","transferFormats":["Text","Binary"]}]}""").jsonObject
        assertFails { negotiate(initial) { offer } }
        val attempt = TransportAttempt(listOf(HubTransport.WebSockets, HubTransport.LongPolling))
        assertEquals(HubTransport.LongPolling, negotiate(initial, attempt) { offer }.first.options.transport)
    }

    @Test fun binaryInvocation() = runTest {
        val replies = Channel<ByteArray>(Channel.UNLIMITED)
        val socket = object : TransportSession {
            override suspend fun send(text: String) {
                assertEquals(PACK_HANDSHAKE + RS, text)
                replies.send(handshake + ping)
            }
            override suspend fun sendBinary(bytes: ByteArray) {
                assertContentEquals(encodeHubMessage(invocation("Count", emptyList(), "1")), bytes)
                replies.send(this@MessagePackTest.bytes(7, 0x95, 3, 0x80, 0xa1, 49, 3, 42))
            }
            override suspend fun readBytes() = replies.receive()
            override suspend fun read(): String = error("Unexpected text read")
            override fun shutdown() { replies.close() }
        }
        val entries = mutableListOf<String>()
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler), messagePack = true,
            logMessageContent = true, diagnostics = DiagnosticLogger { _, message -> entries.add(message) })
        hub.start()
        try { assertEquals(42, hub.invoke<Int>("Count")) } finally { hub.stop() }
        assertTrue(entries.any { it.startsWith("Sent hub message") && "Count" in it })
        assertTrue(entries.any { it.startsWith("Received hub message") && "42" in it })
    }
}
