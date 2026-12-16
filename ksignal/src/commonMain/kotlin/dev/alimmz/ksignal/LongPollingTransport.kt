package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

// ASP.NET Core holds an idle poll for 90 seconds by default.
private const val POLL_TIMEOUT = 120_000L

internal class LongPollingTransport(
    client: HttpClient,
    target: Destination,
    connectionId: String?,
) : HttpTransport(client, target, connectionId) {
    override val inherentKeepAlive = true
    private val reader = MutableStateFlow<Job?>(null)
    private var pollNumber = 0L
    private var first = ""

    private suspend fun poll(): String = withTimeout(POLL_TIMEOUT) {
        val response = client.get(target.url) {
            configure()
            parameter("_", (++pollNumber).toString())
            header(HttpHeaders.CacheControl, "no-cache")
            timeout { requestTimeoutMillis = POLL_TIMEOUT }
        }
        when (response.status) {
            HttpStatusCode.OK -> response.bodyAsText()
            HttpStatusCode.NoContent -> throw HubClose(false, null)
            else -> throw ConnectionStageException(ConnectionStage.LongPolling, response.status.value)
        }
    }

    suspend fun initialize() {
        // The first GET establishes the connection before the handshake POST.
        first = poll()
    }

    override suspend fun read(): String = coroutineScope {
        reader.value = currentCoroutineContext().job
        try {
            check(!stopped.value)
            if (first.isNotEmpty()) first.also { first = "" }
            else poll()
        } finally {
            reader.value = null
        }
    }

    override fun shutdown() {
        stopped.value = true
        reader.value?.cancel()
    }

    override suspend fun close() {
        shutdown()
        try {
            withTimeoutOrNull(3000L) { client.delete(target.url) { configure() } }
        } catch (_: Exception) {
            // A disconnected server may already have discarded the session.
        }
    }
}
