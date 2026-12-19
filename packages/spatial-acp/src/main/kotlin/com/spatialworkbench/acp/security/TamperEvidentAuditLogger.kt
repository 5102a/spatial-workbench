package com.spatialworkbench.acp.security

import com.spatialworkbench.acp.AcpEffectClass
import com.spatialworkbench.acp.CallerKind
import com.spatialworkbench.acp.RiskTier
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque

data class AuditEventInput(
    val traceId: String,
    val taskId: String,
    val contextId: String,
    val approvalId: String? = null,
    val callerKind: CallerKind,
    val callerPeerId: String,
    val callerAgentId: String,
    val tainted: Boolean,
    val toolName: String,
    val effect: AcpEffectClass,
    val risk: RiskTier,
    val decision: String,
    val reasonCode: String,
    val canonicalArgsSha256: String,
    val argsPreviewRedacted: String,
    val outcome: String,
    val durationMs: Long = 0L,
    val errorCode: String? = null,
)

data class AuditEvent(
    val seq: Long,
    val timestampUnixMs: Long,
    val schemaVersion: String = "1.0",
    val traceId: String,
    val taskId: String,
    val contextId: String,
    val approvalId: String?,
    val callerKind: String,
    val callerPeerId: String,
    val callerAgentId: String,
    val tainted: Boolean,
    val toolName: String,
    val effect: String,
    val risk: String,
    val decision: String,
    val reasonCode: String,
    val canonicalArgsSha256: String,
    val argsPreviewRedacted: String,
    val outcome: String,
    val durationMs: Long,
    val errorCode: String?,
    val prevHash: String,
    val entryHash: String,
) {
    fun toJsonObject(): JsonObject = jsonObject {
        put("seq", seq)
        put("timestamp_unix_ms", timestampUnixMs)
        put("schema_version", schemaVersion)
        put("trace_id", traceId)
        put("task_id", taskId)
        put("context_id", contextId)
        if (approvalId != null) put("approval_id", approvalId)
        put("caller_kind", callerKind)
        put("caller_peer_id", callerPeerId)
        put("caller_agent_id", callerAgentId)
        put("tainted", tainted)
        put("tool_name", toolName)
        put("effect", effect)
        put("risk", risk)
        put("decision", decision)
        put("reason_code", reasonCode)
        put("canonical_args_sha256", canonicalArgsSha256)
        put("args_preview_redacted", argsPreviewRedacted)
        put("outcome", outcome)
        put("duration_ms", durationMs)
        if (errorCode != null) put("error_code", errorCode)
        put("prev_hash", prevHash)
        put("entry_hash", entryHash)
    }
}

data class AuditChainVerificationResult(
    val valid: Boolean,
    val checkedCount: Int,
    val failedLineIndex: Int? = null,
    val reason: String? = null,
    val tailHash: String = TamperEvidentAuditLogger.GENESIS_PREV_HASH,
)

interface AuditLogSink {
    fun append(line: String, forceFlush: Boolean)
    fun readLines(): List<String>
}

class InMemoryAuditSink : AuditLogSink {
    private val lock = Any()
    private val lines = ArrayList<String>()

    override fun append(line: String, forceFlush: Boolean) {
        synchronized(lock) { lines += line }
    }

    override fun readLines(): List<String> = synchronized(lock) { lines.toList() }

    /** Helper for integrity tests simulating tampering on persisted JSONL lines. */
    fun replaceLineForTest(index: Int, newLine: String) {
        synchronized(lock) { lines[index] = newLine }
    }

    fun removeLineForTest(index: Int) {
        synchronized(lock) { lines.removeAt(index) }
    }
}

/**
 * Append-only JSONL file sink with shard rotation at [maxShardBytes] (default 4 MiB)
 * and optional fsync for security-critical events.
 */
