package dev.alimmz.ksignal

import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException

/** Use Query for browser WebSockets, which do not permit custom headers. */
enum class WebSocketAuthentication { Query, BearerHeader }

enum class HubTransport { WebSockets, LongPolling, ServerSentEvents, Custom }

/** A failed transport startup, before the hub became connected. */
data class TransportFailure(val transport: HubTransport, val error: ConnectionException)

internal class TransportAttempt(val candidates: List<HubTransport>) {
    var endpoint: String? = null
    var stage = ConnectionStage.Connect
    var selected: HubTransport? = null
    var remaining = emptyList<HubTransport>()

    fun select(available: List<HubTransport>): HubTransport {
        val supported = candidates.filter { it in available }
        val choice = checkNotNull(supported.firstOrNull()) { "No compatible transport" }
        selected = choice
        remaining = supported.drop(1)
        return choice
    }
}

enum class ConnectionStage { Connect, Authentication, Negotiation, WebSocket, Handshake, Receive, Send, LongPolling, ServerSentEvents }

open class ConnectionException internal constructor(message: String) : Exception(message) {
    constructor() : this("SignalR connection failed or closed")
}

class ConnectionStageException internal constructor(
    val stage: ConnectionStage,
    val statusCode: Int? = null,
    val serverError: String? = null,
) : ConnectionException("SignalR failure during ${stage.name}" + (statusCode?.let { " (HTTP $it)" } ?: ""))

class ConnectionTimeoutException internal constructor(val stage: ConnectionStage) :
    ConnectionException("SignalR timeout during ${stage.name}")

enum class LogLevel { Debug, Info, Warning }

fun interface DiagnosticLogger {
    fun log(level: LogLevel, message: String)
}

internal inline fun <T> atStage(stage: ConnectionStage, block: () -> T): T {
    try {
        return block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ConnectionException) {
        throw e
    } catch (_: HttpRequestTimeoutException) {
        throw ConnectionTimeoutException(stage)
    } catch (e: ResponseException) {
        throw ConnectionStageException(stage, e.response.status.value)
    } catch (_: Exception) {
        throw ConnectionStageException(stage)
    }
}

internal fun DiagnosticLogger.record(level: LogLevel, message: String) {
    runCatching { log(level, message) }
}
