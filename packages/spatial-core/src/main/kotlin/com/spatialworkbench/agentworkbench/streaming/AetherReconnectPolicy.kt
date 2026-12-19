package com.spatialworkbench.agentworkbench.streaming

/**
 * Bounded retry state surfaced to the PICO stream window.
 *
 * [attempt] is the number of reconnect attempts already recorded. [nextRetryInMs] is the
 * delay before the next attempt while [isRetrying] is true.
 */
data class AetherReconnectState(
    val isRetrying: Boolean = false,
    val attempt: Int = 0,
    val maxAttempts: Int = AetherReconnectPolicy.MAX_ATTEMPTS,
    val nextRetryInMs: Long = 0L,
    val lastError: String? = null,
) {
    val hasExhaustedRetries: Boolean
        get() = !isRetrying && attempt >= maxAttempts && !lastError.isNullOrBlank()
}

/**
 * Bounded exponential backoff owned by Spatial Workbench.
 *
 * Aether Desk's high-level viewer slot isolates stale callbacks and surfaces terminal errors
 * but deliberately does not reconnect after a transport drop, so the workbench applies this
 * single host policy on top of it. A normal disconnect gets three reconnect attempts with
 * `1s / 2s / 4s` delays; manual disconnect and explicit lifecycle teardown never retry.
 */
object AetherReconnectPolicy {
    val RETRY_DELAYS_MS: List<Long> = listOf(1_000L, 2_000L, 4_000L)
    val MAX_ATTEMPTS: Int get() = RETRY_DELAYS_MS.size

    /**
     * Returns the delay before [attempt] (zero-based), or null once attempts are exhausted.
     */
    fun delayForAttempt(attempt: Int): Long? = RETRY_DELAYS_MS.getOrNull(attempt)

    /** Returns whether the next reconnect is allowed after [attempt] failed attempts. */
    fun canRetry(attempt: Int): Boolean = delayForAttempt(attempt) != null

    /**
     * Applies a completed connection attempt to the retry counter.
     *
     * Only a verified connected result resets the counter; a socket open that never produced a
     * connection must not turn a failing host into an infinite retry loop.
     */
    fun attemptAfterResult(attempt: Int, connected: Boolean): Int =
        if (connected) 0 else attempt.coerceAtLeast(0) + 1

    fun shouldRetry(attempt: Int, manualDisconnect: Boolean = false): Boolean =
        !manualDisconnect && canRetry(attempt)

    fun delayMsForAttempt(attempt: Int): Long =
        RETRY_DELAYS_MS.getOrElse(attempt.coerceAtLeast(0)) { RETRY_DELAYS_MS.last() }

    fun nextAttempt(currentAttempt: Int, manualDisconnect: Boolean = false): Int? =
        if (shouldRetry(currentAttempt, manualDisconnect)) currentAttempt + 1 else null

    fun retryingState(attempt: Int, lastError: String?): AetherReconnectState =
        AetherReconnectState(
            isRetrying = true,
            attempt = attempt.coerceIn(1, MAX_ATTEMPTS),
            nextRetryInMs = delayMsForAttempt(attempt - 1),
            lastError = lastError?.trim()?.ifEmpty { null },
        )

    fun exhaustedState(lastError: String?): AetherReconnectState =
        AetherReconnectState(
            isRetrying = false,
            attempt = MAX_ATTEMPTS,
            nextRetryInMs = 0L,
            lastError = lastError?.trim()?.ifEmpty { null },
        )

    fun idleState(lastError: String? = null): AetherReconnectState =
        AetherReconnectState(
            isRetrying = false,
            attempt = 0,
            nextRetryInMs = 0L,
            lastError = lastError?.trim()?.ifEmpty { null },
        )
}