class FileAuditSink(
    private val activeFile: File,
    private val maxShardBytes: Long = 4L * 1024L * 1024L,
    private val maxShards: Int = 8,
) : AuditLogSink {
    private val lock = Any()
    private val dateFmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    override fun append(line: String, forceFlush: Boolean) {
        synchronized(lock) {
            val parent = activeFile.parentFile
            if (parent != null && !parent.exists()) {
                if (!parent.mkdirs()) {
                    throw java.io.IOException("Failed to create audit directory: ${parent.path}")
                }
            }
            val bytes = (line + "\n").toByteArray(StandardCharsets.UTF_8)
            if (activeFile.exists() && activeFile.length() + bytes.size > maxShardBytes) {
                rotateLocked()
            }
            FileOutputStream(activeFile, true).use { fos ->
                fos.write(bytes)
                fos.flush()
                if (forceFlush) {
                    fos.fd.sync()
                }
            }
        }
    }

    override fun readLines(): List<String> = synchronized(lock) {
        if (!activeFile.exists()) return emptyList()
        activeFile.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
    }

    private fun rotateLocked() {
        val dir = activeFile.parentFile ?: return
        val rotatedName = "audit-${dateFmt.format(Instant.now())}-${System.nanoTime()}.jsonl"
        val rotated = File(dir, rotatedName)
        if (!activeFile.renameTo(rotated)) {
            throw java.io.IOException("Failed to rotate audit file to ${rotated.name}")
        }
        val shards = dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (shards.size > maxShards) {
            shards.take(shards.size - maxShards).forEach { it.delete() }
        }
    }
}

/**
 * Tamper-evident audit logger with SHA-256 hash chaining, centralized redaction,
 * and fail-closed write semantics for T2/T3 and approval lifecycle events.
 */
