package dev.alimmz.signalr.klient

import kotlin.math.pow
import kotlin.random.Random
import kotlinx.serialization.json.*

internal const val RS = '\u001e'
internal const val HANDSHAKE = """{"protocol":"json","version":1}"""
internal const val PING = """{"type":6}"""

internal class Framer {
    private val partial = StringBuilder()
    fun feed(chunk: String): List<String> = buildList {
        var start = 0
        while (start < chunk.length) {
            val end = chunk.indexOf(RS, start).let { if (it < 0) chunk.length else it }
            require(end - start <= 1_048_576 - partial.length)
            if (end == chunk.length) {
                partial.appendRange(chunk, start, end)
                break
            }
            if (partial.isEmpty()) add(chunk.substring(start, end))
            else {
                partial.appendRange(chunk, start, end)
                add(partial.toString())
                partial.clear()
            }
            start = end + 1
        }
    }
}

internal fun invocation(
    target: String,
    args: List<JsonElement>,
    id: String?,
    streaming: Boolean = false,
    uploadIds: List<String> = emptyList(),
) = buildJsonObject {
    put("type", if (streaming) 4 else 1)
    put("target", target)
    put("arguments", JsonArray(args))
    if (uploadIds.isNotEmpty()) putJsonArray("streamIds") { uploadIds.forEach { add(it) } }
    if (id != null) put("invocationId", id)
}

/** Exponential retry schedule with jitter. */
public class Backoff(
    private val initialMs: Long = 1000,
    private val maxMs: Long = 30000,
    private val jitter: Double = 0.25,
) : RetryPolicy {
    override fun nextDelayMs(context: RetryContext): Long = delayMs(context.previousRetryCount)

    init {
        require(initialMs in 1..maxMs && jitter in 0.0..1.0)
    }

    /** Compute the wait in milliseconds for this retry attempt. */
    public fun delayMs(attempt: Int): Long {
        require(attempt >= 0)
        val base = (initialMs * 2.0.pow(attempt)).coerceAtMost(maxMs.toDouble())
        return (base * (1 - Random.nextDouble() * jitter)).toLong().coerceAtLeast(1)
    }
}

/** Lifecycle states exposed by [HubConnection.state]. */
public enum class HubState { Disconnected, Connecting, Connected, Reconnecting, Disconnecting }

/** Sink for connection log messages. */
public fun interface Logger {
    /** Receive one log message. */
    public fun log(message: String)
}

/** The server returned an error completion. Treat [serverError] as untrusted. */
public class CompletionException(public val serverError: String) : Exception("Hub invocation failed")
internal class HubClose(val retry: Boolean, val reason: String?) : Exception()

internal fun cancelInvocation(id: String) = buildJsonObject {
    put("type", 5)
    put("invocationId", id)
}

/** A stream consumer fell behind and exhausted its receive buffer. */
public class StreamBufferOverflowException internal constructor() :
    Exception("SignalR stream exceeded its 256-item buffer")

internal fun uploadItem(id: String, item: JsonElement) = buildJsonObject {
    put("type", 2)
    put("invocationId", id)
    put("item", item)
}

internal fun uploadCompletion(id: String, failed: Boolean = false) = buildJsonObject {
    put("type", 3)
    put("invocationId", id)
    if (failed) put("error", "Client upload interrupted")
}
