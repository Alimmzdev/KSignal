import dev.alimmz.signalr.klient.*
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.*
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject

// Keep the server's standard JSON wire format and observe message sizes locally.
object MeasuredJson : HubProtocol by JsonHubProtocol {
    override fun encode(message: JsonObject): ByteArray =
        JsonHubProtocol.encode(message).also { println("Sent ${it.size} bytes") }
}

object SampleSocket : Transport {
    override suspend fun connect(context: TransportContext): TransportSession {
        val socket = context.client.webSocketSession { context.configureWebSocket(this) }
        return object : TransportSession {
            override suspend fun send(text: String) = socket.send(Frame.Text(text))
            override suspend fun read() = (socket.incoming.receive() as Frame.Text).readText()
            override suspend fun sendBinary(bytes: ByteArray) = socket.send(Frame.Binary(true, bytes))
            override suspend fun readBytes() = socket.incoming.receive().data
            override fun shutdown() = socket.cancel()
        }
    }
}