class TamperEvidentAuditLogger(
    private val sink: AuditLogSink = InMemoryAuditSink(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fallbackBufferLimit: Int = 128,
) {
    private val lock = Any()
    private var nextSeq: Long = 1L
    private var prevHash: String = GENESIS_PREV_HASH
    private val fallbackBuffer = ArrayDeque<AuditEvent>()
    private var degradedWriteFailures: Long = 0L

    fun degradedFailureCount(): Long = synchronized(lock) { degradedWriteFailures }

    fun snapshotFallbackBuffer(): List<AuditEvent> = synchronized(lock) { fallbackBuffer.toList() }

    /**
     * Record an audit event.
     *
     * When [failClosed] is true (default for T2/T3 and approval/deny events), any sink write
     * failure leaves `seq`/`prevHash` untouched and returns [Result.failure] so the caller
     * aborts tool execution before side effects occur.
     */
    fun record(
        input: AuditEventInput,
        failClosed: Boolean = shouldFailClosed(input),
        forceFlush: Boolean = failClosed,
    ): Result<AuditEvent> = synchronized(lock) {
        val safeTraceId = SensitiveRedactor.redactText(input.traceId, 128)
        val safeTaskId = SensitiveRedactor.redactText(input.taskId, 128)
        val safeContextId = SensitiveRedactor.redactText(input.contextId, 128)
        val safeApprovalId = input.approvalId?.let { SensitiveRedactor.redactText(it, 128) }
        val safePeerId = SensitiveRedactor.redactText(input.callerPeerId, 128)
        val safeAgentId = SensitiveRedactor.redactText(input.callerAgentId, 128)
        val safeTool = SensitiveRedactor.redactText(input.toolName, 128)
        val safeReason = SensitiveRedactor.redactText(input.reasonCode, 128)
        val safeError = input.errorCode?.let { SensitiveRedactor.redactText(it, 256) }
        val safePreview = SensitiveRedactor.redactText(
            input.argsPreviewRedacted,
            SensitiveRedactor.DEFAULT_MAX_PREVIEW_CHARS,
        )

        val seq = nextSeq
        val ts = clock()
        val prev = prevHash

        val withoutHash = jsonObject {
            put("seq", seq)
            put("timestamp_unix_ms", ts)
            put("schema_version", "1.0")
            put("trace_id", safeTraceId)
            put("task_id", safeTaskId)
            put("context_id", safeContextId)
            if (safeApprovalId != null) put("approval_id", safeApprovalId)
            put("caller_kind", input.callerKind.name)
            put("caller_peer_id", safePeerId)
            put("caller_agent_id", safeAgentId)
            put("tainted", input.tainted)
            put("tool_name", safeTool)
            put("effect", input.effect.wireId)
            put("risk", input.risk.wireId)
            put("decision", input.decision)
            put("reason_code", safeReason)
            put("canonical_args_sha256", input.canonicalArgsSha256)
            put("args_preview_redacted", safePreview)
            put("outcome", input.outcome)
            put("duration_ms", input.durationMs.coerceAtLeast(0L))
            if (safeError != null) put("error_code", safeError)
            put("prev_hash", prev)
        }
        val entryHash = computeEntryHash(prev, withoutHash)
        val event = AuditEvent(
            seq = seq,
            timestampUnixMs = ts,
            traceId = safeTraceId,
            taskId = safeTaskId,
            contextId = safeContextId,
            approvalId = safeApprovalId,
            callerKind = input.callerKind.name,
            callerPeerId = safePeerId,
            callerAgentId = safeAgentId,
            tainted = input.tainted,
            toolName = safeTool,
            effect = input.effect.wireId,
            risk = input.risk.wireId,
            decision = input.decision,
            reasonCode = safeReason,
            canonicalArgsSha256 = input.canonicalArgsSha256,
            argsPreviewRedacted = safePreview,
            outcome = input.outcome,
            durationMs = input.durationMs.coerceAtLeast(0L),
            errorCode = safeError,
            prevHash = prev,
            entryHash = entryHash,
        )
        val line = CanonicalJsonHasher.canonicalJson(event.toJsonObject())
        return@synchronized try {
            sink.append(line, forceFlush = forceFlush)
            nextSeq = seq + 1L
            prevHash = entryHash
            Result.success(event)
        } catch (err: Throwable) {
            if (failClosed) {
                Result.failure(err)
            } else {
                degradedWriteFailures++
                if (fallbackBuffer.size >= fallbackBufferLimit) {
                    fallbackBuffer.removeFirst()
                }
                fallbackBuffer.addLast(event)
                Result.success(event)
            }
        }
    }

    fun readLines(): List<String> = sink.readLines()

    fun verifyAuditChain(
        lines: List<String> = sink.readLines(),
        expectedInitialPrevHash: String = GENESIS_PREV_HASH,
        expectedInitialSeq: Long = 1L,
    ): AuditChainVerificationResult {
        var expectedPrev = expectedInitialPrevHash
        var expectedSeq = expectedInitialSeq
        lines.forEachIndexed { idx, line ->
            val obj = runCatching { MiniJson.parseObject(line) }.getOrElse { err ->
                return AuditChainVerificationResult(
                    valid = false,
                    checkedCount = idx,
                    failedLineIndex = idx,
                    reason = "MALFORMED_JSON: ${err.message}",
                    tailHash = expectedPrev,
                )
            }
            val seq = obj["seq"]?.let { (it as? com.spatialworkbench.agentcore.json.JsonNumber)?.asLong() }
            if (seq == null || seq != expectedSeq) {
                return AuditChainVerificationResult(
                    valid = false,
                    checkedCount = idx,
                    failedLineIndex = idx,
                    reason = "SEQ_MISMATCH: expected=$expectedSeq actual=$seq",
                    tailHash = expectedPrev,
                )
            }
            val storedPrev = obj.str("prev_hash").orEmpty()
            if (!CanonicalJsonHasher.constantTimeEquals(storedPrev, expectedPrev)) {
                return AuditChainVerificationResult(
                    valid = false,
                    checkedCount = idx,
                    failedLineIndex = idx,
                    reason = "PREV_HASH_MISMATCH",
                    tailHash = expectedPrev,
                )
            }
            val storedHash = obj.str("entry_hash").orEmpty()
            if (storedHash.length != 64) {
                return AuditChainVerificationResult(
                    valid = false,
                    checkedCount = idx,
                    failedLineIndex = idx,
                    reason = "ENTRY_HASH_MISSING",
                    tailHash = expectedPrev,
                )
            }
            val withoutHash = JsonObject(obj.fields.filterKeys { it != "entry_hash" })
            val computed = computeEntryHash(storedPrev, withoutHash)
            if (!CanonicalJsonHasher.constantTimeEquals(computed, storedHash)) {
                return AuditChainVerificationResult(
                    valid = false,
                    checkedCount = idx,
                    failedLineIndex = idx,
                    reason = "ENTRY_HASH_MISMATCH",
                    tailHash = expectedPrev,
                )
            }
            expectedPrev = storedHash
            expectedSeq++
        }
        return AuditChainVerificationResult(
            valid = true,
            checkedCount = lines.size,
            tailHash = expectedPrev,
        )
    }

    companion object {
        val GENESIS_PREV_HASH: String = "0".repeat(64)

        fun computeEntryHash(prevHash: String, payloadWithoutEntryHash: JsonObject): String =
            CanonicalJsonHasher.sha256Hex(
                prevHash + "\n" + CanonicalJsonHasher.canonicalJson(payloadWithoutEntryHash),
            )

        fun shouldFailClosed(input: AuditEventInput): Boolean =
            input.risk == RiskTier.T2_EXTERNAL_OR_PERSIST ||
                input.risk == RiskTier.T3_DESTRUCTIVE_OR_CONTROL ||
                input.decision.startsWith("APPROVAL_")
    }
}
