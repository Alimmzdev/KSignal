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
    suspend fun send(text: String)
    suspend fun read(): String
    fun shutdown()
}

internal data class SocketOptions(
    val negotiationHeaders: Map<String, String> = emptyMap(),
    val webSocketHeaders: Map<String, String> = emptyMap(),
    val authentication: WebSocketAuthentication = WebSocketAuthentication.Query,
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

internal suspend fun openSocket(
    client: HttpClient,
    url: String,
    skip: Boolean,
    token: String?,
    options: SocketOptions,
    diagnostics: DiagnosticLogger,
    entering: (ConnectionStage) -> Unit,
): Transport {
    entering(ConnectionStage.Connect)
    val endpoint = URLBuilder(url)
    var publicId: String? = null
    require(endpoint.protocol == URLProtocol.HTTP || endpoint.protocol == URLProtocol.HTTPS)
    var socketToken = token
    if (!skip) atStage(ConnectionStage.Negotiation) {
        entering(ConnectionStage.Negotiation)
        diagnostics.record(LogLevel.Debug, "Starting negotiation")
        val negotiation = URLBuilder(endpoint.build()).apply {
            encodedPath = encodedPath.trimEnd('/') + "/negotiate"
            if (token != null) parameters.remove("access_token")
            parameters["negotiateVersion"] = "1"
        }
        val response = client.post(negotiation.build()) {
            expectSuccess = false
            options.negotiationHeaders.forEach { (name, value) -> header(name, value) }
            if (token != null) {
                headers.remove(HttpHeaders.Authorization)
                bearerAuth(token)
            }
        }
        if (!response.status.isSuccess()) {
            throw ConnectionStageException(ConnectionStage.Negotiation, response.status.value)
        }
        val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        if ("error" in body) {
            throw ConnectionStageException(
                ConnectionStage.Negotiation, serverError = body["error"]?.jsonPrimitive?.contentOrNull,
            )
        }
        check("url" !in body)
        socketToken = body["accessToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: token
        check(body.getValue("availableTransports").jsonArray.any {
            it.jsonObject["transport"]?.jsonPrimitive?.content == "WebSockets" &&
                JsonPrimitive("Text") in it.jsonObject.getValue("transferFormats").jsonArray
        })
        publicId = body["connectionId"]?.jsonPrimitive?.contentOrNull
        val id = body["connectionToken"]?.jsonPrimitive?.contentOrNull ?: publicId
        check(!id.isNullOrBlank())
        endpoint.parameters["id"] = id
    }
    endpoint.protocol = if (endpoint.protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
    entering(ConnectionStage.WebSocket)
    diagnostics.record(LogLevel.Debug, "Opening WebSocket")
    val socket = atStage(ConnectionStage.WebSocket) {
        client.webSocketSession { configureSocket(endpoint.build(), options, socketToken) }
    }
    return object : Transport {
        override val connectionId = publicId
        override suspend fun send(text: String) = socket.send(Frame.Text(text))
        override suspend fun read(): String = (socket.incoming.receive() as Frame.Text).readText()
        override fun shutdown() = socket.cancel()
    }
}
