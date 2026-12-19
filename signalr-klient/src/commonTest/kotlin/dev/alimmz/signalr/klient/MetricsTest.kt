package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class MetricsTest {
    @Test fun fragmentedUtf8AndBatchedReplies() = runTest {
        val socket = Fake()
        val hub = HubConnection({ socket }, metricsEnabled = true, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        try {
            val value = "سلام🎉"
            val result = async { hub.invoke<String>("Echo", value) }
            runCurrent()
            val response = """{"type":3,"invocationId":"1","result":"$value"}""" + RS + PING + RS
            socket.inbound.send(response.take(7))
            socket.inbound.send(response.drop(7))
            assertEquals(value, result.await())
            val m = checkNotNull(hub.metrics).value
            assertEquals(socket.sent.sumOf { it.encodeToByteArray().size.toLong() }, m.bytesSent)
            assertEquals(("{}$RS" + response).encodeToByteArray().size.toLong(), m.bytesReceived)
            assertEquals(2L, m.messagesSent)
            assertEquals(3L, m.messagesReceived)
            assertEquals(1L, m.successfulCalls)
            assertNotNull(m.lastCallDurationUs)
            assertFalse(m.toString().contains(value))
        } finally { hub.stop() }
    }

    @Test fun cancellationTimeoutAndErrorAreDistinct() = runTest {
        val socket = Fake()
        val logs = mutableListOf<String>()
        val hub = HubConnection({ socket }, invocationTimeoutMs = 50, metricsEnabled = true,
            dispatcher = StandardTestDispatcher(testScheduler),
            diagnostics = DiagnosticLogger { _, message -> logs.add(message) })
        hub.start()
        try {
            assertFailsWith<InvocationTimeoutException> { hub.invoke<Unit>("secret") }
            val pending = launch { hub.invoke<Unit>("secret") }
            runCurrent()
            pending.cancelAndJoin()
            val failure = async { assertFailsWith<CompletionException> { hub.invoke<Unit>("secret") } }
            runCurrent()
            socket.receive("""{"type":3,"invocationId":"3","error":"secret"}""")
            failure.await()
            val m = checkNotNull(hub.metrics).value
            assertEquals(2L, m.failedCalls)
            assertEquals(1L, m.timedOutCalls)
            assertEquals(1L, m.cancelledCalls)
            assertEquals(0, m.activeCalls)
            assertTrue(logs.none { "secret" in it })
        } finally { hub.stop() }
    }

    @Test fun repeatedDropsReleaseSessionsAndWaiters() = runTest {
        val sockets = mutableListOf<Fake>()
        val hub = HubConnection({ Fake().also { sockets.add(it) } }, retry = RetryPolicy.delays(0),
            metricsEnabled = true, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        repeat(50) {
            val socket = sockets.last()
            val waiting = List(20) { async { assertFailsWith<ConnectionException> { hub.invoke<Unit>("Wait") } } }
            runCurrent()
            assertEquals(20, hub.metrics!!.value.activeCalls)
            socket.inbound.close()
            waiting.awaitAll()
            runCurrent()
            assertTrue(socket.closed)
            assertEquals(0, checkNotNull(hub.metrics).value.activeCalls)
        }
        List(10) { async { hub.stop() } }.awaitAll()
        assertTrue(sockets.all { it.closed })
        val m = hub.metrics!!.value
        assertEquals(50L, m.reconnectAttempts)
        assertEquals(50L, m.reconnects)
        assertEquals(1000L, m.failedCalls)
        assertEquals(ConnectionStage.Receive, m.lastFailureStage)
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun failureMetadataExcludesServerText() = runTest {
        assertNull(HubConnection({ Fake() }).metrics)
        val hub = HubConnection({ throw ConnectionStageException(ConnectionStage.Negotiation, 403, "secret") },
            dispatcher = StandardTestDispatcher(testScheduler), metricsEnabled = true)
        assertFailsWith<ConnectionStageException> { hub.start() }
        val m = hub.metrics!!.value
        assertEquals(403, m.lastHttpStatus)
        assertEquals(ConnectionStage.Negotiation, m.lastFailureStage)
        assertFalse("secret" in m.toString())
    }

    @Test fun fastPathPreservesFramingLimit() {
        val framer = Framer()
        val full = "a".repeat(1_048_576)
        assertEquals(listOf(full, "", "x"), framer.feed(full + RS + RS + "x" + RS))
        assertFails { framer.feed(full + "x" + RS) }
        framer.feed(full)
        assertFails { framer.feed("x") }
    }
}
