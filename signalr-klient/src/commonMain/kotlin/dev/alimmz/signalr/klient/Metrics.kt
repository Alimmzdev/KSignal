package dev.alimmz.signalr.klient

import kotlinx.coroutines.flow.*

/** Per-hub lifetime counters. Bytes include SignalR framing and exclude HTTP and WebSocket overhead. */
public data class HubMetrics(
    /** Outbound framed bytes. */
    val bytesSent: Long = 0,
    /** Inbound framed bytes. */
    val bytesReceived: Long = 0,
    /** Outbound message count. */
    val messagesSent: Long = 0,
    /** Inbound message count. */
    val messagesReceived: Long = 0,
    /** Attempts to restore a lost connection. */
    val reconnectAttempts: Long = 0,
    /** Completed reconnects. */
    val reconnects: Long = 0,
    /** Resumed stateful sessions. */
    val statefulResumes: Long = 0,
    /** Calls still awaiting completion. */
    val activeCalls: Int = 0,
    /** Calls completed successfully. */
    val successfulCalls: Long = 0,
    /** Calls that ended in failure. */
    val failedCalls: Long = 0,
    /** Calls cancelled by the caller. */
    val cancelledCalls: Long = 0,
    /** Calls whose deadlines expired. */
    val timedOutCalls: Long = 0,
    /** Most recent call duration in microseconds, if measured. */
    val lastCallDurationUs: Long? = null,
    /** Total connection failures. */
    val connectionFailures: Long = 0,
    /** Most recent failure stage, when known. */
    val lastFailureStage: ConnectionStage? = null,
    /** Most recent recorded HTTP status, when available. */
    val lastHttpStatus: Int? = null,
)

// Count UTF-8 bytes without allocating an encoded copy of every text frame.
internal fun String.utf8Size(): Long {
    var bytes = 0L
    var i = 0
    while (i < length) {
        val c = this[i++]
        bytes += when {
            c.code < 128 -> 1
            c.code < 2048 -> 2
            c.isHighSurrogate() && i < length && this[i].isLowSurrogate() -> { i++; 4 }
            else -> 3
        }
    }
    return bytes
}

internal class MeteredSession(
    private val source: TransportSession,
    private val stats: MutableStateFlow<HubMetrics>,
) : TransportSession by source {
    private fun sent(bytes: Long) = stats.update {
        it.copy(bytesSent = it.bytesSent + bytes, messagesSent = it.messagesSent + 1)
    }

    override suspend fun send(text: String) {
        source.send(text)
        sent(text.utf8Size())
    }

    override suspend fun sendBinary(bytes: ByteArray) {
        source.sendBinary(bytes)
        sent(bytes.size.toLong())
    }

    override suspend fun read() = source.read().also { text ->
        val size = text.utf8Size()
        stats.update { it.copy(bytesReceived = it.bytesReceived + size) }
    }

    override suspend fun readBytes() = source.readBytes().also { bytes ->
        stats.update { it.copy(bytesReceived = it.bytesReceived + bytes.size) }
    }
}
