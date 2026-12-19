package dev.alimmz.signalr.klient

import io.ktor.http.Url
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalCoroutinesApi::class)
class FallbackTest {
    private val ws = HubTransport.WebSockets
    private val sse = HubTransport.ServerSentEvents
    private val poll = HubTransport.LongPolling
    private val order = listOf(ws, sse, poll)

    @Test fun filtersServerOffersAndHonorsClientOrder() = runTest {
        val attempt = TransportAttempt(listOf(poll, sse, ws))
        val (target, _) = negotiate(Destination(Url("https://example.org/hub"), null, SocketOptions()), attempt) {
            Json.parseToJsonElement("""{"connectionId":"id","availableTransports":[
                {"transport":"WebSockets","transferFormats":["Text"]},
                {"transport":"Unknown"},
                {"transport":"LongPolling","transferFormats":["Binary"]},
                {"transport":"ServerSentEvents","transferFormats":["Text"]}
            ]}""").jsonObject
        }
        assertEquals(sse, target.options.transport)
        assertEquals(listOf(ws), attempt.remaining)
    }

    @Test fun timeoutClosesAttemptAndReconnectRestartsPriority() = runTest {
        val stalled = Fake().apply { inbound.tryReceive() }
        val second = Fake(connectionId = "sse")
        val recovered = Fake(connectionId = "ws")
        val attempts = mutableListOf<HubTransport>()
        val hub = HubConnection({ attempt ->
            attempts.add(attempt.select(order))
            when (attempts.size) {
                1 -> stalled
                2 -> second.also { assertTrue(stalled.closed) }
                else -> recovered
            }
        }, Backoff(10, 10, 0.0), dispatcher = StandardTestDispatcher(testScheduler), priority = order)
        hub.start()
        try {
            assertEquals(sse, hub.activeTransport.value)
            assertEquals("sse", hub.connectionId)
            val failure = hub.transportFailures.value.single()
            assertEquals(ws, failure.transport)
            assertEquals(ConnectionStage.Handshake, assertIs<ConnectionTimeoutException>(failure.error).stage)
            second.receive("""{"type":7,"allowReconnect":true}""")
            runCurrent()
            assertNull(hub.activeTransport.value)
            advanceTimeBy(11)
            assertEquals(ws, hub.activeTransport.value)
            assertEquals("ws", hub.connectionId)
            assertTrue(hub.transportFailures.value.isEmpty())
            assertEquals(listOf(ws, sse, ws), attempts)
        } finally { hub.stop() }
        assertNull(hub.activeTransport.value)
    }

    @Test fun allFailedAttemptsAreReportedOnce() = runTest {
        val hub = HubConnection({ attempt ->
            attempt.select(order)
            throw ConnectionStageException(ConnectionStage.Send, 503)
        }, dispatcher = StandardTestDispatcher(testScheduler), priority = order)
        assertFailsWith<ConnectionStageException> { hub.start() }
        assertEquals(order, hub.transportFailures.value.map { it.transport })
        assertNull(hub.activeTransport.value)
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun hubRejectionDoesNotRetryOtherTransports() = runTest {
        var calls = 0
        val hub = HubConnection({ attempt ->
            calls++
            attempt.select(order)
            Fake("""{"error":"denied"}""")
        }, dispatcher = StandardTestDispatcher(testScheduler), priority = order)
        val failure = assertFailsWith<ConnectionStageException> { hub.start() }
        assertEquals("denied", failure.serverError)
        assertEquals(1, calls)
    }

    @Test fun stopDuringStartupDoesNotFallThrough() = runTest {
        var calls = 0
        val hub = HubConnection({ attempt ->
            calls++
            attempt.select(order)
            awaitCancellation()
        }, dispatcher = StandardTestDispatcher(testScheduler), priority = order)
        val start = async { assertFailsWith<ConnectionException> { hub.start() } }
        runCurrent()
        hub.stop()
        start.await()
        assertEquals(1, calls)
        assertTrue(hub.transportFailures.value.isEmpty())
    }
}
