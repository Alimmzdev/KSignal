package dev.alimmz.signalr.klient

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.*

class ServerSentEventsTest {
    private suspend fun withServer(handler: (HttpExchange) -> Unit, test: suspend (HubConnectionBuilder) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.createContext("/chat") { exchange ->
            exchange.use {
                if (it.requestURI.path.endsWith("/negotiate")) {
                    val json = """{"connectionId":"public","connectionToken":"opaque","availableTransports":[{"transport":"ServerSentEvents","transferFormats":["Text"]}]}"""
                    it.sendResponseHeaders(200, json.length.toLong())
                    it.responseBody.write(json.toByteArray())
                } else handler(it)
            }
        }
        server.start()
        try {
            HttpClient(CIO).use { client ->
                test(HubConnectionBuilder.create("http://127.0.0.1:${server.address.port}/chat")
                    .withHttpClient(client).withTransport(HubTransport.ServerSentEvents))
            }
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test fun requestTimeoutBoundsWaitingForStreamHeaders() = runBlocking {
        val release = CountDownLatch(1)
        withServer({ release.await(5, TimeUnit.SECONDS) }) { builder ->
            val hub = builder.withRequestTimeout(750).build()
            try {
                val failure = assertFailsWith<ConnectionTimeoutException> { withTimeout(4000) { hub.start() } }
                assertEquals(ConnectionStage.ServerSentEvents, failure.stage)
                assertEquals(HubState.Disconnected, hub.state.value)
            } finally {
                release.countDown()
                hub.stop()
            }
        }
    }

    @Test fun validatesStatusAndContentTypeBeforeHandshake() = runBlocking {
        for (code in listOf(200, 403)) {
            withServer({ it.sendResponseHeaders(code, -1) }) { builder ->
                assertFailsWith<IllegalArgumentException> { builder.skipNegotiation().build() }
                val hub = builder.skipNegotiation(false).build()
                val error = assertFailsWith<ConnectionStageException> { hub.start() }
                assertEquals(ConnectionStage.ServerSentEvents, error.stage)
                assertEquals(code, error.statusCode)
                assertEquals(HubState.Disconnected, hub.state.value)
            }
        }
    }

    @Test fun eofReconnectsWithFreshTokenAndStopCancelsOpenGet() = runBlocking {
        val gets = AtomicInteger()
        val handshakes = LinkedBlockingQueue<String>()
        val requests = CopyOnWriteArrayList<Pair<String, String?>>()
        val disconnect = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reconnected = CompletableDeferred<Unit>()
        val tokens = AtomicInteger()
        withServer({ exchange ->
            val headers = exchange.requestHeaders
            requests.add(exchange.requestMethod to headers.getFirst("Authorization"))
            if (exchange.requestURI.toString() != "/chat?id=opaque") {
                exchange.sendResponseHeaders(400, -1)
            } else if (exchange.requestMethod == "GET" && headers.getFirst("Accept").contains("text/event-stream")) {
                val n = gets.incrementAndGet()
                exchange.responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.write(": connected\r\n\r\n".toByteArray())
                exchange.responseBody.flush()
                if (handshakes.poll(5, TimeUnit.SECONDS) == HANDSHAKE + RS) {
                    exchange.responseBody.write("data: {}${RS}\r\n\r\n".toByteArray())
                    exchange.responseBody.flush()
                    (if (n == 1) disconnect else release).await(15, TimeUnit.SECONDS)
                }
            } else {
                handshakes.add(exchange.requestBody.bufferedReader().readText())
                exchange.sendResponseHeaders(200, -1)
            }
        }) { builder ->
            val hub = builder.withAutomaticReconnect(Backoff(10, 10, 0.0))
                .withAccessTokenFactory { tokens.incrementAndGet().toString() }
                .onReconnected { reconnected.complete(Unit) }.build()
            try {
                withTimeout(10000) {
                    hub.start()
                    disconnect.countDown()
                    reconnected.await()
                    assertEquals("public", hub.connectionId)
                    hub.stop()
                }
                assertEquals(HubState.Disconnected, hub.state.value)
                assertEquals(listOf("GET" to "Bearer 2", "POST" to "Bearer 3",
                    "GET" to "Bearer 5", "POST" to "Bearer 6"), requests.toList())
            } finally {
                release.countDown()
                hub.stop()
            }
        }
    }
}
