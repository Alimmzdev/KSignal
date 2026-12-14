package io.github.alimmzdev.ksignal

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

private class Fake(handshake: String = "{}") : Transport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val sent = mutableListOf<String>()
    var closed = false
    init { receive(handshake) }
    fun receive(json: String) { inbound.trySend(json + RS) }
    override suspend fun send(text: String) { sent.add(text) }
    override suspend fun read() = inbound.receive()
    override fun shutdown() { closed = true }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HubTest {
    @Test fun framing() {
        val reader = Framer()
        assertTrue(reader.feed("{").isEmpty())
        assertEquals(listOf("{}", PING), reader.feed("}$RS$PING$RS{"))
        assertEquals(listOf("{}"), reader.feed("}$RS"))
    }

    @Test fun backoff() {
        val fixed = Backoff(10, 35, 0.0)
        assertEquals(listOf(10L, 20L, 35L, 35L), (0..3).map(fixed::delayMs))
        repeat(100) { assertTrue(Backoff().delayMs(0) in 750..1000) }
    }

    @Test fun rejectedHandshake() = runTest {
        val socket = Fake("""{"error":"denied"}""")
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        assertFailsWith<ConnectionException> { hub.start() }
        assertTrue(socket.closed)
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun completionsAndEvents() = runTest {
        val socket = Fake()
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        assertEquals(HANDSHAKE + RS, socket.sent.single())
        val events = async(start = CoroutineStart.UNDISPATCHED) { hub.on<Int>("event").take(2).toList() }
        val first = async { hub.invoke<Int>("count") }
        val second = async { assertFailsWith<CompletionException> { hub.invoke<Unit>("fail") } }
        runCurrent()
        socket.receive("""{"type":3,"invocationId":"2","error":"invalid"}""")
        socket.receive("""{"type":3,"invocationId":"1","result":42}""")
        for (n in 1..2) socket.receive("""{"type":1,"target":"Event","arguments":[$n]}""")
        assertEquals(42, first.await())
        assertEquals("invalid", second.await().serverError)
        assertEquals(listOf(1, 2), events.await())
        hub.send("notify")
        assertFalse("invocationId" in socket.sent.last())
        hub.stop()
        hub.stop()
        assertTrue(socket.closed)
    }

    @Test fun idleTimeoutAndResubscription() = runTest {
        val a = Fake()
        val b = Fake()
        val sockets = ArrayDeque(listOf(a, b))
        var subscribed = false
        val hub = HubConnection(
            { sockets.removeFirst() }, Backoff(10, 10, 0.0),
            { invoke<Unit>("SubscribeDevice", listOf(JsonPrimitive("id"))); subscribed = true },
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        hub.start()
        repeat(3) {
            advanceTimeBy(16000)
            a.receive(PING)
            runCurrent()
            assertEquals(HubState.Connected, hub.state.value)
        }
        assertEquals(3, a.sent.count { it == PING + RS })
        advanceTimeBy(30001)
        assertEquals(HubState.Reconnecting, hub.state.value)
        advanceTimeBy(10)
        assertTrue("SubscribeDevice" in b.sent.last())
        b.receive("""{"type":3,"invocationId":"1"}""")
        runCurrent()
        assertTrue(subscribed)
        b.receive("""{"type":7}""")
        runCurrent()
        assertEquals(HubState.Disconnected, hub.state.value)
        hub.stop()
    }

    @Test fun stopInsideCallbackCancelsWorker() = runTest {
        val sockets = listOf(Fake(), Fake())
        var index = 0
        val hub = HubConnection(
            { sockets[index++] }, Backoff(1, 1), { stop() },
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        hub.start()
        sockets.first().receive("""{"type":7,"allowReconnect":true}""")
        advanceTimeBy(10)
        assertEquals(HubState.Disconnected, hub.state.value)
        assertTrue(sockets.all { it.closed })
    }
}
