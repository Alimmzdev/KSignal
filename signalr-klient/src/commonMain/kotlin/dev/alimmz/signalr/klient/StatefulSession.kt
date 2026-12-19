package dev.alimmz.signalr.klient

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** The stateful reconnect buffer cannot retain another unacknowledged message. */
public class ReplayBufferFullException internal constructor() :
    ConnectionException("Stateful reconnect buffer is full")

private fun control(type: Int, id: Long) = buildJsonObject {
    put("type", type)
    put("sequenceId", id)
}

/** One logical connection. Only the reader switches sockets and advances incoming IDs. */
internal class StatefulSession(
    first: TransportSession,
    private val binary: Boolean,
    private val limit: Int,
    private val reopen: suspend () -> TransportSession,
) : TransportSession by first {
    private var current = first
    private var instrument: (TransportSession) -> TransportSession = { it }

    fun observeSessions(wrap: (TransportSession) -> TransportSession) {
        instrument = wrap
        current = wrap(current)
    }

    override suspend fun send(text: String) = current.send(text)
    private val writes = Mutex()
    private val pending = ArrayDeque<ByteArray>()
    private var buffered = 0
    private var sent = 0L
    private var received = 0L
    private var next = 1L
    private var closed = false

    override suspend fun read() = current.read()
    override suspend fun readBytes() = current.readBytes()
    override fun shutdown() = current.shutdown()
    override suspend fun close() {
        shutdown()
        writes.withLock {
            closed = true
            current.shutdown()
            pending.clear()
        }
    }

    private fun encode(message: JsonObject) = if (binary) encodeHubMessage(message)
        else (message.toString() + RS).encodeToByteArray()

    private suspend fun sendFrame(bytes: ByteArray) {
        if (binary) current.sendBinary(bytes) else current.send(bytes.decodeToString())
    }

    suspend fun write(message: JsonObject) = writes.withLock {
        if (closed) throw ConnectionException()
        val bytes = encode(message)
        if (message.getValue("type").jsonPrimitive.int in 1..5) {
            if (bytes.size > limit - buffered) throw ReplayBufferFullException()
            pending.addLast(bytes)
            buffered += bytes.size
            sent++
        }
        try {
            sendFrame(bytes)
        } catch (e: Exception) {
            // Wake the reader. A queued message keeps its ID until acknowledged.
            current.shutdown()
            currentCoroutineContext().ensureActive()
        }
    }

    suspend fun recover() = writes.withLock {
        check(!closed)
        current.shutdown()
        current = instrument(reopen())
        sendFrame(encode(control(9, sent - pending.size + 1)))
        for (bytes in pending) sendFrame(bytes)
    }

    suspend fun accept(message: JsonObject): Boolean {
        val type = message.getValue("type").jsonPrimitive.int
        when (type) {
            8 -> writes.withLock {
                val ack = message.getValue("sequenceId").jsonPrimitive.long
                require(ack in 0..sent)
                while (sent - pending.size < ack) buffered -= pending.removeFirst().size
            }
            9 -> {
                val start = message.getValue("sequenceId").jsonPrimitive.long
                require(start in 1..received + 1)
                next = start
            }
            in 1..5 -> {
                val id = next++
                if (id <= received) {
                    acknowledge()
                    return false
                }
                received = id
                return true
            }
            else -> return true
        }
        return false
    }

    suspend fun acknowledge() = write(control(8, received))
}
