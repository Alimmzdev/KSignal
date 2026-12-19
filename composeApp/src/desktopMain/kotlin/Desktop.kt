package dev.alimmz.demo

import androidx.compose.ui.window.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "SignalR Klient") {
        App { HttpClient(CIO) { install(WebSockets) } }
    }
}
