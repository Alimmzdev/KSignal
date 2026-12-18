package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.serialization.json.*

enum class TransferFormat { Text, Binary }

/** A decoder belongs to one connection. Buffer partial frames and return complete messages in order. */
fun interface HubDecoder {
    fun feed(chunk: ByteArray): List<JsonObject>
}

/** Stateless encoder and decoder factory. Text is UTF-8. Include framing in each encoded message. */
interface HubProtocol {
    val name: String
    val version: Int get() = 1
    val transferFormat: TransferFormat
    fun encode(message: JsonObject): ByteArray
    fun newDecoder(): HubDecoder
}

object JsonHubProtocol : HubProtocol {
    override val name = "json"
    override val transferFormat = TransferFormat.Text
    override fun encode(message: JsonObject) = (message.toString() + RS).encodeToByteArray()
    override fun newDecoder(): HubDecoder {
        val framer = Framer()
        return HubDecoder { bytes ->
            framer.feed(bytes.decodeToString(throwOnInvalidSequence = true)).map {
                Json.parseToJsonElement(it).jsonObject
            }
        }
    }
}

object MessagePackHubProtocol : HubProtocol {
    override val name = "messagepack"
    override val transferFormat = TransferFormat.Binary
    override fun encode(message: JsonObject) = encodeHubMessage(message)
    override fun newDecoder(): HubDecoder {
        val reader = HubReader(true, handshake = false)
        return HubDecoder(reader::feed)
    }
}

/** Return a fresh session per attempt. Clean up any partial resources if connect throws. */
fun interface Transport {
    /** Server-advertised transport name. Only WebSockets can skip negotiation. */
    val name: String get() = "WebSockets"
    suspend fun connect(context: TransportContext): TransportSession
}

/** Sensitive connection details. Never log the URL, headers or access token. */
class TransportContext internal constructor(
    val client: HttpClient,
    val url: Url,
    val connectionId: String?,
    val accessToken: String?,
    val transferFormat: TransferFormat,
    val webSocketHeaders: Map<String, String>,
    val authentication: WebSocketAuthentication,
)

/** Apply the negotiated endpoint, headers and authentication to a Ktor WebSocket request. */
fun TransportContext.configureWebSocket(request: io.ktor.client.request.HttpRequestBuilder) {
    val endpoint = io.ktor.http.URLBuilder(url)
    endpoint.protocol = if (url.protocol == io.ktor.http.URLProtocol.HTTPS)
        io.ktor.http.URLProtocol.WSS else io.ktor.http.URLProtocol.WS
    request.configureSocket(endpoint.build(), SocketOptions(
        webSocketHeaders = webSocketHeaders, authentication = authentication,
    ), accessToken)
}
