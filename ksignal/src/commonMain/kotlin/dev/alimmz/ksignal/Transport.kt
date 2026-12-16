package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.websocket.*
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.*

internal interface Transport {
    val connectionId: String? get() = null
    suspend fun start(scope: kotlinx.coroutines.CoroutineScope) {}
    suspend fun send(text: String)
    suspend fun read(): String
    val inherentKeepAlive: Boolean get() = false
    fun shutdown()
    suspend fun close() = shutdown()
}

internal data class SocketOptions(
    val negotiationHeaders: Map<String, String> = emptyMap(),
    val webSocketHeaders: Map<String, String> = emptyMap(),
    val authentication: WebSocketAuthentication = WebSocketAuthentication.Query,
    val transport: HubTransport = HubTransport.WebSockets,
    val trustedOrigins: Set<Url> = emptySet(),
)

internal fun HttpRequestBuilder.configureSocket(
    endpoint: Url,
    options: SocketOptions,
    token: String?,
) {
    url(endpoint)
    options.webSocketHeaders.forEach { (name, value) -> header(name, value) }
    if (token != null) {
        headers.remove(HttpHeaders.Authorization)
        url.parameters.remove("access_token")
        when (options.authentication) {
            WebSocketAuthentication.Query -> url.parameters["access_token"] = token
            WebSocketAuthentication.BearerHeader -> bearerAuth(token)
        }
    }
}

internal fun trustedOrigin(value: String): Url {
    val url = Url(value)
    require(url.protocol == URLProtocol.HTTPS && url.encodedPath in listOf("", "/") &&
        url.user == null && url.password == null && url.encodedQuery.isEmpty() && url.fragment.isEmpty())
    return url
}

private fun Url.sameOrigin(other: Url) =
    protocol == other.protocol && host.equals(other.host, ignoreCase = true) && port == other.port

internal data class Destination(val url: Url, val token: String?, val options: SocketOptions) {
    fun redirect(location: String, nextToken: String?): Destination {
        require(location.startsWith("https://", true) || location.startsWith("http://", true))
        val next = Url(location)
        require(next.user == null && next.password == null && next.fragment.isEmpty())
        if (url.sameOrigin(next)) return copy(url = next, token = nextToken ?: token)
        require(options.trustedOrigins.any { it.sameOrigin(next) })
        return Destination(next, nextToken, options.copy(negotiationHeaders = emptyMap(), webSocketHeaders = emptyMap()))
    }
}

internal suspend fun negotiate(
    initial: Destination,
    post: suspend (Destination) -> JsonObject,
): Pair<Destination, String?> {
    var target = initial
    repeat(101) { hop ->
        val body = post(target)
        body["error"]?.jsonPrimitive?.contentOrNull?.let {
            throw ConnectionStageException(ConnectionStage.Negotiation, serverError = it)
        }
        val token = body["accessToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val location = body["url"]?.jsonPrimitive?.contentOrNull
        if (location != null) {
            check(hop < 100)
            target = target.redirect(location, token)
        } else {
            check(body.getValue("availableTransports").jsonArray.any {
                it.jsonObject["transport"]?.jsonPrimitive?.content == target.options.transport.name &&
                    JsonPrimitive("Text") in it.jsonObject.getValue("transferFormats").jsonArray
            })
            val publicId = body["connectionId"]?.jsonPrimitive?.contentOrNull
            val id = body["connectionToken"]?.jsonPrimitive?.contentOrNull ?: publicId
            check(!id.isNullOrBlank())
            val endpoint = URLBuilder(target.url).apply { parameters["id"] = id }
            return target.copy(url = endpoint.build(), token = token ?: target.token) to publicId
        }
    }
    error("Too many negotiation redirects")
}

internal suspend fun openTransport(
    client: HttpClient,
    url: String,
    skip: Boolean,
    token: String?,
    options: SocketOptions,
    diagnostics: DiagnosticLogger,
    entering: (ConnectionStage) -> Unit,
): Transport {
    entering(ConnectionStage.Connect)
    val initial = Destination(Url(url), token, options)
    require(initial.url.protocol == URLProtocol.HTTP || initial.url.protocol == URLProtocol.HTTPS)
    val (target, publicId) = if (skip) initial to null else atStage(ConnectionStage.Negotiation) {
        entering(ConnectionStage.Negotiation)
        diagnostics.record(LogLevel.Debug, "Starting negotiation")
        negotiate(initial) { destination ->
            val negotiation = URLBuilder(destination.url).apply {
                encodedPath = encodedPath.trimEnd('/') + "/negotiate"
                if (destination.token != null) parameters.remove("access_token")
                parameters["negotiateVersion"] = "1"
            }
            val response = client.post(negotiation.build()) {
                expectSuccess = false
                destination.options.negotiationHeaders.forEach { (name, value) -> header(name, value) }
                destination.token?.let {
                    headers.remove(HttpHeaders.Authorization)
                    bearerAuth(it)
                }
            }
            if (!response.status.isSuccess()) {
                throw ConnectionStageException(ConnectionStage.Negotiation, response.status.value)
            }
            Json.parseToJsonElement(response.bodyAsText()).jsonObject
        }
    }
    if (options.transport == HubTransport.ServerSentEvents) {
        entering(ConnectionStage.ServerSentEvents)
        diagnostics.record(LogLevel.Debug, "Opening Server-Sent Events")
        return ServerSentEventsTransport(client, target, publicId)
    }
    if (options.transport == HubTransport.LongPolling) {
        entering(ConnectionStage.LongPolling)
        diagnostics.record(LogLevel.Debug, "Opening Long Polling")
        return atStage(ConnectionStage.LongPolling) {
            LongPollingTransport(client, target, publicId).apply { initialize() }
        }
    }
    val endpoint = URLBuilder(target.url)
    endpoint.protocol = if (endpoint.protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
    entering(ConnectionStage.WebSocket)
    diagnostics.record(LogLevel.Debug, "Opening WebSocket")
    val socket = atStage(ConnectionStage.WebSocket) {
        client.webSocketSession { configureSocket(endpoint.build(), target.options, target.token) }
    }
    return object : Transport {
        override val connectionId = publicId
        override suspend fun send(text: String) = socket.send(Frame.Text(text))
        override suspend fun read(): String = (socket.incoming.receive() as Frame.Text).readText()
        override fun shutdown() = socket.cancel()
    }
}
