package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.*

class FlutterComparisonTest {
    @Test fun writeTraceForFlutter() {
        val url = System.getenv("KSIGNAL_INTEROP_URL") ?: return
        val trace = mutableListOf<String>()
        val policy = RetryPolicy.flutterDefault()
        val loss = DisconnectInfo(DisconnectCause.ConnectionLost, null)
        for (i in 0..4) trace += "retry ${policy.nextDelayMs(RetryContext(i, 0, loss))}"

        runBlocking {
            withTimeout(30_000) {
                HttpClient(CIO) { install(WebSockets) }.use { client ->
                    for (transport in listOf(HubTransport.WebSockets, HubTransport.LongPolling)) {
                        val reads = AtomicInteger()
                        val hub = HubConnectionBuilder.create(url).withHttpClient(client)
                            .withTransport(transport).withRequestTimeout(10_000)
                            .withAccessTokenFactory { "test-${reads.incrementAndGet()}" }.build()
                        hub.setBaseUrl(url.removeSuffix("/hub") + "/backup")
                        hub.updateKeepAlive(5_000, 20_000)
                        try {
                            hub.start()
                            trace += "$transport ${hub.state.value}"
                            val endpoint = hub.invoke<String>("Endpoint")
                            assertEquals("/backup", endpoint)
                            trace += endpoint
                            val before = reads.get()
                            val echo = hub.invoke<String>("Echo", "sample")
                            assertEquals("sample", echo)
                            trace += echo
                            val refreshed = reads.get() > before
                            assertEquals(transport == HubTransport.LongPolling, refreshed)
                            trace += "refreshed $refreshed"
                        } finally {
                            hub.stop()
                        }
                        trace += hub.state.value.name
                    }
                }
            }
        }
        System.getenv("KSIGNAL_TRACE")?.let { File(it).writeText(trace.joinToString("\n")) }
    }
}
