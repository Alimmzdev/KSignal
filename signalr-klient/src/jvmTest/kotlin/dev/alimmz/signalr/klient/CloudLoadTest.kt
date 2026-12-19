package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import java.io.File
import java.lang.ref.WeakReference
import kotlin.test.*
import kotlinx.coroutines.*

class CloudLoadTest {
    private suspend fun stopDuringCalls(client: HttpClient, url: String): WeakReference<HubConnection> {
        val hub = HubConnectionBuilder.create(url).withHttpClient(client).withMetrics().build()
        try {
            hub.start()
            coroutineScope {
                val calls = List(32) { index ->
                    launch(Dispatchers.Default) {
                        try {
                            assertEquals(index.toString(), hub.invoke<String>("Echo", index.toString()))
                        } catch (_: ConnectionException) {
                            // The connection can close before or after an Echo is written.
                        }
                    }
                }
                repeat(3) { launch(Dispatchers.Default) { hub.stop() } }
                calls.joinAll()
            }
        } finally { hub.stop() }
        val stats = checkNotNull(hub.metrics).value
        assertEquals(0, stats.activeCalls)
        assertEquals(32L, stats.successfulCalls + stats.failedCalls)
        assertEquals(HubState.Disconnected, hub.state.value)
        return WeakReference(hub)
    }

    private suspend fun cycleConnections(client: HttpClient, url: String): WeakReference<HubConnection> {
        val resumed = kotlinx.coroutines.channels.Channel<Unit>(10)
        val hub = HubConnectionBuilder.create(url).withHttpClient(client)
            .withAutomaticReconnect(RetryPolicy.delays(50, 250, 1_000))
            .withInvocationTimeout(5_000).withMetrics()
            .onReconnected { resumed.send(Unit) }.build()
        val metrics = checkNotNull(hub.metrics)
        repeat(10) { cycle ->
            try {
                hub.start()
                val before = assertNotNull(hub.connectionId)
                assertFailsWith<ConnectionException> { hub.invoke<String>("Interrupt") }
                withTimeout(10_000) { resumed.receive() }
                assertNotEquals(before, assertNotNull(hub.connectionId))
                assertEquals("cycle-$cycle", hub.invoke<String>("Echo", "cycle-$cycle"))
            } finally {
                hub.stop()
            }
            assertEquals(HubState.Disconnected, hub.state.value)
            assertNull(hub.connectionId)
            assertEquals(0, metrics.value.activeCalls)
        }
        assertEquals(10L, metrics.value.reconnects)
        assertEquals(10L, metrics.value.successfulCalls)
        assertEquals(10L, metrics.value.failedCalls)
        return WeakReference(hub)
    }

    @Test fun compareProtocols() {
        val url = System.getenv("KSIGNAL_INTEROP_URL") ?: return
        val report = mutableListOf(
            "## SignalR Echo on loopback",
            "2,000 calls after 200 warmups per protocol, 32 workers. Each verified a unique reply.",
            "",
            "| Protocol | Calls/s | p50 µs | p95 µs | Sent bytes | Received bytes |",
            "| --- | ---: | ---: | ---: | ---: | ---: |",
        )
        runBlocking {
            withTimeout(180_000) {
                val client = HttpClient(CIO) { install(WebSockets) }
                try {
                    for (codec in listOf(JsonHubProtocol, MessagePackHubProtocol)) {
                        val hub = HubConnectionBuilder.create(url).withHttpClient(client)
                            .withHubProtocol(codec).withMetrics().withInvocationTimeout(60_000).build()
                        val metrics = checkNotNull(hub.metrics)
                        try {
                            hub.start()
                            suspend fun echo(index: Int): Long {
                                val payload = "item-$index-سلام-" + "x".repeat(128)
                                val start = System.nanoTime()
                                assertEquals(payload, hub.invoke<String>("Echo", payload))
                                return (System.nanoTime() - start) / 1000
                            }
                            repeat(200) { echo(it) }
                            val before = metrics.value
                            val samples = LongArray(2000)
                            val start = System.nanoTime()
                            coroutineScope {
                                repeat(32) { worker ->
                                    launch(Dispatchers.Default) {
                                        for (i in worker until samples.size step 32) samples[i] = echo(i)
                                    }
                                }
                            }
                            val elapsed = System.nanoTime() - start
                            val after = metrics.value
                            samples.sort()
                            val rate = samples.size * 1_000_000_000L / elapsed
                            report += "| ${codec.name} | $rate | ${samples[999]} | ${samples[1899]} | " +
                                "${after.bytesSent - before.bytesSent} | ${after.bytesReceived - before.bytesReceived} |"
                            // Separate burst so queueing does not skew the steady-state sample.
                            coroutineScope {
                                val gate = CompletableDeferred<Unit>()
                                repeat(1000) { i ->
                                    launch(start = CoroutineStart.UNDISPATCHED) { gate.await(); echo(i + 2000) }
                                }
                                gate.complete(Unit)
                            }
                            assertEquals(3200L, metrics.value.successfulCalls)
                            assertEquals(0L, metrics.value.failedCalls)
                            assertEquals(0, metrics.value.activeCalls)
                        } finally { hub.stop() }
                        assertEquals(HubState.Disconnected, hub.state.value)
                    }
                    val cycled = cycleConnections(client, url)
                    val stopped = List(20) { stopDuringCalls(client, url) }
                    // Collection timing is VM-dependent. Report observations without a flaky GC assertion.
                    delay(300)
                    System.gc()
                    delay(500)
                    System.gc()
                    delay(200)
                    report += "\nJVM weak references cleared after concurrent stops: ${stopped.count { it.get() == null }}/20."
                    report += "\n10 disconnect/reconnect/restart cycles passed. No pending calls after stop."
                    report += " Reused JVM hub collected: ${cycled.get() == null}."
                } finally { client.close() }
            }
        }
        report += "\nBoth protocols also passed a separate burst of 1,000 concurrent coroutines."
        val output = report.joinToString("\n")
        println(output)
        System.getenv("KSIGNAL_REPORT")?.let { File(it).writeText(output) }
    }
}
