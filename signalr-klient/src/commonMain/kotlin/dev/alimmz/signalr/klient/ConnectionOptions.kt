package dev.alimmz.signalr.klient

import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException

/** Use Query for browser WebSockets, which do not permit custom headers. */
public enum class WebSocketAuthentication { Query, BearerHeader }

/** Transport selected for a hub session. */
public enum class HubTransport { WebSockets, LongPolling, ServerSentEvents, Custom }

/** A failed transport startup, before the hub became connected. */
public data class TransportFailure(val transport: HubTransport, val error: ConnectionException) {
    override fun toString(): String = "TransportFailure(transport=$transport)"
}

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

/** Operation in progress when a connection error occurred. */
public enum class ConnectionStage { Connect, Authentication, Negotiation, WebSocket, Handshake, Receive, Send, LongPolling, ServerSentEvents }

/** Base exception for hub connection failures. */
public open class ConnectionException internal constructor(message: String) : Exception(message) {
    /** Creates a generic connection failure without endpoint details. */
    public constructor() : this("SignalR connection failed or closed")
}

/** Failure during a specific stage of connection setup or communication. */
public class ConnectionStageException internal constructor(
    /** Operation that failed. */
    public val stage: ConnectionStage,
    /** HTTP status when a response was received. */
    public val statusCode: Int? = null,
    /** Optional untrusted error text from the server. Avoid logging it verbatim. */
    public val serverError: String? = null,
) : ConnectionException("SignalR failure during ${stage.name}" + (statusCode?.let { " (HTTP $it)" } ?: ""))

/** A deadline expired during [stage]. */
public class ConnectionTimeoutException internal constructor(public val stage: ConnectionStage) :
    ConnectionException("SignalR timeout during ${stage.name}")

/** Severity of a diagnostic event. */
public enum class LogLevel { Debug, Info, Warning }

/** Receives diagnostics including message content when explicitly enabled. */
public fun interface DiagnosticLogger {
    /** Handles a diagnostic at the supplied severity. */
    public fun log(level: LogLevel, message: String)
}

internal inline fun <T> atStage(stage: ConnectionStage, block: () -> T): T {
    try {
        return block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: HubClose) {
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
