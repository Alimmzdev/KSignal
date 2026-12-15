package dev.alimmz.ksignal

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class DisconnectCause { Stopped, ServerClose, Timeout, ConnectionLost }

data class DisconnectInfo(
    val cause: DisconnectCause,
    val connectionId: String?,
    val serverError: String? = null,
    val failure: ConnectionException? = null,
)

internal class Lifecycle {
    val reconnecting = mutableListOf<suspend HubConnection.(DisconnectInfo) -> Unit>()
    val reconnected = mutableListOf<suspend HubConnection.() -> Unit>()
    val closed = mutableListOf<suspend HubConnection.(DisconnectInfo) -> Unit>()

    fun snapshot() = Lifecycle().also {
        it.reconnecting.addAll(reconnecting)
        it.reconnected.addAll(reconnected)
        it.closed.addAll(closed)
    }
}

internal suspend fun <T> List<T>.notifyEach(logger: Logger, call: suspend (T) -> Unit) {
    for (handler in this) {
        currentCoroutineContext().ensureActive()
        try {
            call(handler)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            runCatching { logger.log("Lifecycle callback failed") }
        }
    }
}
