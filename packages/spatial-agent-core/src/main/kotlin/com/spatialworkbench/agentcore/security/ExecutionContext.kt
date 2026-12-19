package com.spatialworkbench.agentcore.security

import java.util.UUID
import java.util.Locale

/**
 * Authenticated origin category for an ACP or A2A tool invocation.
 *
 * Instances of [ExecutionContext] must only be constructed by trusted server-side
 * entrypoints and never deserialized from untrusted client JSON or headers.
 */
enum class CallerKind {
    LOCAL_USER_UI,
    LOCAL_VOICE_REFLEX,
    LOCAL_AGENT,
    SUBAGENT,
    REMOTE_A2A_PEER,
}

/**
 * Server-constructed execution context propagated through the entire tool-calling pipeline.
 */
data class ExecutionContext(
    val traceId: String,
    val taskId: String,
    val contextId: String,
    val callerKind: CallerKind,
    val callerPeerId: String,
    val callerAgentId: String,
    val hopCount: Int = 0,
    val tainted: Boolean = false,
    val idempotencyKey: String? = null,
    val presentedGrantId: String? = null,
) {
    /**
     * True when the caller is a remote A2A peer whose transport identity has not yet been
     * verified by upstream `on_agent_rpc_v2` metadata.
     */
    val isUnverifiedPeer: Boolean
        get() = callerKind == CallerKind.REMOTE_A2A_PEER &&
            (callerPeerId.isBlank() || callerPeerId == UNVERIFIED_PEER_ID)

    companion object {
        const val LOCAL_PEER_ID: String = "local"
        const val UNVERIFIED_PEER_ID: String = "unverified-peer"
        const val DEFAULT_LOCAL_AGENT_ID: String = "xinglan"

        fun newTraceId(): String = "tr_${UUID.randomUUID().toString().replace("-", "")}"

        fun newTaskId(): String = "task_${UUID.randomUUID().toString().replace("-", "").take(12)}"

        fun unverifiedRemotePeer(
            traceId: String = newTraceId(),
            taskId: String = newTaskId(),
            contextId: String = "ctx_${taskId.takeLast(8)}",
            callerAgentId: String = "unknown-remote",
            hopCount: Int = 1,
        ): ExecutionContext = ExecutionContext(
            traceId = traceId,
            taskId = taskId,
            contextId = contextId,
            callerKind = CallerKind.REMOTE_A2A_PEER,
            callerPeerId = UNVERIFIED_PEER_ID,
            callerAgentId = callerAgentId,
            hopCount = hopCount,
            tainted = true,
        )

        fun remotePeer(
            peerId: String,
            callerAgentId: String = "remote-agent",
            traceId: String = newTraceId(),
            taskId: String = newTaskId(),
            contextId: String = "ctx_${taskId.takeLast(8)}",
            hopCount: Int = 1,
            tainted: Boolean = true,
            presentedGrantId: String? = null,
        ): ExecutionContext = ExecutionContext(
            traceId = traceId,
            taskId = taskId,
            contextId = contextId,
            callerKind = CallerKind.REMOTE_A2A_PEER,
            callerPeerId = peerId.trim().ifEmpty { UNVERIFIED_PEER_ID },
            callerAgentId = callerAgentId,
            hopCount = hopCount,
            tainted = tainted,
            presentedGrantId = presentedGrantId,
        )

        fun localAgent(
            callerAgentId: String = DEFAULT_LOCAL_AGENT_ID,
            traceId: String = newTraceId(),
            taskId: String = newTaskId(),
            contextId: String = "ctx_${taskId.takeLast(8)}",
            tainted: Boolean = false,
            presentedGrantId: String? = null,
        ): ExecutionContext = ExecutionContext(
            traceId = traceId,
            taskId = taskId,
            contextId = contextId,
            callerKind = CallerKind.LOCAL_AGENT,
            callerPeerId = LOCAL_PEER_ID,
            callerAgentId = callerAgentId,
            hopCount = 0,
            tainted = tainted,
            presentedGrantId = presentedGrantId,
        )

        fun localUserUi(
            traceId: String = newTraceId(),
            taskId: String = newTaskId(),
            contextId: String = "ctx_${taskId.takeLast(8)}",
            presentedGrantId: String? = null,
        ): ExecutionContext = ExecutionContext(
            traceId = traceId,
            taskId = taskId,
            contextId = contextId,
            callerKind = CallerKind.LOCAL_USER_UI,
            callerPeerId = LOCAL_PEER_ID,
            callerAgentId = "local-ui",
            hopCount = 0,
            tainted = false,
            presentedGrantId = presentedGrantId,
        )

        fun localVoiceReflex(
            traceId: String = newTraceId(),
            taskId: String = newTaskId(),
            contextId: String = "ctx_${taskId.takeLast(8)}",
        ): ExecutionContext = ExecutionContext(
            traceId = traceId,
            taskId = taskId,
            contextId = contextId,
            callerKind = CallerKind.LOCAL_VOICE_REFLEX,
            callerPeerId = LOCAL_PEER_ID,
            callerAgentId = "voice-reflex",
            hopCount = 0,
            tainted = false,
        )

        fun subagent(
            callerAgentId: String = "subagent",
            traceId: String = newTraceId(),
            taskId: String = newTaskId(),
            contextId: String = "ctx_${taskId.takeLast(8)}",
            hopCount: Int = 1,
            tainted: Boolean = false,
        ): ExecutionContext = ExecutionContext(
            traceId = traceId,
            taskId = taskId,
            contextId = contextId,
            callerKind = CallerKind.SUBAGENT,
            callerPeerId = LOCAL_PEER_ID,
            callerAgentId = callerAgentId,
            hopCount = hopCount,
            tainted = tainted,
        )
    }
}

