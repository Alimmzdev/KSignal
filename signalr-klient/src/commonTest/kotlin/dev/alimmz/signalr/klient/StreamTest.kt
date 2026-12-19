package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalCoroutinesApi::class)
class StreamTest {
    private fun TestScope.testHub(socket: Fake) =
        HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))

    private fun Fake.item(id: Int, value: Int?) =
        receive("""{"type":2,"invocationId":"$id","item":$value}""")

    private fun Fake.complete(id: Int) = receive("""{"type":3,"invocationId":"$id"}""")

    @Test fun coldStreamsShareIdsWithInvocations() = runTest {
        val socket = Fake()
        val hub = testHub(socket)
        val stream = hub.stream<Int?>("Count", 2, "up")
        hub.start()
        try {
            assertEquals(1, socket.sent.size)
            val first = async { stream.toList() }
            val echo = async { hub.invoke<Int>("Echo", 42) }
            val second = async { stream.toList() }
            runCurrent()
            assertEquals(
                Json.parseToJsonElement("""{"type":4,"invocationId":"1","target":"Count","arguments":[2,"up"]}"""),
                Json.parseToJsonElement(socket.sent[1].dropLast(1))
            )
            socket.item(3, 5)
            socket.item(1, 1)
            socket.receive("""{"type":3,"invocationId":"2","result":42}""")
            socket.item(1, null)
            socket.complete(3)
            socket.complete(1)
            assertEquals(listOf<Int?>(1, null), first.await())
            assertEquals(listOf<Int?>(5), second.await())
            assertEquals(42, echo.await())
            assertEquals(4, socket.sent.size)
        } finally { hub.stop() }
    }

    @Test fun earlyExitCancelsOnceAndIgnoresLateFrames() = runTest {
        val socket = Fake()
        val hub = testHub(socket)
        hub.start()
        try {
            val first = async { hub.stream<Int>("Count", listOf(JsonPrimitive(10))).first() }
            runCurrent()
            socket.item(1, 7)
            assertEquals(7, first.await())
            assertEquals("""{"type":5,"invocationId":"1"}""" + RS, socket.sent.last())
            socket.item(1, 8)
            socket.complete(1)
            val next = launch { hub.stream<Int>("Count").collect() }
            runCurrent()
            next.cancelAndJoin()
            assertEquals("""{"type":5,"invocationId":"2"}""" + RS, socket.sent.last())
            assertEquals(5, socket.sent.size)
        } finally { hub.stop() }
    }

    @Test fun completionErrorFollowsBufferedItems() = runTest {
        val socket = Fake()
        val hub = testHub(socket)
        hub.start()
        try {
            val values = mutableListOf<Int>()
            val result = async {
                assertFailsWith<CompletionException> { hub.stream<Int>("Count").toList(values) }
            }
            runCurrent()
            socket.item(1, 4)
            socket.receive("""{"type":3,"invocationId":"1","error":"failed"}""")
            assertEquals("failed", result.await().serverError)
            assertEquals(listOf(4), values)
            assertEquals(2, socket.sent.size)
        } finally { hub.stop() }
    }

    @Test fun disconnectEndsStreamWithoutReplay() = runTest {
        val a = Fake()
        val b = Fake()
        val sockets = ArrayDeque(listOf(a, b))
        val hub = HubConnection({ sockets.removeFirst() }, Backoff(1, 1),
            dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        try {
            val loss = async { assertFailsWith<ConnectionException> { hub.stream<Int>("Count").collect() } }
            runCurrent()
            a.receive("""{"type":7,"allowReconnect":true}""")
            loss.await()
            advanceTimeBy(2)
            assertEquals(listOf(HANDSHAKE + RS), b.sent)
        } finally { hub.stop() }
    }

    @Test fun overflowCancelsOnlySlowStream() = runTest {
        val socket = Fake()
        val hub = testHub(socket)
        hub.start()
        try {
            val gate = CompletableDeferred<Unit>()
            val slow = async {
                assertFailsWith<StreamBufferOverflowException> {
                    hub.stream<Int>("Slow").collect { gate.await() }
                }
            }
            runCurrent()
            socket.item(1, 0)
            runCurrent()
            repeat(257) { socket.item(1, it) }
            runCurrent()
            assertEquals("""{"type":5,"invocationId":"1"}""" + RS, socket.sent.last())
            val other = async { hub.invoke<Unit>("Other") }
            runCurrent()
            socket.complete(2)
            other.await()
            gate.complete(Unit)
            slow.await()
            assertEquals(HubState.Connected, hub.state.value)
        } finally { hub.stop() }
    }
}
