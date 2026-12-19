package dev.alimmz.signalr.klient

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class FallbackHttpTest {
    @Test fun configurationIsExplicit() {
        HttpClient(CIO).use { client ->
            val builder = HubConnectionBuilder.create("https://example.org/chat").withHttpClient(client)
            assertFailsWith<IllegalArgumentException> {
                builder.withAutomaticTransportFallback(HubTransport.WebSockets, HubTransport.WebSockets)
            }
            assertFailsWith<IllegalArgumentException> {
                builder.withAutomaticTransportFallback().skipNegotiation().build()
            }
            builder.withTransport(HubTransport.WebSockets).build()
        }
    }

    @Test fun freshNegotiationAndTokenForEachCandidate() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val trace = CopyOnWriteArrayList<String>()
        val connections = AtomicInteger()
        val tokens = AtomicInteger()
        server.createContext("/chat") { exchange ->
            exchange.use {
                val auth = it.requestHeaders.getFirst("Authorization")
                val id = it.requestURI.query?.substringAfter("id=")?.substringBefore("&")
                if (it.requestURI.path.endsWith("/negotiate")) {
                    trace.add("negotiate $auth")
                    val n = connections.incrementAndGet()
                    val body = """{"connectionId":"$n","availableTransports":[
                        {"transport":"LongPolling","transferFormats":["Text"]},
                        {"transport":"ServerSentEvents","transferFormats":["Text"]}
                    ]}""".toByteArray()
                    it.sendResponseHeaders(200, body.size.toLong())
                    it.responseBody.write(body)
                } else {
                    val sse = it.requestHeaders.getFirst("Accept")?.contains("text/event-stream") == true
                    trace.add("${if (sse) "sse" else "poll"} $id $auth")
                    it.sendResponseHeaders(if (sse) 503 else 401, -1)
                }
            }
        }
        server.start()
        try {
            HttpClient(CIO).use { client ->
                val hub = HubConnectionBuilder.create("http://127.0.0.1:${server.address.port}/chat")
                    .withHttpClient(client)
                    .withAccessTokenFactory { tokens.incrementAndGet().toString() }
                    .withAutomaticTransportFallback().build()
                val failure = assertFailsWith<ConnectionStageException> { withTimeout(10000) { hub.start() } }
                assertEquals(401, failure.statusCode)
                assertEquals(listOf("negotiate Bearer 1", "sse 1 Bearer 2",
                    "negotiate Bearer 3", "poll 2 Bearer 4"), trace.toList())
                assertEquals(listOf(503, 401), hub.transportFailures.value.map {
                    assertIs<ConnectionStageException>(it.error).statusCode
                })
            }
        } finally {
            server.stop(0)
        }
    }
}