/**
 * Canonical A2A / HITL JSON-RPC 2.0 error codes aligned with AetherDesk HITL-01 T+0 freeze.
 */
object A2aHitlErrorCodes {
    const val FORBIDDEN: Int = -32003
    const val APPROVAL_REQUIRED: Int = -32005
    const val APPROVAL_DENIED: Int = -32006
    const val APPROVAL_EXPIRED: Int = -32007
    const val AUDIT_SINK_UNAVAILABLE: Int = -32008
    const val REQUEST_CANCELED_OR_TIMED_OUT: Int = -32009
    const val UPSTREAM_OR_CALLBACK_ERROR: Int = -32010
    const val APPROVAL_BYPASS_REJECTED: Int = -32011

    fun forPolicyOrApprovalError(errorCode: String?): Int = when (errorCode) {
        "APPROVAL_REQUIRED" -> APPROVAL_REQUIRED
        "APPROVAL_DENIED" -> APPROVAL_DENIED
        "APPROVAL_EXPIRED" -> APPROVAL_EXPIRED
        "AUDIT_WRITE_FAILED", "AUDIT_SINK_UNAVAILABLE" -> AUDIT_SINK_UNAVAILABLE
        "APPROVAL_CANCELED", "TASK_CANCELED" -> REQUEST_CANCELED_OR_TIMED_OUT
        "APPROVAL_BINDING_MISMATCH",
        "APPROVAL_ALREADY_CONSUMED",
        "APPROVAL_NONCE_MISMATCH",
        "APPROVAL_NOT_FOUND",
        "APPROVAL_NOT_APPROVED",
        "APPROVAL_BYPASS_REJECTED",
        "CALLER_CONTEXT_MISSING",
        "INVALID_TOOL_NAME",
        "ACP_EXECUTOR_NOT_CONFIGURED",
        "VOICE_APPROVAL_FORBIDDEN",
        "APPROVAL_CHANNEL_FORBIDDEN",
        "INVALID_APPROVER_TOKEN",
        -> APPROVAL_BYPASS_REJECTED
        else -> FORBIDDEN
    }
}

/**
 * Strict ACP tool-name normalizer shared across `spatial-agent-core` and `spatial-acp`.
 *
 * Trims surrounding whitespace, converts ASCII letters to lowercase, maps `__` wire
 * separators to `.`, and rejects unexpected characters, empty strings, or malformed dots.
 */
object AcpToolNameNormalizer {
    private val ALLOWED_CHARS = Regex("^[a-z0-9._]+$")

    fun normalize(raw: String): String? {
        val trimmed = raw.trim().lowercase(Locale.ROOT)
        if (trimmed.isEmpty() || trimmed.length > 96) return null
        if (!ALLOWED_CHARS.matches(trimmed)) return null
        if (trimmed.contains("___") || trimmed.contains("..")) return null
        val mapped = trimmed.replace("__", ".")
        if (mapped.startsWith('.') || mapped.endsWith('.') || mapped.contains("..")) return null
        return mapped
    }
}
