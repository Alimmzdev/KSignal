import dev.alimmz.signalr.klient.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable

@Serializable
data class ChatMessage(val sender: String, val text: String)

fun main() = runBlocking<Unit> {
    val url = requireNotNull(System.getenv("HUB_URL"))
    val room = System.getenv("CHAT_ROOM") ?: "general"
    val client = HttpClient(CIO) { install(WebSockets) }
    if (System.getenv("EXTENSIONS_DEMO") == "true") {
        val demo = HubConnectionBuilder.create(url)
            .withHttpClient(client)
            .withHubProtocol(MeasuredJson)
            .withTransport(SampleSocket)
            .withAccessTokenFactory { System.getenv("HUB_TOKEN") }
            .build()
        try {
            demo.start()
            check(demo.activeTransport.value == HubTransport.Custom)
            println(demo.invoke<String>("Echo", "Hello from a custom transport"))
        } finally {
            demo.stop()
            client.close()
        }
        return@runBlocking
    }
    val hub = HubConnectionBuilder.create(url)
        .withHttpClient(client)
        .withMetrics(System.getenv("METRICS") == "true")
        .apply { if (System.getenv("MESSAGE_PACK") == "true") withMessagePack() }
        .withTransport(when {
            System.getenv("SSE") == "true" -> HubTransport.ServerSentEvents
            System.getenv("LONG_POLLING") == "true" -> HubTransport.LongPolling
            else -> HubTransport.WebSockets
        })
        .apply { if (System.getenv("AUTO_FALLBACK") == "true") withAutomaticTransportFallback() }
        .skipNegotiation(System.getenv("SKIP_NEGOTIATION") == "true")
        .withAccessTokenFactory { System.getenv("HUB_TOKEN") }
        .withAutomaticReconnect()
        .onReconnecting { println("Reconnecting after ${it.cause}") }
        .onClosed { println("Closed: ${it.cause}") }
        .onReconnected { invoke<Unit>("JoinRoom", room) }
        .build()
    hub.onResult<String, Boolean>("CanJoin") { name -> name.isNotBlank() }
    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
        hub.on<ChatMessage>("MessageReceived").collect {
            println("${it.sender}: ${it.text}")
        }
    }
    try {
        hub.start()
        println("Transport: ${hub.activeTransport.value}")
        hub.invoke<Unit>("JoinRoom", room)
        println("Joined room")
        hub.metrics?.let { println(it.value) }
        if (System.getenv("STREAM_DEMO") == "true") {
            hub.stream<Int>("Counter", 100).take(3).collect { println("Counter: $it") }
        }
        if (System.getenv("UPLOAD_DEMO") == "true") {
            val sum = hub.upload<Int, Int>("Sum", flowOf(1, 2, 3))
            println("Sum: $sum")
        }
        if (System.getenv("DUPLEX_DEMO") == "true") {
            val numbers = hubInput(flowOf(1, 2))
            val words = hubInput(flowOf("a", "b"))
            val combined = hub.upload<String>("Combine", numbers, words, args = listOf(hubArg("sum:")))
            println("Combined: $combined")
            hub.duplex<String>("Pair", numbers, words).collect { println("Pair: $it") }
        }
        if (System.getenv("CLIENT_RESULTS_DEMO") == "true") {
            val accepted = withTimeout(10000) { hub.invoke<Boolean>("CheckRoom", room) }
            println("Client result: $accepted")
        }
        hub.state.first { it == HubState.Disconnected }
    } finally {
        collector.cancel()
        hub.stop()
        client.close()
    }
}
