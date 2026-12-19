package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class InteropTest {
    @Test fun aspNetCore() {
        val url = System.getenv("KSIGNAL_INTEROP_URL") ?: return
        runBlocking {
            withTimeout(60_000) {
                val client = HttpClient(CIO) { install(WebSockets) }
                try {
                    var address = url
                    val recovered = CompletableDeferred<Unit>()
                    val failover = HubConnectionBuilder.create(url).withHttpClient(client)
                        .withUrlFactory { address }
                        .withAutomaticReconnect(maxAttempts = 1) { 0L }
                        .onReconnecting { address = url.removeSuffix("/hub") + "/backup" }
                        .onReconnected { recovered.complete(Unit) }
                        .build()
                    try {
                        failover.start()
                        assertEquals("/hub", failover.invoke<String>("Endpoint"))
                        failover.send("Interrupt")
                        withTimeout(10_000) { recovered.await() }
                        assertEquals("/backup", failover.invoke<String>("Endpoint"))
                    } finally { failover.stop() }

                    for (binary in listOf(true, false)) {
                        var credentials = 0
                        val hub = HubConnectionBuilder.create(url).withHttpClient(client)
                            .withAccessTokenFactory {
                                // Let the server finish Interrupt while the socket is down.
                                if (++credentials > 1) delay(350)
                                null
                            }
                            .withStatefulReconnect()
                            .withMetrics()
                            .apply { if (binary) withMessagePack() }.build()
                        try {
                            hub.start()
                            val id = assertNotNull(hub.connectionId)
                            val events = async(start = CoroutineStart.UNDISPATCHED) {
                                hub.on<Int>("Number").take(2).toList()
                            }
                            assertEquals(id, hub.invoke<String>("Interrupt"))
                            assertEquals(listOf(1, 2), events.await())
                            assertEquals(2, credentials)
                            assertEquals(1L, checkNotNull(hub.metrics).value.statefulResumes)
                            assertEquals(1L, checkNotNull(hub.metrics).value.reconnects)
                            assertEquals(id, hub.connectionId)
                            assertEquals("ok", hub.invoke<String>("Echo", "ok"))
                        } finally { hub.stop() }
                    }
                    for (transport in listOf(HubTransport.WebSockets, HubTransport.LongPolling)) {
                        for (binary in listOf(true, false)) {
                            val hub = HubConnectionBuilder.create(url)
                                .withHttpClient(client)
                                .withTransport(transport)
                                .apply { if (binary) withMessagePack() }
                                .build()
                            try {
                                hub.start()
                                assertEquals("سلام", hub.invoke<String>("Echo", "سلام"))
                                val combined = hub.upload<String>(
                                    "Combine", hubInput(flowOf(1, 2)), hubInput(flowOf("a", "b")),
                                    args = listOf(hubArg("sum:")),
                                )
                                assertEquals("sum:ab3", combined)
                                // The second input item cannot be sent until the first output arrives.
                                val received = CompletableDeferred<Unit>()
                                val numbers = flow {
                                    emit(1)
                                    received.await()
                                    emit(2)
                                }
                                val pairs = withTimeout(10_000) {
                                    hub.duplex<String>("Pair", hubInput(numbers), hubInput(flowOf("a", "b")))
                                        .onEach { received.complete(Unit) }.toList()
                                }
                                assertEquals(listOf("a1", "b2"), pairs)
                                if (!binary) continue
                                val bytes = ByteArray(1024) { it.toByte() }
                                assertContentEquals(bytes, hub.invoke<ByteArray>("EchoBytes", bytes))
                                val event = async(start = CoroutineStart.UNDISPATCHED) {
                                    hub.on<ByteArray>("Bytes").first()
                                }
                                hub.invoke<Unit>("Notify", bytes)
                                assertContentEquals(bytes, event.await())
                                for (seconds in listOf(42L, 1_700_000_000L, -1L)) {
                                    val date = MessagePackTimestamp(seconds, if (seconds == 42L) 0 else 123456700)
                                    assertEquals(date, hub.invoke<MessagePackTimestamp>("EchoTime", date))
                                }
                            } finally {
                                hub.stop()
                            }
                        }
                    }
                } finally {
                    client.close()
                }
            }
        }
    }
}
