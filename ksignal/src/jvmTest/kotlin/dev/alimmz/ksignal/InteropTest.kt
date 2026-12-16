package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class InteropTest {
    @Test fun aspNetCore() {
        val url = System.getenv("KSIGNAL_INTEROP_URL") ?: return
        runBlocking {
            withTimeout(60_000) {
                val client = HttpClient(CIO) { install(WebSockets) }
                try {
                    for (transport in listOf(HubTransport.WebSockets, HubTransport.LongPolling)) {
                        for (binary in listOf(true, false)) {
                            val hub = HubConnectionBuilder.create(url)
                                .withHttpClient(client)
                                .withTransport(transport)
                                .apply { if (binary) withMessagePack() }
                                .build()
                            try {
                                hub.start()
                                assertEquals("سلام", hub.invoke<String>("Echo", "سلام"))
                                if (!binary) continue
                                val bytes = ByteArray(1024) { it.toByte() }
                                assertContentEquals(bytes, hub.invoke<ByteArray>("EchoBytes", bytes))
                                val event = async(start = CoroutineStart.UNDISPATCHED) {
                                    hub.on<ByteArray>("Bytes").first()
                                }
                                hub.invoke<Unit>("Notify", bytes)
                                assertContentEquals(bytes, event.await())
                                for (seconds in listOf(42L, 1_700_000_000L, -1L)) {
                                    val date = MessagePackTimestamp(seconds, if (seconds == 42L) 0 else 123456700)
                                    assertEquals(date, hub.invoke<MessagePackTimestamp>("EchoTime", date))
                                }
                            } finally {
                                hub.stop()
                            }
                        }
                    }
                } finally {
                    client.close()
                }
            }
        }
    }
}
