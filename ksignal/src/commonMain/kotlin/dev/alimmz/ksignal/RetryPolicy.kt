package dev.alimmz.ksignal

/** A full reconnect round can try several transports. The first decision has count zero. */
data class RetryContext(
    val previousRetryCount: Int,
    val elapsedMs: Long,
    val lastFailure: DisconnectInfo,
)

fun interface RetryPolicy {
    /** Return a delay in milliseconds, zero to retry immediately, or null to stop. */
    fun nextDelayMs(context: RetryContext): Long?

    companion object {
        /** Try once per delay, in order, then stop. */
        fun delays(vararg milliseconds: Long): RetryPolicy {
            require(milliseconds.all { it >= 0 })
            val schedule = milliseconds.copyOf()
            return RetryPolicy { schedule.getOrNull(it.previousRetryCount) }
        }
    }
}

internal fun RetryPolicy.limitedTo(maxAttempts: Int): RetryPolicy {
    require(maxAttempts >= 0)
    return RetryPolicy { if (it.previousRetryCount >= maxAttempts) null else nextDelayMs(it) }
}
