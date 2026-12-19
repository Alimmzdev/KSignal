package dev.alimmz.demo

import dev.alimmz.signalr.klient.*
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** The same real-time test runs on Android and in Chrome, without a mock transport. */
suspend fun probe(client: HttpClient) = withTimeout(45_000) {
    val changes = Channel<HubState>(Channel.UNLIMITED)
    val hub = HubConnectionBuilder.create("http://127.0.0.1:39518/hub")
        .withHttpClient(client).skipNegotiation().withMetrics()
        .withKeepAlive(1_000, 8_000).withInvocationTimeout(5_000)
        .withAutomaticReconnect(RetryPolicy.delays(150, 500, 1500))
        .onReconnecting { changes.send(state.value) }
        .onReconnected { changes.send(state.value) }.build()
    try {
        hub.start()
        repeat(3) { round ->
            val text = "hello-$round-سلام"
            check(hub.invoke<String>("Echo", text) == text)
            hub.send("Interrupt")
            check(changes.receive() == HubState.Reconnecting)
            check(changes.receive() == HubState.Connected)
            check(hub.invoke<String>("Echo", text) == text)
        }
        check(hub.metrics!!.value.reconnects == 3L)
    } finally {
        hub.stop()
        client.close()
    }
    check(hub.state.value == HubState.Disconnected)
    check(hub.metrics!!.value.activeCalls == 0)
}
