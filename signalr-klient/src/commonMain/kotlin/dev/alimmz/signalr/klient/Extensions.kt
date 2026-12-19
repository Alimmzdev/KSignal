package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.serialization.json.*

public enum class TransferFormat { Text, Binary }

/** A decoder belongs to one connection. Buffer partial frames and return complete messages in order. */
public fun interface HubDecoder {
    public fun feed(chunk: ByteArray): List<JsonObject>
}

/** Stateless encoder and decoder factory. Text is UTF-8. Include framing in each encoded message. */
public interface HubProtocol {
    public val name: String
    public val version: Int get() = 1
    public val transferFormat: TransferFormat
    public fun encode(message: JsonObject): ByteArray
    public fun newDecoder(): HubDecoder
}

public object JsonHubProtocol : HubProtocol {
    override val name: String = "json"
    override val transferFormat: TransferFormat = TransferFormat.Text
    override fun encode(message: JsonObject): ByteArray = (message.toString() + RS).encodeToByteArray()
    override fun newDecoder(): HubDecoder {
        val framer = Framer()
        return HubDecoder { bytes ->
            framer.feed(bytes.decodeToString(throwOnInvalidSequence = true)).map {
                Json.parseToJsonElement(it).jsonObject
            }
        }
    }
}

public object MessagePackHubProtocol : HubProtocol {
    override val name: String = "messagepack"
    override val transferFormat: TransferFormat = TransferFormat.Binary
    override fun encode(message: JsonObject): ByteArray = encodeHubMessage(message)
    override fun newDecoder(): HubDecoder {
        val reader = HubReader(true, handshake = false)
        return HubDecoder(reader::feed)
    }
}

/** Return a fresh session per attempt. Clean up any partial resources if connect throws. */
public fun interface Transport {
    /** Server-advertised transport name. Only WebSockets can skip negotiation. */
    public val name: String get() = "WebSockets"
    public suspend fun connect(context: TransportContext): TransportSession
}

/** Sensitive connection details. Never log the URL, headers or access token. */
public class TransportContext internal constructor(
    public val client: HttpClient,
    public val url: Url,
    public val connectionId: String?,
    public val accessToken: String?,
    public val transferFormat: TransferFormat,
    public val webSocketHeaders: Map<String, String>,
    public val authentication: WebSocketAuthentication,
)

/** Apply the negotiated endpoint, headers and authentication to a Ktor WebSocket request. */
public fun TransportContext.configureWebSocket(request: io.ktor.client.request.HttpRequestBuilder) {
    val endpoint = io.ktor.http.URLBuilder(url)
    endpoint.protocol = if (url.protocol == io.ktor.http.URLProtocol.HTTPS)
        io.ktor.http.URLProtocol.WSS else io.ktor.http.URLProtocol.WS
    request.configureSocket(endpoint.build(), SocketOptions(
        webSocketHeaders = webSocketHeaders, authentication = authentication,
    ), accessToken)
}
