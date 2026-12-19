package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal class ServerSentEventsTransport(
    client: HttpClient,
    target: Destination,
    connectionId: String?,
) : HttpTransport(client, target, connectionId) {
    private val events = Channel<String>(Channel.RENDEZVOUS)
    private var reader: Job? = null

    override suspend fun start(scope: CoroutineScope) {
        val ready = CompletableDeferred<Unit>()
        // The GET must outlive the startup timeout and end with this connection attempt.
        reader = scope.launch {
            try {
                val token = target.freshToken()
                client.prepareGet(target.url) {
                    configure(token)
                    accept(ContentType.Text.EventStream)
                    header(HttpHeaders.CacheControl, "no-cache")
                    timeout { requestTimeoutMillis = Long.MAX_VALUE }
                }.execute { response ->
                    if (response.status != HttpStatusCode.OK ||
                        response.contentType()?.match(ContentType.Text.EventStream) != true) {
                        throw ConnectionStageException(ConnectionStage.ServerSentEvents, response.status.value)
                    }
                    val input = response.bodyAsChannel()
                    val decoder = EventStreamDecoder()
                    val buffer = ByteArray(8192)
                    ready.complete(Unit)
                    while (isActive) {
                        val count = input.readAvailable(buffer)
                        if (count < 0) break
                        for (i in 0 until count) decoder.accept(buffer[i])?.let { events.send(it) }
                    }
                }
            } catch (e: Exception) {
                ready.completeExceptionally(e)
            } finally {
                events.close(ConnectionStageException(ConnectionStage.Receive))
            }
        }
        target.options.deadline.run(ConnectionStage.ServerSentEvents) { ready.await() }
    }

    override suspend fun read(): String = events.receive()

    override fun shutdown() {
        stopped.value = true
        reader?.cancel()
        events.cancel()
    }

    override suspend fun close() {
        shutdown()
        reader?.join()
    }
}

/** Decode complete UTF-8 lines even when a code point or CRLF spans HTTP chunks. */
internal class EventStreamDecoder {
    private var line = ByteArray(256)
    private var size = 0
    private var first = true
    private var afterCr = false
    private val data = StringBuilder()

    fun accept(byte: Byte): String? {
        val skip = afterCr && byte == 10.toByte()
        afterCr = byte == 13.toByte()
        if (skip) return null
        if (!afterCr && byte != 10.toByte()) {
            require(size < 4_194_304)
            if (size == line.size) line = line.copyOf(size * 2)
            line[size++] = byte
            return null
        }
        val raw = line.decodeToString(0, size)
        size = 0
        val text = if (first) raw.removePrefix("\uFEFF") else raw
        first = false
        if (text.isEmpty()) {
            if (data.isEmpty()) return null
            val event = data.substring(0, data.length - 1)
            data.clear()
            return event
        }
        if (text == "data" || text.startsWith("data:")) {
            val value = text.substringAfter(':', "").removePrefix(" ")
            require(data.length + value.length <= 1_048_577)
            data.append(value).append('\n')
        }
        return null
    }
}
