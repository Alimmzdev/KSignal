package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalCoroutinesApi::class)
class MessageLoggingTest {
    @Test fun toggleWithoutRestartAndKeepWireDataIntact() = runTest {
        val socket = Fake()
        val entries = mutableListOf<String>()
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler),
            diagnostics = DiagnosticLogger { level, message -> entries.add("$level $message") })
        hub.start()
        try {
            assertFalse(hub.logMessageContent)
            hub.send("Hidden")
            socket.receive("""{"type":1,"target":"Hidden","arguments":[]}""")
            runCurrent()
            hub.logMessageContent = true
            val body = Json.parseToJsonElement("""{"text":"hello","nested":[{"access_token":"private"}]}""")
            hub.send("Post", listOf(body))
            assertTrue("private" in socket.sent.last())
            socket.receive("""{"type":1,"target":"Event","headers":{"x":"private"},"arguments":["ok"]}""")
            socket.receive("""{"type":3,"invocationId":"9","error":"private"}""")
            socket.receive(PING)
            runCurrent()
            hub.logMessageContent = false
            hub.send("HiddenAgain")
            socket.receive("""{"type":2,"invocationId":"1","item":"HiddenAgain"}""")
            runCurrent()
            val content = entries.filter { "hub message" in it }
            assertEquals(3, content.size)
            assertTrue(content[0].startsWith("Debug Sent") && "hello" in content[0] && "[redacted]" in content[0])
            assertTrue(content[1].startsWith("Debug Received") && "Event" in content[1])
            assertTrue("[redacted]" in content[2])
            assertTrue(entries.none { "private" in it || "Hidden" in it })
        } finally { hub.stop() }
    }

    @Test fun loggerFailureDoesNotInterruptStatefulCalls() = runTest {
        val first = Fake()
        val session = StatefulSession(first, false, 1000) { Fake() }
        var logged = 0
        val hub = HubConnection({ session }, dispatcher = StandardTestDispatcher(testScheduler),
            logMessageContent = true, diagnostics = DiagnosticLogger { _, message ->
                if ("hub message" in message) { logged++; error("broken logger") }
            })
        hub.start()
        try {
            val reply = async { hub.invoke<Int>("Count") }
            runCurrent()
            first.receive("""{"type":3,"invocationId":"1","result":42}""")
            assertEquals(42, reply.await())
            assertEquals(2, logged)
        } finally { hub.stop() }
    }
}
