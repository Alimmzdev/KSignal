package dev.alimmz.ksignal

import io.ktor.client.HttpClient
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

internal suspend fun openSocket(client: HttpClient, url: String, skip: Boolean, token: String?): Transport {
    val endpoint = URLBuilder(url)
    var publicId: String? = null
    require(endpoint.protocol == URLProtocol.HTTP || endpoint.protocol == URLProtocol.HTTPS)
    if (!skip) {
        val negotiation = URLBuilder(endpoint.build()).apply {
            encodedPath = encodedPath.trimEnd('/') + "/negotiate"
            parameters["negotiateVersion"] = "1"
        }
        val response = client.post(negotiation.build()) {
            if (token != null) bearerAuth(token)
        }
        check(response.status.isSuccess())
        val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        check("error" !in body && "url" !in body)
        check(body.getValue("availableTransports").jsonArray.any {
            it.jsonObject["transport"]?.jsonPrimitive?.content == "WebSockets" &&
                JsonPrimitive("Text") in it.jsonObject.getValue("transferFormats").jsonArray
        })
        publicId = body["connectionId"]?.jsonPrimitive?.contentOrNull
        endpoint.parameters["id"] = (body["connectionToken"] ?: body.getValue("connectionId")).jsonPrimitive.content
    }
    endpoint.protocol = if (endpoint.protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
    if (token != null) endpoint.parameters["access_token"] = token
    val socket = client.webSocketSession { url(endpoint.build()) }
    return object : Transport {
        override val connectionId = publicId
        override suspend fun send(text: String) = socket.send(Frame.Text(text))
        override suspend fun read(): String = (socket.incoming.receive() as Frame.Text).readText()
        override fun shutdown() = socket.cancel()
    }
}
