import io.github.alimmzdev.ksignal.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class ChatMessage(val sender: String, val text: String)

fun main() = runBlocking<Unit> {
    val url = requireNotNull(System.getenv("HUB_URL"))
    val args = listOf(JsonPrimitive(System.getenv("CHAT_ROOM") ?: "general"))
    val client = HttpClient(CIO) { install(WebSockets) }
    val hub = HubConnectionBuilder.create(url)
        .withHttpClient(client)
        .skipNegotiation(System.getenv("SKIP_NEGOTIATION") == "true")
        .withAccessTokenFactory { System.getenv("HUB_TOKEN") }
        .withAutomaticReconnect()
        .onReconnected { invoke<Unit>("JoinRoom", args) }
        .build()
    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
        hub.on<ChatMessage>("MessageReceived").collect {
            println("${it.sender}: ${it.text}")
        }
    }
    try {
        hub.start()
        hub.invoke<Unit>("JoinRoom", args)
        println("Joined room")
        hub.state.first { it == HubState.Disconnected }
    } finally {
        collector.cancel()
        hub.stop()
        client.close()
    }
}
