package com.spatialworkbench.agentworkbench.streaming

/**
 * Bounded exponential backoff owned by Spatial Workbench.
 *
 * Aether Desk's high-level viewer slot isolates stale callbacks but deliberately does not
 * reconnect after a transport drop, so the workbench applies this policy on top of it.
 */
object AetherReconnectPolicy {
    val RETRY_DELAYS_MS: List<Long> = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)
    val MAX_ATTEMPTS: Int get() = RETRY_DELAYS_MS.size

    /** Returns the delay before [attempt] (zero-based), or null once retries are exhausted. */
    fun delayForAttempt(attempt: Int): Long? = RETRY_DELAYS_MS.getOrNull(attempt)

    /**
     * Applies a completed connection attempt to the retry counter.
     *
     * Only a verified `CONNECTED` callback resets the counter; a successful socket open that never
     * produced a connection must not turn a failing host into an infinite retry loop.
     */
    fun attemptAfterResult(attempt: Int, connected: Boolean): Int =
        if (connected) 0 else attempt.coerceAtLeast(0) + 1

    /** Returns whether the next reconnect is allowed after [attempt] failed attempts. */
    fun canRetry(attempt: Int): Boolean = delayForAttempt(attempt) != null
}
