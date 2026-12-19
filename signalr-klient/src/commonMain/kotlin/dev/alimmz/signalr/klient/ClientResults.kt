package dev.alimmz.signalr.klient

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

/** Only throw this for text that is safe to send to the remote hub. */
public class ClientResultException(public val publicMessage: String) : Exception("Client rejected the invocation") {
    init { require(publicMessage.isNotBlank()) }
}

/** The server did not complete the invocation within [timeoutMs] milliseconds. */
public class InvocationTimeoutException(public val timeoutMs: Long) : Exception("Hub invocation exceeded $timeoutMs ms")

/** Handle for removing a client result handler. */
public class ResultRegistration internal constructor(private val remove: () -> Unit) {
    /** Stop accepting new requests. Calls already dispatched can finish. */
    public fun dispose(): Unit = remove()
}

internal typealias ResultHandler = suspend (JsonArray) -> JsonElement?

internal class ResultRegistry {
    private val handlers = MutableStateFlow<Map<String, ResultHandler>>(emptyMap())

    fun register(target: String, handler: ResultHandler): ResultRegistration {
        require(target.isNotBlank())
        val key = target.lowercase()
        handlers.update {
            require(key !in it) { "A result handler is already registered for this target" }
            it + (key to handler)
        }
        return ResultRegistration {
            handlers.update { if (it[key] === handler) it - key else it }
        }
    }

    fun find(target: String) = handlers.value[target.lowercase()]
}

// Incoming IDs belong to the server. They can overlap outgoing calls and streams.
internal class ClientRequests(
    private val scope: CoroutineScope,
    private val registry: ResultRegistry,
    private val timeoutMs: Long?,
    private val send: suspend (JsonObject) -> Unit,
) {
    private val running = MutableStateFlow<Map<String, Job>>(emptyMap())

    suspend fun dispatch(id: String, message: JsonObject) {
        check(id !in running.value) { "Duplicate client invocation ID" }
        if (running.value.size >= 64) {
            send(completion(id, error = "Client is busy"))
            return
        }
        val handler = registry.find(message.getValue("target").jsonPrimitive.content)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val response = try {
                when {
                    handler == null -> completion(id, error = "No client result handler registered")
                    timeoutMs == null -> completion(id, handler(message.getValue("arguments").jsonArray))
                    else -> withTimeoutOrNull(timeoutMs) {
                        completion(id, handler(message.getValue("arguments").jsonArray))
                    } ?: completion(id, error = "Client handler timed out")
                }
            } catch (e: ClientResultException) {
                completion(id, error = e.publicMessage)
            } catch (_: Exception) {
                completion(id, error = "Client handler failed")
            }
            ensureActive()
            send(response)
        }
        running.update { it + (id to job) }
        job.invokeOnCompletion { running.update { it - id } }
        job.start()
    }

    fun cancel(id: String) {
        running.value[id]?.cancel()
    }

    private fun completion(id: String, result: JsonElement? = null, error: String? = null) =
        buildJsonObject {
            put("type", 3)
            put("invocationId", id)
            if (error != null) put("error", error)
            else if (result != null) put("result", result)
        }
}
