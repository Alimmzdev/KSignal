package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** HTTP transports serialize POSTs so concurrent hub calls retain wire order. */
internal abstract class HttpTransport(
    protected val client: HttpClient,
    protected val target: Destination,
    override val connectionId: String?,
) : TransportSession {
    private val writes = Mutex()
    protected val stopped = MutableStateFlow(false)

    protected fun HttpRequestBuilder.configure() {
        expectSuccess = false
        target.token?.let {
            url.parameters.remove("access_token")
            bearerAuth(it)
        }
    }

    override suspend fun send(text: String) = post(ContentType.Text.Plain, text)

    protected suspend fun post(type: ContentType, body: Any) = writes.withLock {
        check(!stopped.value)
        atStage(ConnectionStage.Send) {
            val response = client.post(target.url) {
                configure()
                contentType(type)
                setBody(body)
            }
            if (!response.status.isSuccess()) {
                throw ConnectionStageException(ConnectionStage.Send, response.status.value)
            }
        }
    }
}
