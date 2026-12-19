package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

class StatefulSessionTest {
    private fun control(type: Int, id: Long) = buildJsonObject {
        put("type", type)
        put("sequenceId", id)
    }

    @Test fun replayOnlyUnacknowledgedCallsInOrder() = runTest {
        val replacement = Fake()
        val session = StatefulSession(Fake(), false, 1000) { replacement }
        session.write(invocation("one", emptyList(), null))
        session.write(pingMessage)
        val two = invocation("two", emptyList(), "2")
        val three = cancelInvocation("2")
        session.write(two)
        session.write(three)
        assertFalse(session.accept(control(8, 1)))
        session.recover()
        assertEquals(listOf(control(9, 2), two, three).map { it.toString() + RS }, replacement.sent)
        assertFails { session.accept(control(8, 4)) }
        session.close()
        assertTrue(replacement.closed)
    }

    @Test fun rejectGapsAndIgnoreDuplicates() = runTest {
        val first = Fake()
        val session = StatefulSession(first, false, 1000) { error("unexpected reconnect") }
        val event = invocation("event", emptyList(), null)
        assertTrue(session.accept(event))
        assertTrue(session.accept(pingMessage))
        assertFails { session.accept(control(9, 3)) }
        assertFalse(session.accept(control(9, 1)))
        assertFalse(session.accept(event))
        assertEquals(control(8, 1).toString() + RS, first.sent.single())
        assertTrue(session.accept(event))
    }

    @Test fun fullBufferRejectsBeforeSendingAndAckFreesSpace() = runTest {
        val first = Fake()
        val msg = invocation("سلام", emptyList(), "1")
        val session = StatefulSession(first, false, (msg.toString() + RS).encodeToByteArray().size) { Fake() }
        session.write(msg)
        assertFailsWith<ReplayBufferFullException> { session.write(msg) }
        assertEquals(1, first.sent.size)
        session.accept(control(8, 1))
        session.write(msg)
        assertEquals(2, first.sent.size)
    }

    @Test fun binaryControls() {
        for (type in 8..9) {
            val msg = control(type, 42)
            val bytes = encodeHubMessage(msg)
            assertContentEquals(byteArrayOf(3, -110, type.toByte(), 42), bytes)
            assertEquals(msg, HubReader(true, handshake = false).feed(bytes).single())
        }
    }

    @Test fun stopCancelsResume() = runTest {
        val first = Fake()
        val started = CompletableDeferred<Unit>()
        val session = StatefulSession(first, false, 1000) {
            started.complete(Unit)
            awaitCancellation()
        }
        val hub = HubConnection({ session }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        first.inbound.close()
        started.await()
        assertEquals(HubState.Reconnecting, hub.state.value)
        hub.stop()
        assertEquals(HubState.Disconnected, hub.state.value)
    }

    @Test fun failedResumeFallsBackWithoutReplayingIntoNewSession() = runTest {
        val first = Fake()
        val session = StatefulSession(first, false, 1000) { throw ConnectionException() }
        val fresh = Fake(connectionId = "fresh")
        var opens = 0
        val hub = HubConnection({ if (++opens == 1) session else fresh },
            retry = Backoff(10, 10, 0.0), dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        hub.send("once")
        first.inbound.close()
        withTimeout(1000) { while (hub.connectionId != "fresh") delay(1) }
        assertEquals(listOf(HANDSHAKE + RS), fresh.sent)
        hub.stop()
    }
}
