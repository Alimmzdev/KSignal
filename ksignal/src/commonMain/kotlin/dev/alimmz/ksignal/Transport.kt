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

internal suspend fun openSocket(
    client: HttpClient,
    url: String,
    skip: Boolean,
    token: String?,
    options: SocketOptions,
    diagnostics: DiagnosticLogger,
): Transport {
    val endpoint = URLBuilder(url)
    var publicId: String? = null
    require(endpoint.protocol == URLProtocol.HTTP || endpoint.protocol == URLProtocol.HTTPS)
    var socketToken = token
    if (!skip) atStage(ConnectionStage.Negotiation) {
        diagnostics.record(LogLevel.Debug, "Starting negotiation")
        val negotiation = URLBuilder(endpoint.build()).apply {
            encodedPath = encodedPath.trimEnd('/') + "/negotiate"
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
        socketToken = body["accessToken"]?.jsonPrimitive?.contentOrNull ?: token
        check(body.getValue("availableTransports").jsonArray.any {
            it.jsonObject["transport"]?.jsonPrimitive?.content == "WebSockets" &&
                JsonPrimitive("Text") in it.jsonObject.getValue("transferFormats").jsonArray
        })
        publicId = body["connectionId"]?.jsonPrimitive?.contentOrNull
        endpoint.parameters["id"] = (body["connectionToken"] ?: body.getValue("connectionId")).jsonPrimitive.content
    }
    endpoint.protocol = if (endpoint.protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
    val credential = socketToken
    if (credential != null && options.authentication == WebSocketAuthentication.Query) {
        endpoint.parameters["access_token"] = credential
    }
    diagnostics.record(LogLevel.Debug, "Opening WebSocket")
    val socket = atStage(ConnectionStage.WebSocket) {
        client.webSocketSession {
            url(endpoint.build())
            options.webSocketHeaders.forEach { (name, value) -> header(name, value) }
            if (credential != null && options.authentication == WebSocketAuthentication.BearerHeader) {
                headers.remove(HttpHeaders.Authorization)
                bearerAuth(credential)
            }
        }
    }
    return object : Transport {
        override val connectionId = publicId
        override suspend fun send(text: String) = socket.send(Frame.Text(text))
        override suspend fun read(): String = (socket.incoming.receive() as Frame.Text).readText()
        override fun shutdown() = socket.cancel()
    }
}
