package dev.alimmz.signalr.klient

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.*
import kotlin.test.*

class ConnectionOptionsTest {
    private fun request(mode: WebSocketAuthentication) = HttpRequestBuilder().apply {
        configureSocket(
            Url("wss://example.com/chat?access_token=stale&id=a%2Bb"),
            SocketOptions(
                webSocketHeaders = mapOf("authorization" to "old", "X-Client" to "KSignal"),
                authentication = mode,
            ),
            "fresh+/=",
        )
    }

    @Test fun bearerModeRemovesStaleQueryCredentials() {
        val request = request(WebSocketAuthentication.BearerHeader)
        assertNull(request.url.build().parameters["access_token"])
        assertEquals(listOf("Bearer fresh+/="), request.headers.getAll(HttpHeaders.Authorization))
        assertEquals("KSignal", request.headers["X-Client"])
    }

    @Test fun queryModeSendsOneEncodedCredential() {
        val request = request(WebSocketAuthentication.Query)
        val params = Url(request.url.buildString()).parameters
        assertEquals(listOf("fresh+/="), params.getAll("access_token"))
        assertEquals("a+b", params["id"])
        assertNull(request.headers[HttpHeaders.Authorization])
    }
}
