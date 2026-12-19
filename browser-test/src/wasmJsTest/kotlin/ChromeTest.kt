package dev.alimmz.demo

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.websocket.WebSockets
import kotlin.test.Test
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest

class ChromeTest {
    @Test fun reconnect() = runTest {
        withContext(Dispatchers.Default) {
            probe(HttpClient(Js) { install(WebSockets) })
        }
    }
}
