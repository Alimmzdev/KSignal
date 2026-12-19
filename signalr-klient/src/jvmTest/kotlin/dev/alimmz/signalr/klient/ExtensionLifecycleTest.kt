package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

class ExtensionLifecycleTest {
    @Test fun stalledCustomCloseFallsBackToShutdown() = kotlinx.coroutines.test.runTest {
        val client = HttpClient(CIO)
        try {
            val fake = Fake()
            val transport = Transport {
                object : TransportSession by fake {
                    override suspend fun close(): Unit = awaitCancellation()
                }
            }
            val session = openTransport(client, "https://example.org/hub", true, null,
                SocketOptions(transport = HubTransport.Custom, custom = transport), DiagnosticLogger { _, _ -> })
            session.start(this)
            session.close()
            assertTrue(fake.closed)
        } finally {
            client.close()
        }
    }

    @Test fun reconnectCreatesFreshSessionAndDecoder() = runBlocking {
        val client = HttpClient(CIO)
        val ready = CompletableDeferred<Unit>()
        var starts = 0
        var tokens = 0
        var decoders = 0
        var stopped = 0
        val protocol = object : HubProtocol by JsonHubProtocol {
            override fun newDecoder(): HubDecoder {
                decoders++
                return JsonHubProtocol.newDecoder()
            }
        }
        val transport = Transport { context ->
            assertSame(client, context.client)
            assertEquals("credential-${++starts}", context.accessToken)
            assertEquals(TransferFormat.Text, context.transferFormat)
            assertEquals(starts - 1, stopped)
            object : TransportSession {
                val input = Channel<String>(Channel.UNLIMITED)
                override suspend fun start(scope: CoroutineScope) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { stopped++ }
                    }
                }
                override suspend fun send(text: String) {
                    assertEquals(HANDSHAKE + RS, text)
                    input.send("{}$RS")
                    if (starts == 1) {
                        input.send("partial")
                        input.close()
                    }
                }
                override suspend fun read() = input.receive()
                override fun shutdown() { input.close() }
            }
        }
        val hub = HubConnectionBuilder.create("https://example.org/hub")
            .withHttpClient(client)
            .withHubProtocol(protocol)
            .withTransport(transport)
            .skipNegotiation()
            .withAccessTokenFactory { "credential-${++tokens}" }
            .withAutomaticReconnect(RetryPolicy.delays(0))
            .onReconnected { ready.complete(Unit) }
            .build()
        try {
            hub.start()
            withTimeout(5000) { ready.await() }
            assertEquals(HubTransport.Custom, hub.activeTransport.value)
            assertEquals(2, decoders)
            assertEquals(2, starts)
        } finally {
            hub.stop()
            client.close()
        }
        assertEquals(2, stopped)
    }

    @Test fun incompatibleConfigurationsFailAtBuild() {
        val client = HttpClient(CIO)
        try {
            fun builder() = HubConnectionBuilder.create("https://example.org/hub").withHttpClient(client)
            val factory = Transport { Fake() }
            assertFailsWith<IllegalArgumentException> { builder().withTransport(HubTransport.Custom) }
            assertFailsWith<IllegalArgumentException> { builder().withTransport(factory).withStatefulReconnect().build() }
            assertFailsWith<IllegalArgumentException> { builder().withTransport(factory).withAutomaticTransportFallback() }
            assertFailsWith<IllegalArgumentException> {
                builder().withHubProtocol(object : HubProtocol by JsonHubProtocol {})
                    .withStatefulReconnect().build()
            }
        } finally { client.close() }
    }
}
