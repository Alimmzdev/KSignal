package dev.alimmz.signalr.klient

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.*

class LongPollingTest {
    @Test fun rejectsSkippingNegotiation() {
        HttpClient(CIO).use { client ->
            assertFailsWith<IllegalArgumentException> {
                HubConnectionBuilder.create("https://example.org/hub")
                    .withHttpClient(client).skipNegotiation().withTransport(HubTransport.LongPolling).build()
            }
        }
    }

    @Test fun stopCancelsOutstandingPollAndDeletesOnce() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        val waiting = CompletableDeferred<Unit>()
        val deleted = CountDownLatch(1)
        val deletes = AtomicInteger()
        val polls = AtomicInteger()
        server.createContext("/hub") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                val data = when {
                    it.requestURI.path.endsWith("/negotiate") ->
                        """{"connectionId":"abc","availableTransports":[{"transport":"LongPolling","transferFormats":["Text"]}]}"""
                    it.requestMethod == "DELETE" -> {
                        deletes.incrementAndGet()
                        deleted.countDown()
                        ""
                    }
                    it.requestMethod == "GET" -> when (polls.incrementAndGet()) {
                        1 -> ""
                        2 -> "{}" + RS
                        else -> {
                            waiting.complete(Unit)
                            deleted.await(10, TimeUnit.SECONDS)
                            ""
                        }
                    }
                    else -> ""
                }
                val bytes = data.toByteArray()
                it.sendResponseHeaders(200, if (bytes.isEmpty()) -1L else bytes.size.toLong())
                if (bytes.isNotEmpty()) it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            HttpClient(CIO).use { client ->
                val hub = HubConnectionBuilder.create("http://127.0.0.1:${server.address.port}/hub")
                    .withHttpClient(client).withTransport(HubTransport.LongPolling).build()
                try {
                    withTimeout(8000) {
                        hub.start()
                        waiting.await()
                        hub.stop()
                    }
                    assertEquals(HubState.Disconnected, hub.state.value)
                } finally {
                    hub.stop()
                }
                assertEquals(1, deletes.get())
            }
        } finally {
            deleted.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test fun redirectedPollingUsesBearerAndClosesSession() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin = "http://127.0.0.1:${server.address.port}"
        val requests = CopyOnWriteArrayList<Triple<String, String?, String>>()
        var polls = 0
        server.createContext("/") { exchange ->
            exchange.use {
                val method = it.requestMethod
                requests.add(Triple(method, it.requestHeaders.getFirst("Authorization"), it.requestURI.toString()))
                val data = when (it.requestURI.path) {
                    "/hub/negotiate" -> """{"url":"$origin/client?hub=chat","accessToken":"second"}"""
                    "/client/negotiate" -> """{"connectionId":"public","connectionToken":"opaque","availableTransports":[{"transport":"LongPolling","transferFormats":["Text"]}]}"""
                    else -> when (method) {
                        "GET" -> when (++polls) {
                            1, 2 -> ""
                            3 -> "hello"
                            else -> null
                        }
                        "POST" -> it.requestBody.bufferedReader().readText().let { text ->
                            if (text == "test") "" else null
                        }
                        else -> null
                    }
                }
                if (data == null) it.sendResponseHeaders(204, -1)
                else {
                    val bytes = data.toByteArray()
                    it.sendResponseHeaders(200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
        }
        server.start()
        try {
            HttpClient(CIO).use { client ->
                val connection = openTransport(client, "$origin/hub", false, "first",
                    SocketOptions(transport = HubTransport.LongPolling), DiagnosticLogger { _, _ -> })
                try {
                    assertEquals("public", connection.connectionId)
                    connection.send("test")
                    assertEquals("", connection.read())
                    assertEquals("hello", connection.read())
                    assertFailsWith<HubClose> { connection.read() }
                } finally {
                    connection.close()
                }
                assertEquals(listOf("POST", "POST", "GET", "POST", "GET", "GET", "GET", "DELETE"),
                    requests.map { it.first })
                assertEquals("Bearer first", requests.first().second)
                assertTrue(requests.drop(1).all { it.second == "Bearer second" })
                assertTrue(requests.drop(2).all { "hub=chat" in it.third && "id=opaque" in it.third })
                assertTrue(requests.none { "access_token" in it.third })
            }
        } finally {
            server.stop(0)
        }
    }
}
