package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalCoroutinesApi::class)
class ClientResultsTest {
    private val socket = Fake()

    private fun TestScope.hub(limit: Long? = null) = HubConnection(
        { socket }, dispatcher = StandardTestDispatcher(testScheduler),
        invocationTimeoutMs = limit, clientResultTimeoutMs = limit,
    )

    private fun request(id: String, target: String, args: String = "[]") {
        socket.receive("""{"type":1,"invocationId":"$id","target":"$target","arguments":$args}""")
    }

    private fun replies() = socket.sent.drop(1).map {
        assertTrue(it.endsWith(RS))
        Json.parseToJsonElement(it.dropLast(1)).jsonObject
    }.filter { it["type"] == JsonPrimitive(3) }.associateBy { it.getValue("invocationId").jsonPrimitive.content }

    @Test fun typedRepliesDistinguishVoidAndNull() = runTest {
        val hub = hub()
        hub.onResult<String, Boolean>("Check") { it == "ok" }
        hub.onResultPair<Int, Int, Int>("Sum") { a, b -> a + b }
        hub.onResult<Unit, String?>("Nullable") { null }
        hub.onResultArguments<Unit>("Void") { }
        hub.start()
        try {
            request("a", "CHECK", """["ok"]""")
            request("b", "Sum", "[2,3]")
            request("c", "Nullable")
            request("d", "Void")
            runCurrent()
            val results = replies()
            assertEquals(JsonPrimitive(true), results.getValue("a")["result"])
            assertEquals(JsonPrimitive(5), results.getValue("b")["result"])
            assertEquals(JsonNull, results.getValue("c")["result"])
            assertEquals(setOf("type", "invocationId"), results.getValue("d").keys)
        } finally { hub.stop() }
    }

    @Test fun handlesMissingInvalidAndPrivateErrors() = runTest {
        val hub = hub()
        hub.onResult<Int, Int>("Private") { error("secret") }
        hub.onResult<Unit, Int>("Public") { throw ClientResultException("Declined") }
        hub.start()
        try {
            request("1", "Missing")
            request("2", "Private", "[1]")
            request("3", "Private", """["sensitive"]""")
            request("4", "Public")
            runCurrent()
            assertEquals(4, replies().size)
            assertTrue(replies().values.all { "error" in it && "result" !in it })
            assertEquals(JsonPrimitive("Declined"), replies().getValue("4")["error"])
            assertTrue(socket.sent.none { "secret" in it || "sensitive" in it })
            assertEquals(HubState.Connected, hub.state.value)
        } finally { hub.stop() }
    }

    @Test fun registrationAndBroadcastAreIndependent() = runTest {
        val hub = hub()
        val old = hub.onResult<Unit, Int>("Count") { 1 }
        assertFailsWith<IllegalArgumentException> { hub.onResult<Unit, Int>("COUNT") { 2 } }
        old.dispose()
        var calls = 0
        hub.onResult<Unit, Int>("Count") { ++calls }
        old.dispose()
        hub.start()
        try {
            val event = async(start = CoroutineStart.UNDISPATCHED) { hub.on<Unit>("Count").first() }
            socket.receive("""{"type":1,"target":"Count","arguments":[]}""")
            event.await()
            assertEquals(0, calls)
            request("1", "count")
            runCurrent()
            assertEquals(1, calls)
            assertEquals(2, socket.sent.size)
        } finally { hub.stop() }
    }

    @Test fun nestedCallCanReuseServerId() = runTest {
        val hub = hub()
        hub.onResult<Unit, Int>("Ask") { hub.invoke<Int>("Get") + 1 }
        hub.start()
        try {
            request("1", "Ask")
            runCurrent()
            socket.receive("""{"type":3,"invocationId":"1","result":41}""")
            runCurrent()
            assertEquals(JsonPrimitive(42), replies().getValue("1")["result"])
        } finally { hub.stop() }
    }

    @Test fun remoteCancelAndDisconnectStopPendingHandlers() = runTest {
        val hub = hub()
        val stopped = mutableSetOf<Int>()
        hub.onResult<Int, Unit>("Wait") { id ->
            try { awaitCancellation() } finally { stopped.add(id) }
        }
        hub.start()
        request("1", "Wait", "[1]")
        request("2", "Wait", "[2]")
        runCurrent()
        socket.receive("""{"type":5,"invocationId":"1"}""")
        runCurrent()
        assertEquals(setOf(1), stopped)
        socket.receive("""{"type":7}""")
        runCurrent()
        assertEquals(setOf(1, 2), stopped)
        assertTrue(replies().isEmpty())
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun timeoutsLeaveConnectionUsableAndIgnoreLateResults() = runTest {
        val hub = hub(100)
        hub.onResult<Unit, Int>("Slow") { awaitCancellation() }
        hub.start()
        try {
            request("in", "Slow")
            val timeout = assertFailsWith<InvocationTimeoutException> { hub.invoke<Int>("Slow") }
            assertEquals(100L, timeout.timeoutMs)
            runCurrent()
            assertEquals(JsonPrimitive("Client handler timed out"), replies().getValue("in")["error"])
            val next = async { hub.invoke<Int>("Next") }
            runCurrent()
            socket.receive("""{"type":3,"invocationId":"1","result":0}""")
            socket.receive("""{"type":3,"invocationId":"2","result":7}""")
            assertEquals(7, next.await())
        } finally { hub.stop() }
    }

    @Test fun deadlineStopsUploadAndPreservesCallerCancellation() = runTest {
        val hub = hub(100)
        hub.start()
        try {
            var stopped = false
            assertFailsWith<InvocationTimeoutException> {
                hub.upload<Int, Unit>("Upload", flow {
                    try { awaitCancellation() } finally { stopped = true }
                })
            }
            assertTrue(stopped)
            assertFailsWith<TimeoutCancellationException> {
                withTimeout(10) { hub.invoke<Unit>("Wait") }
            }
        } finally { hub.stop() }
    }
}
