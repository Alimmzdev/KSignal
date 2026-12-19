package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** A connection-local deadline. The caller does not need to install Ktor HttpTimeout. */
internal class RequestDeadline(initial: Long? = null) {
    val timeout = MutableStateFlow(initial)

    suspend fun <T : Any> run(stage: ConnectionStage, block: suspend () -> T): T = atStage(stage) {
        val limit = timeout.value
        if (limit == null) block()
        else withTimeoutOrNull(limit) { block() } ?: throw ConnectionTimeoutException(stage)
    }
}

/** HTTP transports serialize POSTs so concurrent hub calls retain wire order. */
internal abstract class HttpTransport(
    protected val client: HttpClient,
    protected val target: Destination,
    override val connectionId: String?,
) : TransportSession {
    private val writes = Mutex()
    protected val stopped = MutableStateFlow(false)

    protected fun HttpRequestBuilder.configure(token: String?) {
        expectSuccess = false
        if (target.managesCredentials) {
            url.parameters.removeAccessToken()
            headers.remove(HttpHeaders.Authorization)
        }
        token?.let { bearerAuth(it) }
    }

    override suspend fun send(text: String) = post(ContentType.Text.Plain, text)

    protected suspend fun post(type: ContentType, body: Any) = writes.withLock {
        check(!stopped.value)
        target.options.deadline.run(ConnectionStage.Send) {
            val token = target.freshToken()
            val response = client.post(target.url) {
                configure(token)
                contentType(type)
                setBody(body)
            }
            if (!response.status.isSuccess()) {
                throw ConnectionStageException(ConnectionStage.Send, response.status.value)
            }
        }
    }
}
