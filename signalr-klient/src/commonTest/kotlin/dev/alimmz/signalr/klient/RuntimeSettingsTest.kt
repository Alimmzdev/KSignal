package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeSettingsTest {
    @Test fun liveTimingReschedulesPingAndAppliesTimeoutToNextRead() = runTest {
        val socket = Fake()
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        assertFailsWith<IllegalArgumentException> { hub.updateKeepAlive(10, 10) }
        assertFailsWith<IllegalArgumentException> { hub.updateRequestTimeout(0) }
        hub.updateKeepAlive(10, 35)
        socket.receive(PING)
        advanceTimeBy(31)
        assertEquals(3, socket.sent.count { it == PING + RS })
        assertEquals(HubState.Connected, hub.state.value)
        advanceTimeBy(5)
        assertEquals(HubState.Disconnected, hub.state.value)
        hub.stop()
    }

    @Test fun overrideAtReconnectAndRestoreFactory() = runTest {
        val origin = "https://example.org"
        val first = Fake()
        val endpoints = mutableListOf<String?>()
        val hub = HubConnection({
            endpoints += it.endpoint
            if (endpoints.size == 1) first else Fake()
        }, retry = RetryPolicy.flutterDefault(), dispatcher = StandardTestDispatcher(testScheduler),
            hooks = Lifecycle().apply { reconnecting += { setBaseUrl("$origin/backup") } },
            baseUrl = "$origin/hub", endpointFactory = { "$origin/dynamic" })
        assertFailsWith<IllegalArgumentException> { hub.setBaseUrl("https://other.example/hub") }
        hub.start()
        assertFailsWith<IllegalStateException> { hub.setBaseUrl("$origin/busy") }
        first.inbound.close()
        runCurrent()
        assertEquals(HubState.Connected, hub.state.value)
        hub.stop()
        hub.setBaseUrl(null)
        hub.start()
        hub.stop()
        assertEquals(listOf<String?>("$origin/dynamic", "$origin/backup", "$origin/dynamic"), endpoints)
    }

    @Test fun flutterScheduleStopsAfterFourAttempts() = runTest {
        val times = mutableListOf<Long>()
        val first = Fake()
        val hub = HubConnection({
            times += currentTime
            if (times.size == 1) first else throw ConnectionException()
        }, retry = RetryPolicy.flutterDefault(), dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        first.inbound.close()
        advanceUntilIdle()
        assertEquals(listOf(0L, 0L, 2000L, 12000L, 42000L), times)
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun deadlineDistinguishesCallerCancellation() = runTest {
        val deadline = RequestDeadline(50)
        val stage = ConnectionStage.Send
        val error = assertFailsWith<ConnectionTimeoutException> {
            deadline.run(stage) { delay(100) }
        }
        assertEquals(stage, error.stage)
        assertFailsWith<TimeoutCancellationException> {
            withTimeout(10) { deadline.run(stage) { delay(100) } }
        }
        deadline.timeout.value = null
        deadline.run(stage) { delay(100) }
        assertEquals(160L, currentTime)
    }

    @Test fun redirectNeverReactivatesTheApplicationFactory() = runTest {
        val origin = trustedOrigin("https://example.org")
        val service = trustedOrigin("https://service.example")
        val target = Destination(origin, "old", SocketOptions(
            trustedOrigins = setOf(service, origin), tokenFactory = { "new" },
        ))
        assertEquals("new", target.freshToken())
        assertEquals("old", target.redirect("https://example.org/path", "old").freshToken())
        val external = target.redirect("https://service.example/path", null)
        assertNull(external.freshToken())
        assertNull(external.redirect("https://example.org/back", null).freshToken())
    }
}
