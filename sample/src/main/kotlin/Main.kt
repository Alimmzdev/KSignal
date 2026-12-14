import io.github.alimmzdev.ksignal.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class UnitLocationChangedMessage(val unitId: String, val latitude: Double, val longitude: Double)

fun main() = runBlocking<Unit> {
    val url = requireNotNull(System.getenv("HUB_URL"))
    val args = listOf(JsonPrimitive(requireNotNull(System.getenv("UNIT_ID"))))
    val client = HttpClient(CIO) { install(WebSockets) }
    val hub = HubConnectionBuilder.create(url)
        .withHttpClient(client)
        .skipNegotiation(System.getenv("NEGOTIATE") != "true")
        .withAccessTokenFactory { System.getenv("HUB_TOKEN") }
        .withAutomaticReconnect()
        .onReconnected { invoke<Unit>("SubscribeDevice", args) }
        .build()
    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
        hub.on<UnitLocationChangedMessage>("UnitLocationChanged").collect {
            println("Location update received")
        }
    }
    try {
        hub.start()
        hub.invoke<Unit>("SubscribeDevice", args)
        println("Subscribed")
        hub.state.first { it == HubState.Disconnected }
    } finally {
        collector.cancel()
        hub.stop()
        client.close()
    }
}
