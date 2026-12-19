package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class RetryPolicyTest {
    @Test fun scheduleStopsAndReportsMostRecentFailure() = runTest {
        val first = Fake()
        val times = mutableListOf<Long>()
        val decisions = mutableListOf<RetryContext>()
        val schedule = RetryPolicy.delays(0, 25)
        val hub = HubConnection({
            times += currentTime
            if (times.size > 1) throw ConnectionStageException(ConnectionStage.Negotiation, 503)
            first
        }, RetryPolicy { decisions += it; schedule.nextDelayMs(it) },
            dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        first.receive("""{"type":7,"allowReconnect":true}""")
        advanceUntilIdle()
        assertEquals(listOf(0L, 0L, 25L), times)
        assertEquals(listOf(0, 1, 2), decisions.map { it.previousRetryCount })
        assertEquals(DisconnectCause.ServerClose, decisions.first().lastFailure.cause)
        assertEquals(503, assertIs<ConnectionStageException>(decisions.last().lastFailure.failure).statusCode)
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun capResetsAfterEachSuccessAndSharesEndpointAcrossFallbacks() = runTest {
        val first = Fake()
        val second = Fake()
        val order = listOf(HubTransport.WebSockets, HubTransport.LongPolling)
        val urls = mutableListOf<String?>()
        var calls = 0
        val hub = HubConnection({ opening ->
            urls += opening.endpoint
            opening.select(order)
            when (urls.size) {
                1 -> first
                3 -> second
                else -> throw ConnectionException()
            }
        }, RetryPolicy { 0L }.limitedTo(1), priority = order,
            endpointFactory = { "url-${++calls}" }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        first.inbound.close()
        runCurrent()
        assertEquals(HubState.Connected, hub.state.value)
        second.inbound.close()
        advanceUntilIdle()
        assertEquals(listOf<String?>("url-1", "url-2", "url-2", "url-3", "url-3"), urls)
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun invalidPolicyStopsWithoutExposingException() = runTest {
        for (policy in listOf(RetryPolicy { -1L }, RetryPolicy { error("secret") }, Backoff().limitedTo(0))) {
            val first = Fake()
            val log = mutableListOf<String>()
            var opens = 0
            val hub = HubConnection({ opens++; first }, policy,
                diagnostics = DiagnosticLogger { _, line -> log += line },
                dispatcher = StandardTestDispatcher(testScheduler))
            hub.start()
            first.inbound.close()
            advanceUntilIdle()
            assertEquals(1, opens)
            assertTrue(log.none { "secret" in it })
            assertEquals(HubState.Disconnected, hub.state.value)
        }
        assertFailsWith<IllegalArgumentException> { RetryPolicy.delays(-1) }
        assertFailsWith<IllegalArgumentException> { Backoff().limitedTo(-1) }
    }

    @Test fun stopCancelsScheduledRound() = runTest {
        val first = Fake()
        var opens = 0
        val hub = HubConnection({ opens++; first }, RetryPolicy.delays(5000),
            dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        first.inbound.close()
        runCurrent()
        assertEquals(HubState.Reconnecting, hub.state.value)
        hub.stop()
        advanceUntilIdle()
        assertEquals(1, opens)
    }

    @Test fun credentialsOnlyGoToApprovedEndpoints() {
        val base = "https://example.org/hub"
        val allowed = setOf(trustedOrigin("https://backup.example.org"))
        val backup = "https://backup.example.org/chat?room=2"
        assertEquals(backup, validateEndpoint(base, backup, allowed))
        assertEquals(base, validateEndpoint(base, base, emptySet()))
        for (bad in listOf("http://example.org/chat", "https://example.org:444/chat",
            "https://example.org.evil.org", "https://user@example.org/chat", "/chat", "$base#fragment")) {
            assertFails { validateEndpoint(base, bad, allowed) }
        }
        assertFails { validateEndpoint(base, backup, emptySet()) }
    }
}
