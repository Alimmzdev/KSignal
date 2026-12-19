package dev.alimmz.demo

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.runBlocking
import org.junit.Test

class AndroidTest {
    @Test fun reconnect() = runBlocking {
        probe(HttpClient(OkHttp) { install(WebSockets) })
    }
}
