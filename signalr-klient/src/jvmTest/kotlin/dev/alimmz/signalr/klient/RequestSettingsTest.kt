package dev.alimmz.signalr.klient

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*

class RequestSettingsTest {
    @Test fun refreshesEveryPollPostAndDeleteWithoutRestoringStaleValues() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val trace = CopyOnWriteArrayList<String>()
        server.createContext("/hub") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                val auth = it.requestHeaders.getFirst("Authorization")
                trace += "${it.requestMethod} $auth ${it.requestURI.query?.contains("stale") == true}"
                it.sendResponseHeaders(200, -1)
            }
        }
        server.start()
        try {
            HttpClient(CIO).use { client ->
                val url = hubUrl("http://127.0.0.1:${server.address.port}/hub?Access_Token=stale")
                val tokens = ArrayDeque(listOf("one", " ", "three", "four"))
                val options = SocketOptions(tokenFactory = { tokens.removeFirst() })
                val polling = LongPollingTransport(client, Destination(url, "original", options), "id")
                try {
                    polling.initialize()
                    polling.send("payload")
                    polling.read()
                } finally {
                    polling.close()
                }
                assertEquals(listOf("GET Bearer one false", "POST null false",
                    "GET Bearer three false", "DELETE Bearer four false"), trace.toList())
            }
        } finally {
            server.stop(0)
        }
    }

    @Test fun negotiationUsesRuntimeDeadlineWithoutKtorTimeoutPlugin() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val release = CountDownLatch(1)
        server.createContext("/hub/negotiate") { exchange ->
            exchange.use {
                release.await(5, TimeUnit.SECONDS)
                it.sendResponseHeaders(401, -1)
            }
        }
        server.start()
        try {
            HttpClient(CIO).use { client ->
                val builder = HubConnectionBuilder.create("http://127.0.0.1:${server.address.port}/hub")
                    .withHttpClient(client)
                assertFailsWith<IllegalArgumentException> { builder.withRequestTimeout(-1) }
                val hub = builder.withRequestTimeout(10_000).build()
                hub.updateRequestTimeout(250)
                val error = assertFailsWith<ConnectionTimeoutException> { withTimeout(3000) { hub.start() } }
                assertEquals(ConnectionStage.Negotiation, error.stage)
                release.countDown()
                hub.updateRequestTimeout(null)
                val denied = assertFailsWith<ConnectionStageException> { hub.start() }
                assertEquals(401, denied.statusCode)
            }
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
