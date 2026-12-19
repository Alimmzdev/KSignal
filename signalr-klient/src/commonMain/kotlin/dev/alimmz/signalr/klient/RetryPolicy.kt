package dev.alimmz.signalr.klient

/** A full reconnect round can try several transports. The first decision has count zero. */
public data class RetryContext(
    val previousRetryCount: Int,
    val elapsedMs: Long,
    val lastFailure: DisconnectInfo,
)

/** Decide how long to wait before retrying a lost connection. */
public fun interface RetryPolicy {
    /** Return a delay in milliseconds, zero to retry immediately, or null to stop. */
    public fun nextDelayMs(context: RetryContext): Long?

    /** Factories for predefined retry schedules. */
    public companion object {
        /** Four attempts after 0, 2, 10 and 30 seconds, matching signalr_netcore 1.4.4. */
        public fun flutterDefault(): RetryPolicy = delays(0, 2_000, 10_000, 30_000)

        /** Try once per delay, in order, then stop. */
        public fun delays(vararg milliseconds: Long): RetryPolicy {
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
