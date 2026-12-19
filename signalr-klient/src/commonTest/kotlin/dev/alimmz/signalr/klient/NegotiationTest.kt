package dev.alimmz.signalr.klient

import io.ktor.http.Url
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class NegotiationTest {
    private val initial = Destination(
        Url("https://example.org/chat"), "original",
        SocketOptions(
            negotiationHeaders = mapOf("X-Key" to "secret"),
            webSocketHeaders = mapOf("X-Key" to "secret"),
            trustedOrigins = setOf(trustedOrigin("https://service.example")),
        ),
    )

    @Test fun redirectsRotateCredentialsAndKeepFinalQuery() = runTest {
        val seen = mutableListOf<Destination>()
        val (result, id) = negotiate(initial) {
            seen.add(it)
            Json.parseToJsonElement(when (seen.size) {
                1 -> """{"url":"https://example.org/next"}"""
                2 -> """{"url":"https://service.example/client?hub=test","accessToken":"new"}"""
                else -> """{"connectionId":"public","connectionToken":"a+b","availableTransports":[{"transport":"WebSockets","transferFormats":["Text"]}]}"""
            }).jsonObject
        }
        assertEquals(listOf("original", "original", "new"), seen.map { it.token })
        assertTrue(result.options.negotiationHeaders.isEmpty())
        assertTrue(result.options.webSocketHeaders.isEmpty())
        assertEquals("public", id)
        assertEquals("a+b", result.url.parameters["id"])
        assertEquals("test", result.url.parameters["hub"])
        assertNull(initial.redirect("https://service.example/client", null).token)
    }

    @Test fun rejectsUntrustedOriginsAndDowngrades() {
        for (url in listOf("http://example.org/chat", "https://service.example:8080/", "https://evil.example/",
            "https://user@service.example/", "file:///chat")) {
            assertFailsWith<IllegalArgumentException> { initial.redirect(url, "token") }
        }
    }

    @Test fun redirectLoopIsBounded() = runTest {
        var calls = 0
        assertFailsWith<IllegalStateException> {
            negotiate(initial) {
                calls++
                buildJsonObject { put("url", "https://example.org/chat") }
            }
        }
        assertEquals(101, calls)
    }

    @Test fun requiresSelectedTransportWithText() = runTest {
        val polling = initial.copy(options = SocketOptions(transport = HubTransport.LongPolling))
        assertFailsWith<IllegalStateException> {
            negotiate(polling) {
                Json.parseToJsonElement("""{"connectionId":"id","availableTransports":[{"transport":"WebSockets","transferFormats":["Text"]},{"transport":"LongPolling","transferFormats":["Binary"]}]}""").jsonObject
            }
        }
    }
}
