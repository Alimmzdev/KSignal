package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

internal class Fake(handshake: String = "{}", override val connectionId: String? = null) : TransportSession {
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
        val messages = mutableListOf<String>()
        val hub = HubConnection(
            { socket },
            dispatcher = StandardTestDispatcher(testScheduler),
            diagnostics = DiagnosticLogger { _, message -> messages.add(message) },
        )
        val error = assertFailsWith<ConnectionStageException> { hub.start() }
        assertEquals(ConnectionStage.Handshake, error.stage)
        assertEquals("denied", error.serverError)
        assertTrue(messages.any { it.contains("Handshake") })
        assertTrue(messages.none { it.contains("denied") })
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
            hooks = Lifecycle().apply { reconnected.add { invoke<Unit>("JoinRoom", "general"); subscribed = true } },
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
        assertTrue("JoinRoom" in b.sent.last())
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
            { sockets[index++] }, Backoff(1, 1), hooks = Lifecycle().apply { reconnected.add { stop() } },
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        hub.start()
        sockets.first().receive("""{"type":7,"allowReconnect":true}""")
        advanceTimeBy(10)
        assertEquals(HubState.Disconnected, hub.state.value)
        assertTrue(sockets.all { it.closed })
    }

    @Test fun mixedArgumentsAndLegacyList() = runTest {
        val socket = Fake()
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        try {
            assertNull(hub.connectionId)
            hub.send("Post", "text", 1, true, null, hubArg(listOf(2, 3)), mapOf("a" to 4))
            fun sentArgs() = Json.parseToJsonElement(socket.sent.last().dropLast(1)).jsonObject["arguments"]
            assertEquals(Json.parseToJsonElement("""["text",1,true,null,[2,3],{"a":4}]"""), sentArgs())
            hub.send("Post", listOf(JsonPrimitive(5)))
            assertEquals(Json.parseToJsonElement("[5]"), sentArgs())
            assertFailsWith<IllegalArgumentException> { hub.send("Post", Any()) }
        } finally {
            hub.stop()
        }
    }

    @Test fun emptyAndMultipleArguments() = runTest {
        val socket = Fake()
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        try {
            val empty = async(start = CoroutineStart.UNDISPATCHED) { hub.on<Unit>("Reset").first() }
            val pair = async(start = CoroutineStart.UNDISPATCHED) { hub.onPair<String, Int>("Row").first() }
            val raw = async(start = CoroutineStart.UNDISPATCHED) { hub.onArguments("Data").first() }
            socket.receive("""{"type":1,"target":"reset","arguments":[]}""")
            socket.receive("""{"type":1,"target":"ROW","arguments":["ok",2]}""")
            socket.receive("""{"type":1,"target":"Data","arguments":[null,false,1]}""")
            assertEquals(Unit, empty.await())
            assertEquals("ok" to 2, pair.await())
            assertEquals("[null,false,1]", raw.await().toString())
        } finally {
            hub.stop()
        }
    }

    @Test fun listenerRemovalIsScoped() = runTest {
        val socket = Fake()
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        val seen = mutableListOf<Int>()
        val one = hub.listen(backgroundScope, "Event") { seen.add(1) }
        val two = hub.listen(backgroundScope, "event") { seen.add(2) }
        val other = hub.listen(backgroundScope, "Other") { seen.add(3) }
        hub.start()
        hub.off(one)
        socket.receive("""{"type":1,"target":"Event","arguments":[]}""")
        runCurrent()
        assertEquals(listOf(2), seen)
        hub.off("EVENT")
        assertTrue(two.isCancelled)
        assertTrue(other.isActive)
        hub.stop()
    }

    @Test fun lifecycleAndConnectionIds() = runTest {
        val first = Fake(connectionId = "A")
        val next = Fake(connectionId = "B")
        val sockets = ArrayDeque(listOf(first, next))
        val seen = mutableListOf<String>()
        val hooks = Lifecycle().apply {
            reconnecting.add { seen.add("lost ${it.connectionId} ${it.serverError}") }
            reconnected.add { error("one bad handler") }
            reconnected.add { seen.add("joined $connectionId") }
            closed.add { seen.add("${it.cause} ${it.connectionId} ${state.value}") }
        }
        val hub = HubConnection({ sockets.removeFirst() }, Backoff(10, 10, 0.0),
            dispatcher = StandardTestDispatcher(testScheduler), hooks = hooks)
        hub.start()
        assertEquals("A", hub.connectionId)
        first.receive("""{"type":7,"error":"restart","allowReconnect":true}""")
        runCurrent()
        assertNull(hub.connectionId)
        advanceTimeBy(11)
        assertEquals("B", hub.connectionIds.value)
        hub.stop()
        hub.stop()
        assertNull(hub.connectionId)
        assertEquals(listOf("lost A restart", "joined B", "Stopped B Disconnecting"), seen)
    }

    @Test fun terminalCloseReportsReasonAndAllowsRestart() = runTest {
        val sockets = ArrayDeque(listOf(Fake(connectionId = "one"), Fake(connectionId = "two")))
        val first = sockets.first()
        val ends = mutableListOf<DisconnectInfo>()
        val hub = HubConnection({ sockets.removeFirst() },
            dispatcher = StandardTestDispatcher(testScheduler),
            hooks = Lifecycle().apply { closed.add { ends.add(it) } })
        hub.start()
        first.receive("""{"type":7,"error":"maintenance"}""")
        runCurrent()
        assertEquals(DisconnectInfo(DisconnectCause.ServerClose, "one", "maintenance"), ends.single())
        assertEquals(HubState.Disconnected, hub.state.value)
        hub.start()
        assertEquals("two", hub.connectionId)
        hub.stop()
        assertEquals(DisconnectInfo(DisconnectCause.Stopped, "two"), ends.last())
    }

    @Test fun timeoutDuringReconnectDoesNotRepeatNotification() = runTest {
        val initial = Fake()
        var calls = 0
        val losses = mutableListOf<DisconnectInfo>()
        val hub = HubConnection(
            { if (calls++ == 0) initial else error("unavailable") },
            Backoff(10, 10, 0.0), dispatcher = StandardTestDispatcher(testScheduler),
            hooks = Lifecycle().apply { reconnecting.add { losses.add(it) } }
        )
        hub.start()
        advanceTimeBy(30035)
        assertEquals(4, calls)
        assertEquals(DisconnectCause.Timeout, losses.single().cause)
        assertEquals(ConnectionStage.Receive, assertIs<ConnectionTimeoutException>(losses.single().failure).stage)
        hub.stop()
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun startupTimeoutReportsCurrentStage() = runTest {
        for (stage in listOf(ConnectionStage.Authentication, ConnectionStage.Negotiation, ConnectionStage.WebSocket)) {
            val hub = HubConnection(
                { attempt -> attempt.stage = stage; awaitCancellation() },
                dispatcher = StandardTestDispatcher(testScheduler),
            )
            val failure = assertFailsWith<ConnectionTimeoutException> { hub.start() }
            assertEquals(stage, failure.stage)
            assertEquals(HubState.Disconnected, hub.state.value)
        }
    }

    @Test fun pendingInvokeReceivesTypedFailureWithoutPayload() = runTest {
        val socket = Fake()
        val messages = mutableListOf<String>()
        val hub = HubConnection(
            { socket },
            dispatcher = StandardTestDispatcher(testScheduler),
            diagnostics = DiagnosticLogger { _, message -> messages.add(message) },
        )
        hub.start()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            assertFailsWith<ConnectionStageException> { hub.invoke<Unit>("Echo") }
        }
        socket.receive("private-payload")
        assertEquals(ConnectionStage.Receive, pending.await().stage)
        assertTrue(messages.none { "private-payload" in it })
        hub.stop()
    }
}
