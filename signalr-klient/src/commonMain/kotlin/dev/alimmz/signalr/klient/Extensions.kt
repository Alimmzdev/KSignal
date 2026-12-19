package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.serialization.json.*

/** Wire representation required by a hub protocol. */
public enum class TransferFormat { Text, Binary }

/** A decoder belongs to one connection. Buffer partial frames and return complete messages in order. */
public fun interface HubDecoder {
    /** Consumes the next chunk and returns complete messages in wire order. */
    public fun feed(chunk: ByteArray): List<JsonObject>
}

/** Stateless encoder and decoder factory. Text is UTF-8. Include framing in each encoded message. */
public interface HubProtocol {
    /** Protocol name sent in the SignalR handshake. */
    public val name: String
    /** Wire protocol version requested during the handshake. */
    public val version: Int get() = 1
    /** Representation the transport must support. */
    public val transferFormat: TransferFormat
    /** Encodes one complete framed hub message. */
    public fun encode(message: JsonObject): ByteArray
    /** Creates a decoder with empty state for a new session. */
    public fun newDecoder(): HubDecoder
}

/** Default UTF-8 JSON protocol with record separator framing. */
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

/** Length-prefixed binary SignalR MessagePack protocol. */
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
    /** Opens a session for this attempt before the hub handshake. */
    public suspend fun connect(context: TransportContext): TransportSession
}

/** Sensitive connection details. Never log the URL, headers or access token. */
public class TransportContext internal constructor(
    /** Caller-owned HTTP client shared across attempts. */
    public val client: HttpClient,
    /** Resolved endpoint for this attempt. May contain secrets. */
    public val url: Url,
    /** Server connection identifier when negotiated. */
    public val connectionId: String?,
    /** Optional credential for this attempt. Never log it. */
    public val accessToken: String?,
    /** Required representation for hub messages. */
    public val transferFormat: TransferFormat,
    /** Additional upgrade headers for native WebSocket clients. */
    public val webSocketHeaders: Map<String, String>,
    /** How to transmit credentials during the WebSocket upgrade. */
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
