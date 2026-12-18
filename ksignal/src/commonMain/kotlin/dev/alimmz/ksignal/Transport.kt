package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** One open connection. Handshake writes use send. Binary reads include the handshake bytes.
 * shutdown must unblock pending reads and writes. Cleanup must be idempotent. */
interface TransportSession {
    val connectionId: String? get() = null
    suspend fun start(scope: CoroutineScope) {}
    suspend fun send(text: String)
    suspend fun sendBinary(bytes: ByteArray) { error("Binary transfer unavailable") }
    suspend fun readBytes(): ByteArray = error("Binary transfer unavailable")
    suspend fun read(): String = error("Text transfer unavailable")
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
    val binary: Boolean = false,
    val custom: Transport? = null,
    val replayBytes: Int = 0,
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

internal fun Url.sameOrigin(other: Url) =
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
    attempt: TransportAttempt = TransportAttempt(listOf(initial.options.transport)),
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
            val format = JsonPrimitive(if (target.options.binary) "Binary" else "Text")
            val available = body.getValue("availableTransports").jsonArray.mapNotNull { entry ->
                val name = entry.jsonObject["transport"]?.jsonPrimitive?.content
                val kind = if (target.options.custom?.name == name && name != null) HubTransport.Custom
                    else HubTransport.entries.firstOrNull { it != HubTransport.Custom && it.name == name }
                        ?: return@mapNotNull null
                kind.takeIf { format in entry.jsonObject.getValue("transferFormats").jsonArray }
            }
            val publicId = body["connectionId"]?.jsonPrimitive?.contentOrNull
            val id = body["connectionToken"]?.jsonPrimitive?.contentOrNull ?: publicId
            check(!id.isNullOrBlank())
            val endpoint = URLBuilder(target.url).apply { parameters["id"] = id }
            val selected = attempt.select(available)
            return target.copy(url = endpoint.build(), token = token ?: target.token,
                options = target.options.copy(
                    transport = selected,
                    replayBytes = if (body["useStatefulReconnect"]?.jsonPrimitive?.booleanOrNull == true)
                        target.options.replayBytes else 0,
                )) to publicId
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
    attempt: TransportAttempt = TransportAttempt(listOf(options.transport)),
    refresh: suspend () -> String? = { token },
): TransportSession {
    attempt.stage = ConnectionStage.Connect
    val initial = Destination(Url(url), token, options)
    require(initial.url.protocol == URLProtocol.HTTP || initial.url.protocol == URLProtocol.HTTPS)
    val (target, publicId) = if (skip) initial to null else atStage(ConnectionStage.Negotiation) {
        attempt.stage = ConnectionStage.Negotiation
        diagnostics.record(LogLevel.Debug, "Starting negotiation")
        negotiate(initial, attempt) { destination ->
            val negotiation = URLBuilder(destination.url).apply {
                encodedPath = encodedPath.trimEnd('/') + "/negotiate"
                if (destination.token != null) parameters.remove("access_token")
                if (options.replayBytes > 0) parameters["useStatefulReconnect"] = "true"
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
    if (skip) attempt.select(listOf(options.transport))
    target.options.custom?.let { factory ->
        attempt.stage = ConnectionStage.Connect
        val context = TransportContext(client, target.url, publicId, target.token,
            if (options.binary) TransferFormat.Binary else TransferFormat.Text,
            target.options.webSocketHeaders, target.options.authentication)
        val session = atStage(ConnectionStage.Connect) { factory.connect(context) }
        return object : TransportSession by session {
            private var tasks: Job? = null
            override val connectionId get() = publicId ?: session.connectionId

            override suspend fun start(scope: CoroutineScope) {
                val job = SupervisorJob(scope.coroutineContext.job)
                tasks = job
                session.start(CoroutineScope(scope.coroutineContext + job))
            }

            override suspend fun close() {
                tasks?.cancel()
                try {
                    session.close()
                } catch (_: Exception) {
                    diagnostics.record(LogLevel.Warning, "Custom transport cleanup failed")
                    runCatching { session.shutdown() }
                } finally {
                    tasks?.join()
                }
            }
        }
    }
    if (target.options.transport == HubTransport.ServerSentEvents) {
        attempt.stage = ConnectionStage.ServerSentEvents
        diagnostics.record(LogLevel.Debug, "Opening Server-Sent Events")
        return ServerSentEventsTransport(client, target, publicId)
    }
    if (target.options.transport == HubTransport.LongPolling) {
        attempt.stage = ConnectionStage.LongPolling
        diagnostics.record(LogLevel.Debug, "Opening Long Polling")
        return atStage(ConnectionStage.LongPolling) {
            LongPollingTransport(client, target, publicId).apply { initialize() }
        }
    }
    val endpoint = URLBuilder(target.url)
    endpoint.protocol = if (endpoint.protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
    attempt.stage = ConnectionStage.WebSocket
    diagnostics.record(LogLevel.Debug, "Opening WebSocket")
    val address = endpoint.build()
    suspend fun open(credential: String?): TransportSession {
        val socket = atStage(ConnectionStage.WebSocket) {
            client.webSocketSession { configureSocket(address, target.options, credential) }
        }
        return object : TransportSession {
            override val connectionId = publicId
            override suspend fun send(text: String) = socket.send(Frame.Text(text))
            override suspend fun sendBinary(bytes: ByteArray) = socket.send(Frame.Binary(true, bytes))
            override suspend fun readBytes() = socket.incoming.receive().data
            override suspend fun read(): String = (socket.incoming.receive() as Frame.Text).readText()
            override fun shutdown() = socket.cancel()
        }
    }
    val first = open(target.token)
    if (target.options.replayBytes == 0) return first
    return StatefulSession(first, options.binary, target.options.replayBytes) {
        // Keep credentials issued by a redirect scoped to their negotiated origin.
        val credential = if (target.url.sameOrigin(initial.url) && target.token == token)
            refresh()?.takeIf { it.isNotBlank() } else target.token
        open(credential)
    }
}

/** Only explicit endpoint origins can receive the application's headers and token. */
internal fun validateEndpoint(base: String, candidate: String, additional: Set<Url>): String {
    require(candidate.startsWith("https://", true) || candidate.startsWith("http://", true))
    val url = Url(candidate)
    require(url.host.isNotBlank() && url.user == null && url.password == null && url.fragment.isEmpty())
    require(url.sameOrigin(Url(base)) || additional.any { url.sameOrigin(it) })
    return url.toString()
}
