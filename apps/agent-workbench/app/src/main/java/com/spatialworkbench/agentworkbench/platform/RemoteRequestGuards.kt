package com.spatialworkbench.agentworkbench.platform

import java.util.concurrent.atomic.AtomicLong
/**
 * Single-flight gate for remote A2A tasks sent from the hub UI.
 *
 * The gate reserves a task before any UI state or chat message is written, and only the
 * reservation that still owns the slot may clear it. This avoids check-then-set races when two
 * send callbacks arrive concurrently or when an older request finishes after a newer one starts.
 */
internal class RemoteTaskGate {
    data class Lease(
        val agentId: String,
        val peerRef: String?,
    )

    private val lock = Any()
    private var active: Lease? = null

    fun tryStart(agentId: String, peerRef: String?): Lease? = synchronized(lock) {
        if (active != null) return null
        Lease(agentId.trim(), peerRef?.trim()?.ifEmpty { null }).also { active = it }
    }

    fun isCurrent(lease: Lease): Boolean = synchronized(lock) { active === lease }

    /**
     * Runs [onOwner] while the lease is still held, then releases it. The state update and the
     * release therefore form one atomic ownership hand-off: a new task cannot start between them
     * and overwrite this task's terminal UI state.
     */
    fun finish(lease: Lease, onOwner: () -> Unit): Boolean = synchronized(lock) {
        if (active !== lease) return false
        try {
            onOwner()
            true
        } finally {
            active = null
        }
    }
}

/**
 * Monotonic request generation used by remote-agent discovery so a stale response cannot clear
 * the discovering state or overwrite results from a newer request.
 */
internal class DiscoveryGenerationGuard {
    private val generation = AtomicLong(0L)

    fun issue(): Long = generation.incrementAndGet()

    fun isCurrent(token: Long): Boolean = generation.get() == token
}
