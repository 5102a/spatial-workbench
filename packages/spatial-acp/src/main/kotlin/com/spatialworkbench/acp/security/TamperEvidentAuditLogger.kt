package com.spatialworkbench.acp.security

import com.spatialworkbench.acp.AcpEffectClass
import com.spatialworkbench.acp.CallerKind
import com.spatialworkbench.acp.RiskTier
import com.spatialworkbench.agentcore.json.JsonArray
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.Locale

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
    val tailSeq: Long = 0L,
)

interface AuditLogSink {
    fun append(line: String, forceFlush: Boolean)
    fun readLines(): List<String>
    /** Optional durable tail anchor; implementations that cannot persist one keep in-memory. */
    fun readTailAnchor(): TailAnchor? = null
    fun writeTailAnchor(anchor: TailAnchor) {}
    /** True when persisted anchor/rotation metadata exists even though [readLines] is empty. */
    fun hasPersistedMetadata(): Boolean = false
    /** Inspect a rotation that has not yet been acknowledged as durably recorded. */
    fun peekRotationNotice(): AuditRotationNotice? = null
    fun ackRotationNotice(notice: AuditRotationNotice) {}
    fun markRotationEventRecorded(notice: AuditRotationNotice) {}
    /** Returns a rotation notice when the most recent append rotated to a new shard. */
    fun consumeRotationNotice(): AuditRotationNotice? {
        val notice = peekRotationNotice() ?: return null
        ackRotationNotice(notice)
        return notice
    }
}

data class TailAnchor(
    val lastSeq: Long,
    val lastEntryHash: String,
    val shardCount: Int = 0,
    val droppedShardCount: Int = 0,
)

data class AuditRotationNotice(
    val rotatedFile: String,
    val activeFile: String,
    val boundarySeq: Long,
    val boundaryHash: String,
    val droppedShardCount: Int = 0,
    val rotatedShardRetained: Boolean = true,
    val eventRecorded: Boolean = false,
)

class InMemoryAuditSink : AuditLogSink {
    private val lock = Any()
    private val lines = ArrayList<String>()
    private var tailAnchor: TailAnchor? = null

    override fun append(line: String, forceFlush: Boolean) {
        synchronized(lock) { lines += line }
    }

    override fun readLines(): List<String> = synchronized(lock) { lines.toList() }

    override fun readTailAnchor(): TailAnchor? = synchronized(lock) { tailAnchor }

    override fun writeTailAnchor(anchor: TailAnchor) {
        synchronized(lock) { tailAnchor = anchor }
    }

    override fun hasPersistedMetadata(): Boolean = synchronized(lock) { tailAnchor != null }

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
 *
 * Files are created with POSIX `0600` permissions (`owner read/write`) on filesystems that
 * expose POSIX views. On Windows the POSIX view is unavailable; permission hardening is
 * delegated to the hosting app/user-profile ACL and is documented rather than silently
 * claimed as enforced. Retention defaults to 30 days and at most [maxShards] rotated shards.
 */
class FileAuditSink(
    private val activeFile: File,
    private val maxShardBytes: Long = 4L * 1024L * 1024L,
    private val maxShards: Int = 8,
    private val retentionDays: Long = 30L,
    private val maxTotalBytes: Long = maxShardBytes * maxShards.coerceAtLeast(1).toLong(),
) : AuditLogSink {
    private val lock = Any()
    private val dateFmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    private var pendingRotation: AuditRotationNotice? = null
    private var rotationSequence: Long = 0L
    private var droppedTotal: Int = 0
    private val manifestFile: File
        get() = File(activeFile.parentFile ?: File("."), "manifest.json")
    private val anchorFile: File
        get() = File(activeFile.parentFile ?: File("."), "tail-anchor.json")
    private val shardHeaderFile: File
        get() = File(activeFile.parentFile ?: File("."), "shard-headers.jsonl")

    init {
        synchronized(lock) {
            val dir = activeFile.parentFile ?: File(".")
            require(maxShardBytes > 0L) { "maxShardBytes must be positive" }
            require(maxShards >= 1) { "maxShards must be at least 1" }
            require(retentionDays >= 0L) { "retentionDays must not be negative" }
            require(maxTotalBytes > 0L) { "maxTotalBytes must be positive" }
            val manifest = readManifestObjectLocked(dir)
            val manifestDropped = manifest?.let { strictNonNegativeInt(it["droppedShardCount"], "manifest.droppedShardCount") }
            val manifestRotation = manifest?.let { strictNonNegativeLong(it["rotationSequence"], "manifest.rotationSequence") }
            droppedTotal = readTailAnchorInternal(dir)?.droppedShardCount ?: manifestDropped ?: 0
            rotationSequence = dir.listFiles { f ->
                f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") && f.canonicalFile != activeFile.canonicalFile
            }?.mapNotNull { file ->
                file.name.removeSuffix(".jsonl").substringAfterLast('-').toLongOrNull()
            }?.maxOrNull() ?: 0L
            rotationSequence = maxOf(rotationSequence, manifestRotation ?: 0L)
        }
    }

    override fun append(line: String, forceFlush: Boolean) {
        synchronized(lock) {
            val parent = activeFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw IOException("Failed to create audit directory: ${parent.path}")
            }
            if (line.contains('\n') || line.contains('\r')) {
                throw IllegalArgumentException("Audit JSONL line must not contain raw newline characters")
            }
            if (pendingRotation != null) {
                // A previous rotation has not yet had its AUDIT_ROTATED event + metadata
                // acknowledged. Verify the retained hash chain, then allow the auditor to append
                // its recovery/rotation record without rotating again or clearing the notice.
                validateRetainedShardChainsForRecovery()
            } else {
                // Never append onto a tampered or truncated retained chain.
                validateRetainedIntegrityLocked()
            }
            val bytes = (line + "\n").toByteArray(StandardCharsets.UTF_8)
            if (pendingRotation == null && activeFile.exists() && activeFile.length() + bytes.size > maxShardBytes) {
                rotateLocked(forceFlush)
            }
            ensureActiveFileSecureLocked()
            FileOutputStream(activeFile, true).use { fos ->
                fos.write(bytes)
                fos.flush()
                if (forceFlush) fos.fd.sync()
            }
            secureFilePermissions(activeFile)
        }
    }

    override fun readLines(): List<String> = synchronized(lock) {
        val out = ArrayList<String>()
        val shards = retainedShardsLocked()
        for (file in shards) {
            if (!file.exists()) continue
            if (file.length() == 0L &&
                file.canonicalFile == activeFile.canonicalFile &&
                shards.size == 1 &&
                !manifestFile.exists() &&
                !anchorFile.exists() &&
                !shardHeaderFile.exists()
            ) {
                // A crash after creating the active file but before its first durable line is an
                // empty genesis sink, not a truncated retained chain.
                continue
            }
            out += readNonBlankLinesStrictLocked(file)
        }
        out
    }

    override fun hasPersistedMetadata(): Boolean = synchronized(lock) {
        if (manifestFile.exists() || anchorFile.exists() || shardHeaderFile.exists() ||
            (activeFile.exists() && activeFile.length() > 0L)
        ) {
            return@synchronized true
        }
        val dir = activeFile.parentFile ?: File(".")
        dir.listFiles {
            f -> f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") && f.canonicalFile != activeFile.canonicalFile
        }?.isNotEmpty() == true
    }

    override fun readTailAnchor(): TailAnchor? = synchronized(lock) {
        // Never synthesize an anchor from the last line: a missing anchor must remain
        // observable so recovery fails closed instead of silently blessing a truncated tail.
        if (!anchorFile.exists()) return@synchronized null
        readTailAnchorInternal(anchorFile.parentFile ?: File("."))
            ?: throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: missing or invalid ${anchorFile.name}")
    }

    override fun writeTailAnchor(anchor: TailAnchor) {
        synchronized(lock) {
            if (!TamperEvidentAuditLogger.isSha256Hex(anchor.lastEntryHash)) {
                throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: invalid anchor hash")
            }
            require(anchor.lastSeq >= 0L) { "AUDIT_TAIL_ANCHOR_CORRUPT: negative lastSeq" }
            require(anchor.droppedShardCount >= 0) { "AUDIT_TAIL_ANCHOR_CORRUPT: negative droppedShardCount" }
            val parent = activeFile.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val effectiveShardCount = retainedShardsLocked().size
            val payload = jsonObject {
                put("schemaVersion", "1.0")
                put("lastSeq", anchor.lastSeq)
                put("lastEntryHash", anchor.lastEntryHash)
                put("shardCount", effectiveShardCount)
                put("droppedShardCount", anchor.droppedShardCount)
                put("updatedAtUnixMs", System.currentTimeMillis())
            }
            atomicWriteLocked(anchorFile, payload.stringify())
            secureFilePermissions(anchorFile)
            writeManifestLocked(anchor.copy(shardCount = effectiveShardCount))
        }
    }

    override fun peekRotationNotice(): AuditRotationNotice? = synchronized(lock) { pendingRotation }

    override fun ackRotationNotice(notice: AuditRotationNotice) {
        synchronized(lock) {
            if (pendingRotation === notice ||
                (pendingRotation?.rotatedFile == notice.rotatedFile &&
                    pendingRotation?.boundarySeq == notice.boundarySeq)
            ) {
                pendingRotation = null
            }
        }
    }

    override fun markRotationEventRecorded(notice: AuditRotationNotice) {
        synchronized(lock) {
            val current = pendingRotation ?: return
            if (current.rotatedFile == notice.rotatedFile && current.boundarySeq == notice.boundarySeq) {
                pendingRotation = current.copy(eventRecorded = true)
            }
        }
    }

    internal fun hasPendingRotationEventRecorded(): Boolean = synchronized(lock) {
        pendingRotation?.eventRecorded == true
    }

    /**
     * Rebuild the anchor/manifest to the actual retained tail. Used only when a new sink
     * instance opens a directory where a previous rotation appended events but died before
     * persisting metadata; never invents or drops events.
     */
    internal fun reconcileMetadataFromRetainedForRecovery() {
        synchronized(lock) {
            val actual = readRetainedTailLocked()
                ?: throw IllegalStateException("AUDIT_RECOVERY_UNAVAILABLE: no retained audit shards to reconcile")
            val headers = LinkedHashMap<String, JsonObject>()
            if (shardHeaderFile.exists()) {
                for (line in readNonBlankLinesStrictLocked(shardHeaderFile)) {
                    val obj = MiniJson.parseObject(line)
                    val file = obj.str("file")
                        ?: throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: missing file")
                    validateShardFileName(file, "shard header file")
                    validateShardHeaderObject(obj, file, "AUDIT_SHARD_HEADER_INVALID")
                    if (headers.put(file, obj) != null) {
                        throw IllegalStateException("AUDIT_SHARD_HEADER_CONFLICT: $file")
                    }
                }
            }
            if (retainedShardsLocked().isEmpty()) {
                throw IllegalStateException("AUDIT_RECOVERY_UNAVAILABLE: no retained audit shards")
            }
            val retainedClosed = retainedShardsLocked().filter {
                it.canonicalFile != activeFile.canonicalFile
            }
            for (closed in retainedClosed) {
                if (closed.name !in headers) {
                    val lines = readNonBlankLinesStrictLocked(closed)
                    val first = MiniJson.parseObject(lines.first())
                    val last = MiniJson.parseObject(lines.last())
                    headers[closed.name] = jsonObject {
                        put("file", closed.name)
                        put("firstSeq", eventSeqStrict(first, "recovery header ${closed.name}"))
                        put("firstHash", requireEventHash(first, "recovery header ${closed.name}"))
                        put("firstPrevHash", first.str("prev_hash")?.takeIf { isSha256Hex(it) }
                            ?: throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: invalid firstPrevHash for ${closed.name}"))
                        put("lastSeq", eventSeqStrict(last, "recovery header ${closed.name}"))
                        put("lastHash", requireEventHash(last, "recovery header ${closed.name}"))
                        put("rotated", true)
                        put("timestampUnixMs", System.currentTimeMillis())
                    }
                }
            }
            val headerText = headers.values.joinToString("\n") { it.stringify() } + "\n"
            atomicWriteLocked(shardHeaderFile, headerText)
            secureFilePermissions(shardHeaderFile)
            // Reconcile dropped count conservatively: the anchor is authoritative once written.
            val existingAnchor = readTailAnchorFile(anchorFile)
            val dropped = maxOf(
                existingAnchor?.droppedShardCount ?: 0,
                droppedTotal,
                readManifestObjectLocked(activeFile.parentFile ?: File("."))
                    ?.let { strictNonNegativeInt(it["droppedShardCount"], "manifest.droppedShardCount") } ?: 0,
            )
            droppedTotal = dropped
            val payload = jsonObject {
                put("schemaVersion", "1.0")
                put("lastSeq", actual.first)
                put("lastEntryHash", actual.second)
                put("shardCount", retainedShardsLocked().size)
                put("droppedShardCount", dropped)
                put("updatedAtUnixMs", System.currentTimeMillis())
            }
            atomicWriteLocked(anchorFile, payload.stringify())
            secureFilePermissions(anchorFile)
            writeManifestLocked(TailAnchor(actual.first, actual.second, retainedShardsLocked().size, dropped))
        }
    }

    private fun rotateLocked(forceFlush: Boolean) {
        val dir = activeFile.parentFile ?: return
        val stamp = dateFmt.format(Instant.now())
        var rotated: File
        do {
            val rotatedName = "audit-$stamp-${String.format(Locale.ROOT, "%06d", ++rotationSequence)}.jsonl"
            rotated = File(dir, rotatedName)
        } while (rotated.exists())
        if (!activeFile.exists()) {
            throw IOException("Cannot rotate audit shard because active file is missing")
        }
        if (activeFile.exists() && !activeFile.renameTo(rotated)) {
            throw IOException("Failed to rotate audit file to ${rotated.name}")
        }
        secureFilePermissions(rotated)
        val boundary = readLastEventSummaryLocked(rotated)
        val cutoff = System.currentTimeMillis() - retentionDays * 24L * 60L * 60L * 1000L
        val shards = dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            .orEmpty()
        // Retention policy: 30 days, at most maxShards files including the active shard
        // (so maxShards - 1 closed shards), and at most maxTotalBytes (default 32 MiB).
        val keptByAge = shards.filter { it.lastModified() >= cutoff }
        val keepOrdered = keptByAge.takeLast((maxShards - 1).coerceAtLeast(0)).toMutableList()
        var keptBytes = keepOrdered.sumOf { it.length() }
        while (keepOrdered.isNotEmpty() && keptBytes > maxTotalBytes) {
            val evicted = keepOrdered.removeAt(0)
            keptBytes -= evicted.length()
        }
        val keep = keepOrdered.toMutableSet()
        if (activeFile.exists()) keep.add(activeFile)
        val dropped = shards.filter { it !in keep }
        dropped.forEach { file ->
            if (file.exists() && !file.delete()) {
                throw IOException("Failed to evict expired audit shard: ${file.name}")
            }
        }
        val retainedRotated = rotated.exists()
        pendingRotation = AuditRotationNotice(
            rotatedFile = rotated.name,
            activeFile = activeFile.name,
            boundarySeq = boundary.first,
            boundaryHash = boundary.second,
            droppedShardCount = dropped.size,
            rotatedShardRetained = retainedRotated,
        )
        droppedTotal += dropped.size
        if (forceFlush) {
            if (rotated.exists()) {
                FileOutputStream(rotated, true).use { it.fd.sync() }
            }
        }
    }

    private fun readRetainedTailLocked(): Pair<Long, String>? {
        val file = retainedShardsLocked().lastOrNull() ?: return null
        if (!file.exists()) return null
        val lines = readNonBlankLinesStrictLocked(file)
        val last = lines.lastOrNull() ?: return null
        val obj = MiniJson.parseObject(last)
        return eventSeqStrict(obj, "retained tail ${file.name}") to requireEventHash(obj, "retained tail ${file.name}")
    }

    private fun readLastEventSummaryLocked(file: File): Pair<Long, String> {
        if (!file.exists()) return 0L to TamperEvidentAuditLogger.GENESIS_PREV_HASH
        val lines = readNonBlankLinesStrictLocked(file)
        val lastLine = lines.lastOrNull()
            ?: throw IllegalStateException("AUDIT_RETAINED_SHARD_TRUNCATED: ${file.name} is empty")
        val obj = MiniJson.parseObject(lastLine)
        val seq = eventSeqStrict(obj, "rotate ${file.name}")
        val hash = requireEventHash(obj, "rotate ${file.name}")
        return seq to hash
    }

    private fun retainedShardsLocked(): List<File> {
        val activeCanonical = runCatching { activeFile.canonicalFile }.getOrElse { activeFile.absoluteFile }
        val result = LinkedHashMap<String, File>()
        activeFile.parentFile?.let { dir ->
            val shards = dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") }
                ?.filter { runCatching { it.canonicalFile != activeCanonical }.getOrDefault(true) }
                ?.sortedBy { it.name }
                .orEmpty()
            for (shard in shards) {
                val key = runCatching { shard.canonicalPath }.getOrElse { shard.absolutePath }
                result[key] = shard
            }
        }
        if (activeFile.exists()) {
            val key = runCatching { activeFile.canonicalPath }.getOrElse { activeFile.absolutePath }
            result[key] = activeFile
        }
        return result.values.toList()
    }

    private fun writeManifestLocked(anchor: TailAnchor) {
        val dir = activeFile.parentFile ?: return
        writeManifestPayloadLocked(dir, anchor, anchor.droppedShardCount)
    }

    private fun readManifestObjectLocked(dir: File): JsonObject? {
        val manifest = File(dir, "manifest.json")
        if (!manifest.exists()) return null
        if (manifest.length() > 8L * 1024L * 1024L) {
            throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: manifest exceeds size limit")
        }
        val obj = try {
            MiniJson.parseObject(manifest.readText(StandardCharsets.UTF_8))
        } catch (err: Throwable) {
            throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: ${manifest.name}", err)
        }
        if (obj.str("schemaVersion") != "1.0") {
            throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: unsupported schemaVersion")
        }
        if (obj.str("activeFile") != activeFile.name) {
            throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: activeFile mismatch")
        }
        val mMaxShardBytes = strictNonNegativeLong(obj["maxShardBytes"], "manifest.maxShardBytes")
        val mMaxShards = strictNonNegativeInt(obj["maxShards"], "manifest.maxShards")
        val mMaxTotalBytes = strictNonNegativeLong(obj["maxTotalBytes"], "manifest.maxTotalBytes")
        val mRetentionDays = strictNonNegativeLong(obj["retentionDays"], "manifest.retentionDays")
        if (mMaxShardBytes <= 0L || mMaxShards < 1 || mMaxTotalBytes <= 0L) {
            throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: invalid retention policy fields")
        }
        if (mMaxShardBytes != maxShardBytes ||
            mMaxShards != maxShards ||
            mMaxTotalBytes != maxTotalBytes ||
            mRetentionDays != retentionDays
        ) {
            throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: retention policy does not match sink configuration")
        }
        strictNonNegativeInt(obj["droppedShardCount"], "manifest.droppedShardCount")
        strictNonNegativeLong(obj["rotationSequence"], "manifest.rotationSequence")
        val shards = obj.arr("shards") ?: throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: missing shards")
        val seenFiles = HashSet<String>()
        for ((idx, node) in shards.items.withIndex()) {
            val entry = node as? JsonObject
                ?: throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: non-object shard at $idx")
            val fileName = entry.str("file")
                ?: throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: missing shard file at $idx")
            validateManifestShardEntry(entry, fileName, "AUDIT_MANIFEST_CORRUPT")
            if (!seenFiles.add(fileName)) {
                throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: duplicate shard $fileName")
            }
        }
        val headers = obj.arr("closedShardHeaders")
            ?: throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: missing closedShardHeaders")
        val seenHeaders = HashSet<String>()
        for ((idx, node) in headers.items.withIndex()) {
            val header = node as? JsonObject
                ?: throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: non-object at $idx")
            val file = header.str("file")
                ?: throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: missing file")
            validateShardFileName(file, "manifest closed shard header")
            validateShardHeaderObject(header, file, "AUDIT_SHARD_HEADER_INVALID")
            if (!seenHeaders.add(file)) {
                throw IllegalStateException("AUDIT_SHARD_HEADER_CONFLICT: duplicate $file")
            }
        }
        return obj
    }

    private fun validateManifestShardEntry(entry: JsonObject, label: String, prefix: String) {
        val lineCount = strictPositiveInt(entry["lineCount"], "$label.lineCount", prefix)
        val firstSeq = strictPositiveLong(entry["firstSeq"], "$label.firstSeq", prefix)
        val lastSeq = strictPositiveLong(entry["lastSeq"], "$label.lastSeq", prefix)
        if (lastSeq < firstSeq || lastSeq - firstSeq + 1L != lineCount.toLong()) {
            throw IllegalStateException("$prefix: invalid seq range or lineCount for $label")
        }
        val firstHash = entry.str("firstHash").orEmpty()
        val firstPrevHash = entry.str("firstPrevHash").orEmpty()
        val lastHash = entry.str("lastHash").orEmpty()
        if (!isSha256Hex(firstHash) || !isSha256Hex(firstPrevHash) || !isSha256Hex(lastHash)) {
            throw IllegalStateException("$prefix: invalid anchor hash for $label")
        }
    }

    private fun validateShardHeaderObject(header: JsonObject, fileName: String, prefix: String) {
        val firstSeq = strictPositiveLong(header["firstSeq"], "$prefix.firstSeq for $fileName", prefix)
        val lastSeq = strictPositiveLong(header["lastSeq"], "$prefix.lastSeq for $fileName", prefix)
        if (lastSeq < firstSeq) {
            throw IllegalStateException("$prefix: invalid seq range for $fileName")
        }
        val hashes = listOf("firstHash", "firstPrevHash", "lastHash")
        for (key in hashes) {
            val hash = header.str(key)
            if (hash == null || !isSha256Hex(hash)) {
                throw IllegalStateException("$prefix: invalid $key for $fileName")
            }
        }
        if (header.bool("rotated") != true) {
            throw IllegalStateException("$prefix: rotated flag must be true for $fileName")
        }
        strictNonNegativeLongRaw(header["timestampUnixMs"], "$prefix.timestampUnixMs for $fileName", prefix)
    }

    private fun validateShardFileName(fileName: String, label: String) {
        val stem = fileName.removePrefix("audit-").removeSuffix(".jsonl")
        val dashIndex = stem.lastIndexOf('-')
        val sequencePart = if (dashIndex >= 0) stem.substring(dashIndex + 1) else ""
        val validChars = fileName.length > "audit-.jsonl".length &&
            fileName == File(fileName).name &&
            !fileName.contains('/') &&
            !fileName.contains('\\') &&
            fileName.startsWith("audit-") &&
            fileName.endsWith(".jsonl") &&
            stem.isNotEmpty() &&
            stem.all { it.isLetterOrDigit() || it == '_' || it == '-' } &&
            sequencePart.isNotEmpty() &&
            sequencePart.all { it in '0'..'9' } &&
            sequencePart.toLongOrNull() != null
        if (!validChars) {
            throw IllegalStateException("AUDIT_SHARD_PATH_INVALID: $label='$fileName'")
        }
    }

    private fun strictPositiveInt(
        value: com.spatialworkbench.agentcore.json.JsonValue?,
        label: String,
        prefix: String = "AUDIT_MANIFEST_CORRUPT",
    ): Int {
        val n = strictNonNegativeIntRaw(value, label, prefix)
        if (n <= 0) throw IllegalStateException("$prefix: $label must be positive")
        return n
    }

    private fun strictPositiveLong(
        value: com.spatialworkbench.agentcore.json.JsonValue?,
        label: String,
        prefix: String = "AUDIT_MANIFEST_CORRUPT",
    ): Long {
        val n = strictNonNegativeLongRaw(value, label, prefix)
        if (n <= 0L) throw IllegalStateException("$prefix: $label must be positive")
        return n
    }

    private fun strictNonNegativeInt(value: com.spatialworkbench.agentcore.json.JsonValue?, label: String): Int =
        strictNonNegativeIntRaw(value, label, "AUDIT_MANIFEST_CORRUPT")

    private fun strictNonNegativeLong(value: com.spatialworkbench.agentcore.json.JsonValue?, label: String): Long =
        strictNonNegativeLongRaw(value, label, "AUDIT_MANIFEST_CORRUPT")

    private fun strictNonNegativeIntRaw(
        value: com.spatialworkbench.agentcore.json.JsonValue?,
        label: String,
        prefix: String,
    ): Int {
        val n = strictNonNegativeLongRaw(value, label, prefix)
        if (n > Int.MAX_VALUE.toLong()) throw IllegalStateException("$prefix: $label overflows Int")
        return n.toInt()
    }

    private fun strictNonNegativeLongRaw(
        value: com.spatialworkbench.agentcore.json.JsonValue?,
        label: String,
        prefix: String,
    ): Long {
        val number = value as? com.spatialworkbench.agentcore.json.JsonNumber
            ?: throw IllegalStateException("$prefix: $label is missing or not a number")
        val raw = number.rawText ?: number.value.toString()
        if (raw.isEmpty() || raw.length > 128) {
            throw IllegalStateException("$prefix: $label has invalid numeric token")
        }
        val decimal = try {
            BigDecimal(raw)
        } catch (err: NumberFormatException) {
            throw IllegalStateException("$prefix: $label is not a valid decimal", err)
        }
        if (decimal.signum() < 0) throw IllegalStateException("$prefix: $label must not be negative")
        val normalized = decimal.stripTrailingZeros()
        if (normalized.scale() > 0) throw IllegalStateException("$prefix: $label must be an integer")
        return try {
            normalized.longValueExact()
        } catch (err: ArithmeticException) {
            throw IllegalStateException("$prefix: $label overflows Long", err)
        }
    }

    private fun eventSeqStrict(obj: JsonObject, label: String): Long =
        strictPositiveLong(obj["seq"], "$label seq", "AUDIT_SHARD_INVALID")

    private fun requireEventHash(obj: JsonObject, label: String): String {
        val hash = obj.str("entry_hash").orEmpty()
        if (!isSha256Hex(hash)) {
            throw IllegalStateException("AUDIT_SHARD_INVALID: $label has invalid entry_hash")
        }
        return hash
    }

    private fun readNonBlankLinesStrictLocked(file: File): List<String> {
        if (!file.exists()) return emptyList()
        if (file.length() == 0L) {
            throw IllegalStateException("AUDIT_RETAINED_SHARD_TRUNCATED: ${file.name} is empty")
        }
        val bytes = Files.readAllBytes(file.toPath())
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (err: Throwable) {
            throw IllegalStateException("AUDIT_SHARD_CORRUPT: ${file.name} is not valid UTF-8", err)
        }
        if (!text.endsWith("\n")) {
            throw IllegalStateException("AUDIT_RETAINED_SHARD_TRUNCATED: ${file.name} lacks trailing newline")
        }
        if (text.contains('\r')) {
            throw IllegalStateException("AUDIT_SHARD_CORRUPT: ${file.name} contains raw CR")
        }
        val rawLines = text.dropLast(1).split('\n')
        if (rawLines.any { it.isBlank() }) {
            throw IllegalStateException("AUDIT_SHARD_CORRUPT: ${file.name} contains an empty line")
        }
        return rawLines
    }

    private fun ensureActiveFileSecureLocked() {
        val parent = activeFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Failed to create audit directory: ${parent.path}")
        }
        if (activeFile.exists()) {
            secureFilePermissions(activeFile)
            return
        }
        try {
            if (supportsPosixPermissionHardening()) {
                Files.createFile(
                    activeFile.toPath(),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
                )
            } else {
                Files.createFile(activeFile.toPath())
            }
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            // Another actor created the active file concurrently; permissions are tightened below.
        }
        secureFilePermissions(activeFile)
    }

    private fun validateRetainedIntegrityLocked() {
        val dir = activeFile.parentFile ?: File(".")
        val manifest = readManifestObjectLocked(dir)
        val retained = retainedShardsLocked()
        if (manifest == null) {
            if (retained.isNotEmpty() || anchorFile.exists() || shardHeaderFile.exists()) {
                throw IllegalStateException("AUDIT_MANIFEST_MISSING: retained audit files have no manifest")
            }
            return
        }
        val expectedFiles = manifest.arr("shards")!!.items.map { (it as JsonObject).str("file")!! }
        val actualFiles = retained.map { it.name }
        if (actualFiles != expectedFiles) {
            throw IllegalStateException(
                "AUDIT_SHARD_MISSING_OR_UNEXPECTED: declared=$expectedFiles actual=$actualFiles",
            )
        }
        val headerNodes = manifest.arr("closedShardHeaders")!!.items
        val headersByFile = LinkedHashMap<String, JsonObject>()
        for (node in headerNodes) {
            val header = node as JsonObject
            val headerFile = header.str("file")!!
            if (headersByFile.put(headerFile, header) != null) {
                throw IllegalStateException("AUDIT_SHARD_HEADER_CONFLICT: duplicate $headerFile")
            }
        }
        val expectedFileSet = expectedFiles.toSet()
        for (headerFile in headersByFile.keys) {
            if (headerFile !in expectedFileSet) {
                throw IllegalStateException("AUDIT_SHARD_HEADER_UNEXPECTED: $headerFile is not a retained shard")
            }
        }
        // The persisted header log is the durable source of closed-shard headers. It may
        // retain headers for shards that retention has already evicted, but every header
        // for a still-retained closed shard must match the manifest byte-for-byte.
        val durableHeaders = readClosedShardHeadersLocked(dir).associateBy { it.str("file")!! }
        for ((headerFile, header) in headersByFile) {
            val onDisk = durableHeaders[headerFile]
                ?: throw IllegalStateException("AUDIT_SHARD_HEADER_MISSING: $headerFile absent from shard-headers.jsonl")
            if (onDisk.fields != header.fields) {
                throw IllegalStateException("AUDIT_SHARD_HEADER_ANCHOR_MISMATCH: $headerFile differs between manifest and header log")
            }
        }
        val manifestDropped = strictNonNegativeInt(manifest["droppedShardCount"], "manifest.droppedShardCount")
        val manifestRotation = strictNonNegativeLong(manifest["rotationSequence"], "manifest.rotationSequence")
        var previousSeq = 0L
        var previousHash = TamperEvidentAuditLogger.GENESIS_PREV_HASH
        for ((idx, entry) in manifest.arr("shards")!!.items.withIndex()) {
            val obj = entry as JsonObject
            val fileName = obj.str("file")!!
            val file = retained[idx]
            val lines = readNonBlankLinesStrictLocked(file)
            val first = MiniJson.parseObject(lines.firstOrNull()
                ?: throw IllegalStateException("AUDIT_RETAINED_SHARD_TRUNCATED: $fileName"))
            val last = MiniJson.parseObject(lines.last())
            val firstSeq = eventSeqStrict(first, "manifest first $fileName")
            val lastSeq = eventSeqStrict(last, "manifest last $fileName")
            val firstHash = requireEventHash(first, "manifest first $fileName")
            val lastHash = requireEventHash(last, "manifest last $fileName")
            val firstPrevHash = first.str("prev_hash")
                ?.takeIf { isSha256Hex(it) }
                ?: throw IllegalStateException("AUDIT_MANIFEST_INVALID: invalid firstPrevHash for $fileName")
            if (strictPositiveInt(obj["lineCount"], "manifest.lineCount for $fileName", "AUDIT_MANIFEST_INVALID") != lines.size) {
                throw IllegalStateException("AUDIT_RETAINED_SHARD_TRUNCATED: $fileName line count changed")
            }
            if (strictPositiveLong(obj["firstSeq"], "manifest.firstSeq for $fileName", "AUDIT_MANIFEST_INVALID") != firstSeq ||
                strictPositiveLong(obj["lastSeq"], "manifest.lastSeq for $fileName", "AUDIT_MANIFEST_INVALID") != lastSeq ||
                obj.str("firstHash") != firstHash ||
                obj.str("firstPrevHash") != firstPrevHash ||
                obj.str("lastHash") != lastHash
            ) {
                throw IllegalStateException("AUDIT_RETAINED_SHARD_ANCHOR_MISMATCH: $fileName")
            }
            if (idx > 0) {
                if (firstSeq != previousSeq + 1L ||
                    !CanonicalJsonHasher.constantTimeEquals(firstPrevHash, previousHash)
                ) {
                    throw IllegalStateException("AUDIT_SHARD_CHAIN_BROKEN: $fileName")
                }
            } else {
                if (firstSeq == 1L && !CanonicalJsonHasher.constantTimeEquals(firstPrevHash, TamperEvidentAuditLogger.GENESIS_PREV_HASH)) {
                    throw IllegalStateException("AUDIT_SHARD_CHAIN_BROKEN: genesis prev_hash mismatch")
                }
                if (firstSeq > 1L && manifestDropped <= 0) {
                    throw IllegalStateException("AUDIT_HEAD_TRUNCATION_DETECTED: dropped shards unrecorded")
                }
                if (firstSeq == 1L && manifestDropped != 0) {
                    throw IllegalStateException("AUDIT_MANIFEST_INVALID: droppedShardCount must be zero when genesis shard is retained")
                }
            }
            val isActive = file.canonicalFile == activeFile.canonicalFile
            val header = headersByFile[fileName]
            if (!isActive) {
                if (header == null) throw IllegalStateException("AUDIT_SHARD_HEADER_MISSING: $fileName")
                val seqPart = fileName.removeSuffix(".jsonl").substringAfterLast('-').toLongOrNull()
                    ?: throw IllegalStateException("AUDIT_SHARD_PATH_INVALID: $fileName")
                if (seqPart > manifestRotation) {
                    throw IllegalStateException("AUDIT_MANIFEST_INVALID: rotationSequence behind shard $fileName")
                }
                if (header.str("firstHash") != firstHash ||
                    header.str("firstPrevHash") != firstPrevHash ||
                    header.str("lastHash") != lastHash ||
                    strictPositiveLong(header["firstSeq"], "header.firstSeq", "AUDIT_SHARD_HEADER_INVALID") != firstSeq ||
                    strictPositiveLong(header["lastSeq"], "header.lastSeq", "AUDIT_SHARD_HEADER_INVALID") != lastSeq
                ) {
                    throw IllegalStateException("AUDIT_SHARD_HEADER_ANCHOR_MISMATCH: $fileName")
                }
            } else if (header != null) {
                throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: active shard must not have closed header")
            }
            previousSeq = lastSeq
            previousHash = lastHash
        }
        if (retained.isEmpty()) return
        val anchor = readTailAnchorInternal(dir)
            ?: throw IllegalStateException("AUDIT_TAIL_ANCHOR_MISSING: retained audit chain has no tail anchor")
        if (anchor.shardCount != retained.size) {
            throw IllegalStateException(
                "AUDIT_TAIL_ANCHOR_MISMATCH: shardCount=${anchor.shardCount} but retained=${retained.size}",
            )
        }
        if (anchor.droppedShardCount != manifestDropped) {
            throw IllegalStateException(
                "AUDIT_MANIFEST_INVALID: droppedShardCount=${manifestDropped} disagrees with anchor=${anchor.droppedShardCount}",
            )
        }
        if (manifestDropped > manifestRotation) {
            throw IllegalStateException("AUDIT_MANIFEST_INVALID: droppedShardCount exceeds rotationSequence")
        }
        if (anchor.lastSeq != previousSeq ||
            !CanonicalJsonHasher.constantTimeEquals(anchor.lastEntryHash, previousHash)
        ) {
            throw IllegalStateException("AUDIT_TAIL_ANCHOR_MISMATCH: sink anchor does not match retained shard tail")
        }
        val manifestTailSeq = strictPositiveLong(manifest["tailSeq"], "manifest.tailSeq", "AUDIT_MANIFEST_TAIL_MISSING")
        val manifestTailHash = manifest.str("tailHash").orEmpty()
        if (!isSha256Hex(manifestTailHash)) {
            throw IllegalStateException("AUDIT_MANIFEST_TAIL_MISSING: invalid tailHash")
        }
        if (manifestTailSeq != anchor.lastSeq ||
            !CanonicalJsonHasher.constantTimeEquals(manifestTailHash, anchor.lastEntryHash)
        ) {
            throw IllegalStateException("AUDIT_MANIFEST_TAIL_MISMATCH")
        }
    }

    /**
     * Verify only the persisted retained shard bytes and intra-retained hash chain. Used before
     * metadata-lag reconciliation so tampered shard content can never be blessed by rewriting
     * an anchor/manifest from it.
     */
    internal fun validateRetainedShardChainsForRecovery() {
        synchronized(lock) {
            val shards = retainedShardsLocked()
            var expectedSeq = 0L
            var expectedPrev = TamperEvidentAuditLogger.GENESIS_PREV_HASH
            var sawAnyLine = false
            for ((idx, file) in shards.withIndex()) {
                if (!file.exists()) {
                    throw IllegalStateException("AUDIT_RETAINED_SHARD_TRUNCATED: ${file.name} is missing")
                }
                val lines = if (file.length() == 0L && idx == shards.lastIndex && !sawAnyLine) {
                    emptyList()
                } else {
                    readNonBlankLinesStrictLocked(file)
                }
                for ((lineIdx, line) in lines.withIndex()) {
                    val obj = runCatching { MiniJson.parseObject(line) }.getOrElse { err ->
                        throw IllegalStateException("AUDIT_SHARD_CORRUPT: ${file.name} contains malformed JSON", err)
                    }
                    val seq = eventSeqStrict(obj, "recovery ${file.name}")
                    val storedHash = requireEventHash(obj, "recovery ${file.name}")
                    val storedPrev = obj.str("prev_hash")
                        ?.takeIf { isSha256Hex(it) }
                        ?: throw IllegalStateException("AUDIT_SHARD_INVALID: ${file.name} has invalid prev_hash")
                    if (!sawAnyLine) {
                        if (seq == 1L && !CanonicalJsonHasher.constantTimeEquals(storedPrev, TamperEvidentAuditLogger.GENESIS_PREV_HASH)) {
                            throw IllegalStateException("AUDIT_SHARD_CHAIN_BROKEN: genesis prev_hash mismatch")
                        }
                        expectedPrev = storedPrev
                    } else {
                        if (seq != expectedSeq + 1L) {
                            throw IllegalStateException(
                                "AUDIT_SHARD_CHAIN_BROKEN: expected seq=${expectedSeq + 1L} in ${file.name} but found $seq",
                            )
                        }
                        if (!CanonicalJsonHasher.constantTimeEquals(storedPrev, expectedPrev)) {
                            throw IllegalStateException("AUDIT_SHARD_CHAIN_BROKEN: prev_hash mismatch in ${file.name}")
                        }
                    }
                    val withoutHash = JsonObject(obj.fields.filterKeys { it != "entry_hash" })
                    val computed = TamperEvidentAuditLogger.computeEntryHash(storedPrev, withoutHash)
                    if (!CanonicalJsonHasher.constantTimeEquals(computed, storedHash)) {
                        throw IllegalStateException("AUDIT_SHARD_CHAIN_BROKEN: entry_hash mismatch in ${file.name}")
                    }
                    expectedSeq = seq
                    expectedPrev = storedHash
                    sawAnyLine = true
                }
            }
        }
    }

    private fun readTailAnchorInternal(dir: File): TailAnchor? {
        val anchor = readTailAnchorFile(File(dir, "tail-anchor.json")) ?: return null
        if (anchor.lastSeq <= 0L) {
            throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: anchor has no persisted events")
        }
        return anchor
    }

    private fun readTailAnchorFile(file: File): TailAnchor? {
        if (!file.exists()) return null
        return try {
            if (file.length() > 64L * 1024L) {
                throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: oversized ${file.name}")
            }
            val obj = MiniJson.parseObject(file.readText(StandardCharsets.UTF_8))
            val seq = strictNonNegativeLongRaw(obj["lastSeq"], "tailAnchor.lastSeq", "AUDIT_TAIL_ANCHOR_CORRUPT")
            val hash = obj.str("lastEntryHash")
                ?: throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: missing lastEntryHash")
            if (!isSha256Hex(hash)) throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: invalid lastEntryHash")
            TailAnchor(
                seq,
                hash,
                strictNonNegativeIntRaw(obj["shardCount"], "tailAnchor.shardCount", "AUDIT_TAIL_ANCHOR_CORRUPT"),
                strictNonNegativeIntRaw(obj["droppedShardCount"], "tailAnchor.droppedShardCount", "AUDIT_TAIL_ANCHOR_CORRUPT"),
            )
        } catch (err: IllegalStateException) {
            throw err
        } catch (err: Throwable) {
            throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: ${file.name}", err)
        }
    }

    private fun writeManifestPayloadLocked(dir: File, anchor: TailAnchor?, droppedCount: Int) {
        val retained = retainedShardsLocked()
        val shardEntries = retained.map { file ->
            val lines = readNonBlankLinesStrictLocked(file)
            if (lines.isEmpty()) throw IllegalStateException("AUDIT_RETAINED_SHARD_TRUNCATED: ${file.name} is empty")
            val first = MiniJson.parseObject(lines.first())
            val last = MiniJson.parseObject(lines.last())
            val firstSeq = eventSeqStrict(first, "manifest first ${file.name}")
            val lastSeq = eventSeqStrict(last, "manifest last ${file.name}")
            val firstHash = requireEventHash(first, "manifest first ${file.name}")
            val lastHash = requireEventHash(last, "manifest last ${file.name}")
            val firstPrevHash = first.str("prev_hash")
                ?.takeIf { isSha256Hex(it) }
                ?: throw IllegalStateException("AUDIT_MANIFEST_INVALID: invalid firstPrevHash for ${file.name}")
            jsonObject {
                put("file", file.name)
                put("lineCount", lines.size)
                put("firstSeq", firstSeq)
                put("firstHash", firstHash)
                put("firstPrevHash", firstPrevHash)
                put("lastSeq", lastSeq)
                put("lastHash", lastHash)
            }
        }
        // The manifest describes only currently retained shards. The durable header log may
        // keep historical headers for shards already removed by retention; those are not
        // listed in the manifest but remain available for audit continuity checks.
        val retainedNames = retained.map { it.name }.toSet()
        val shardHeaders = readClosedShardHeadersLocked(dir).filter { it.str("file") in retainedNames }
        val payload = jsonObject {
            put("schemaVersion", "1.0")
            put("activeFile", activeFile.name)
            put("maxShardBytes", maxShardBytes)
            put("maxShards", maxShards)
            put("maxTotalBytes", maxTotalBytes)
            put("retentionDays", retentionDays)
            put("droppedShardCount", droppedCount)
            put("rotationSequence", rotationSequence)
            if (anchor != null) {
                put("tailSeq", anchor.lastSeq)
                put("tailHash", anchor.lastEntryHash)
            }
            putArray("shards", shardEntries)
            putArray("closedShardHeaders", shardHeaders)
            put("updatedAtUnixMs", System.currentTimeMillis())
        }
        val manifest = File(dir, "manifest.json")
        atomicWriteLocked(manifest, payload.stringify())
        secureFilePermissions(manifest)
    }

    private fun readClosedShardHeadersLocked(dir: File): List<JsonObject> {
        if (!shardHeaderFile.exists()) return emptyList()
        val byFile = LinkedHashMap<String, JsonObject>()
        for (line in readNonBlankLinesStrictLocked(shardHeaderFile)) {
            val obj = MiniJson.parseObject(line)
            val file = obj.str("file") ?: throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: missing file")
            validateShardFileName(file, "shard header file")
            validateShardHeaderObject(
                obj,
                file,
                "AUDIT_SHARD_HEADER_INVALID",
            )
            if (byFile.put(file, obj) != null) {
                throw IllegalStateException("AUDIT_SHARD_HEADER_CONFLICT: $file")
            }
        }
        return byFile.values.toList()
    }

    /** Files in retention order, including the active shard, used by chain verification. */
    fun readRetainedFilesForVerification(): List<File> = synchronized(lock) { retainedShardsLocked() }

    fun activeFileNameForVerification(): String = activeFile.name

    /** Parse the persisted manifest, if present, so retained-shard verification has an explicit anchor. */
    fun readManifestForVerification(): JsonObject? = synchronized(lock) {
        if (!manifestFile.exists()) return@synchronized null
        readManifestObjectLocked(manifestFile.parentFile ?: File("."))
    }

    /**
     * Full strict validation of retained shards, manifest, shard headers and tail anchor.
     * Returns null when the retained chain is intact, otherwise a stable error code/message.
     */
    internal fun validateRetainedIntegrityForVerification(): String? = synchronized(lock) {
        try {
            validateRetainedIntegrityLocked()
            null
        } catch (err: Throwable) {
            err.message ?: "AUDIT_RETAINED_INTEGRITY_INVALID"
        }
    }

    /**
     * True only when the on-disk anchor and manifest both exist and are strictly behind the
     * actual retained shard tail: the signature of a crash between appending events and
     * persisting rotation metadata. Missing metadata or an anchor that is AHEAD of the shards
     * (truncation) is never recoverable here.
     */
    internal fun hasRecoverableMetadataLag(): Boolean = synchronized(lock) {
        val actual = runCatching { readRetainedTailLocked() }.getOrNull() ?: return false
        val anchor = runCatching {
            if (!anchorFile.exists()) null else readTailAnchorFile(anchorFile)
        }.getOrNull() ?: return false
        val dir = activeFile.parentFile ?: File(".")
        val manifest = runCatching { readManifestObjectLocked(dir) }.getOrNull() ?: return false
        val manifestTailSeq = (manifest["tailSeq"] as? com.spatialworkbench.agentcore.json.JsonNumber)
            ?.let { strictNonNegativeLongRaw(it, "manifest.tailSeq", "AUDIT_MANIFEST_CORRUPT") }
            ?: return false
        val manifestTailHash = manifest.str("tailHash").orEmpty()
        if (!isSha256Hex(manifestTailHash)) return false
        val retained = retainedShardsLocked()
        val actualFiles = retained.map { it.name }
        val expectedFiles = manifest.arr("shards")?.items?.mapNotNull {
            (it as? JsonObject)?.str("file")
        } ?: return false
        if (expectedFiles.isEmpty() || expectedFiles.size > actualFiles.size) return false
        if (actualFiles.take(expectedFiles.size) != expectedFiles) return false
        // Recoverable lag must only point at newer retained lines, never at a deleted or
        // rewritten shard. Every metadata anchor must still match a real retained event.
        val eventsBySeq = HashMap<Long, String>()
        val shardBounds = HashMap<String, Pair<JsonObject, JsonObject>>()
        for (file in retained) {
            val lines = readNonBlankLinesStrictLocked(file)
            if (lines.isEmpty()) return false
            val first = MiniJson.parseObject(lines.first())
            val last = MiniJson.parseObject(lines.last())
            shardBounds[file.name] = first to last
            for (line in lines) {
                val obj = MiniJson.parseObject(line)
                eventsBySeq[eventSeqStrict(obj, "lag validation")] = requireEventHash(obj, "lag validation")
            }
        }
        val anchoredHash = eventsBySeq[anchor.lastSeq] ?: return false
        if (!CanonicalJsonHasher.constantTimeEquals(anchoredHash, anchor.lastEntryHash)) return false
        val manifestHash = eventsBySeq[manifestTailSeq] ?: return false
        if (!CanonicalJsonHasher.constantTimeEquals(manifestHash, manifestTailHash)) return false
        for ((idx, entryNode) in manifest.arr("shards")!!.items.withIndex()) {
            val entry = entryNode as JsonObject
            val bounds = shardBounds[actualFiles[idx]] ?: return false
            val first = bounds.first
            val last = bounds.second
            if (entry.str("firstHash") != requireEventHash(first, "lag first") ||
                entry.str("firstPrevHash") != first.str("prev_hash") ||
                entry.str("lastHash") != requireEventHash(last, "lag last") ||
                strictPositiveLong(entry["firstSeq"], "lag firstSeq", "AUDIT_MANIFEST_CORRUPT") != eventSeqStrict(first, "lag first") ||
                strictPositiveLong(entry["lastSeq"], "lag lastSeq", "AUDIT_MANIFEST_CORRUPT") != eventSeqStrict(last, "lag last")
            ) {
                return false
            }
        }
        val retainedNames = actualFiles.toSet()
        val closedHeaders = runCatching { readClosedShardHeadersLocked(dir) }.getOrNull() ?: return false
        val headersByFile = closedHeaders.associateBy { it.str("file")!! }
        val retainedClosed = retained.filter { it.canonicalFile != activeFile.canonicalFile }.map { it.name }
        val missingHeader = retainedClosed.any { it !in headersByFile }
        val manifestRotation = strictNonNegativeLong(manifest["rotationSequence"], "manifest.rotationSequence")
        val maxRetainedRotation = retainedClosed.mapNotNull {
            it.removeSuffix(".jsonl").substringAfterLast('-').toLongOrNull()
        }.maxOrNull() ?: 0L
        val stale = anchor.lastSeq < actual.first ||
            manifestTailSeq < actual.first ||
            expectedFiles.size < actualFiles.size ||
            missingHeader ||
            manifestRotation < maxRetainedRotation
        return stale && headersByFile.keys.all { it in retainedNames || it !in expectedFiles }
    }

    /** Persist the real first/last anchors of a closed shard (called after AUDIT_ROTATED). */
    fun recordClosedShardAnchors(rotatedFileName: String) {
        synchronized(lock) {
            val dir = activeFile.parentFile ?: return
            validateShardFileName(rotatedFileName, "rotated shard name")
            val rotated = File(dir, rotatedFileName)
            if (rotated.canonicalFile == activeFile.canonicalFile) {
                throw IOException("Rotated audit shard cannot be the active file: $rotatedFileName")
            }
            if (!rotated.exists()) return
            val lines = readNonBlankLinesStrictLocked(rotated)
            if (lines.isEmpty()) throw IOException("Rotated audit shard is empty: $rotatedFileName")
            val first = MiniJson.parseObject(lines.first())
            val last = MiniJson.parseObject(lines.last())
            val header = jsonObject {
                put("file", rotatedFileName)
                put("firstSeq", eventSeqStrict(first, "header first $rotatedFileName"))
                put("firstHash", requireEventHash(first, "header first $rotatedFileName"))
                put("firstPrevHash", first.str("prev_hash")?.takeIf { isSha256Hex(it) }
                    ?: throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: invalid firstPrevHash for $rotatedFileName"))
                put("lastSeq", eventSeqStrict(last, "header last $rotatedFileName"))
                put("lastHash", requireEventHash(last, "header last $rotatedFileName"))
                put("rotated", true)
                put("timestampUnixMs", System.currentTimeMillis())
            }
            val existing = LinkedHashMap<String, JsonObject>()
            if (shardHeaderFile.exists()) {
                for (line in readNonBlankLinesStrictLocked(shardHeaderFile)) {
                    val obj = MiniJson.parseObject(line)
                    val file = obj.str("file")
                        ?: throw IllegalStateException("AUDIT_SHARD_HEADER_INVALID: missing file")
                    validateShardFileName(file, "shard header file")
                    validateShardHeaderObject(obj, file, "AUDIT_SHARD_HEADER_INVALID")
                    if (existing.put(file, obj) != null) {
                        throw IllegalStateException("AUDIT_SHARD_HEADER_CONFLICT: duplicate $file")
                    }
                }
            }
            val previous = existing[rotatedFileName]
            if (previous != null) {
                val semanticKeys = listOf("file", "firstSeq", "firstHash", "firstPrevHash", "lastSeq", "lastHash", "rotated")
                if (semanticKeys.any { previous.str(it) != header.str(it) } ||
                    previous.bool("rotated") != header.bool("rotated")
                ) {
                    throw IllegalStateException("AUDIT_SHARD_HEADER_CONFLICT: $rotatedFileName")
                }
                return@synchronized
            }
            existing[rotatedFileName] = header
            val text = existing.values.joinToString("\n") { it.stringify() } + "\n"
            atomicWriteLocked(shardHeaderFile, text)
            secureFilePermissions(shardHeaderFile)
        }
    }

    private fun atomicWriteLocked(file: File, text: String) {
        val parent = file.parentFile ?: return
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Failed to create directory ${parent.path}")
        val tmp = File(parent, "${file.name}.tmp")
        if (tmp.exists() && !tmp.delete()) {
            throw IOException("Failed to clear stale audit metadata temporary file: ${tmp.name}")
        }
        val tmpPath = tmp.toPath()
        try {
            if (supportsPosixPermissionHardening()) {
                Files.createFile(
                    tmpPath,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
                )
            } else {
                Files.createFile(tmpPath)
            }
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            // Reuse the now-unlocked temporary path; permissions are enforced before the move.
        }
        Files.write(
            tmpPath,
            text.toByteArray(StandardCharsets.UTF_8),
            StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING,
        )
        secureFilePermissions(tmp)
        Files.move(
            tmpPath,
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
        secureFilePermissions(file)
    }

    private fun secureFilePermissions(file: File) {
        if (!file.exists()) return
        try {
            val view = Files.getFileAttributeView(file.toPath(), java.nio.file.attribute.PosixFileAttributeView::class.java)
            if (view != null) {
                view.setPermissions(
                    setOf(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                    ),
                )
            }
        } catch (err: java.nio.file.FileSystemException) {
            // Some providers expose a POSIX view but reject chmod. The file mode is
            // verified on supported local filesystems; host ACLs provide the fallback.
        }
    }

    /** True when the backing filesystem exposes POSIX mode bits and 0600 is enforced. */
    fun supportsPosixPermissionHardening(): Boolean =
        Files.getFileAttributeView(
            (activeFile.parentFile ?: File(".")).toPath(),
            java.nio.file.attribute.PosixFileAttributeView::class.java,
        ) != null

    data class RetentionPolicySummary(
        val maxShardBytes: Long,
        val maxShards: Int,
        val maxTotalBytes: Long,
        val retentionDays: Long,
    )

    fun retentionPolicy(): RetentionPolicySummary =
        RetentionPolicySummary(maxShardBytes, maxShards, maxTotalBytes, retentionDays)

    internal fun isSha256Hex(value: String): Boolean =
        value.length == 64 && value.all { it in "0123456789abcdef" }
}

/**
 * Tamper-evident audit logger with SHA-256 hash chaining, centralized redaction,
 * and fail-closed write semantics for T2/T3 and approval lifecycle events.
 */
class TamperEvidentAuditLogger(
    private val sink: AuditLogSink = InMemoryAuditSink(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fallbackBufferLimit: Int = 128,
    private val recoveryMode: RecoveryMode = RecoveryMode.RESUME,
    /**
     * Optional trusted tail anchor stored outside the audit sink directory (for example a
     * protected secure-settings store or remote monotonic ledger). When supplied, recovery,
     * writes and verification refuse to accept a sink or shard chain shorter than this anchor.
     */
    private val externalTailAnchorProvider: (() -> TailAnchor?)? = null,
) {
    enum class RecoveryMode { RESUME, GENESIS_ONLY }

    private val lock = Any()
    private var nextSeq: Long = 1L
    private var prevHash: String = GENESIS_PREV_HASH
    private val fallbackBuffer = ArrayDeque<AuditEvent>()
    private var degradedWriteFailures: Long = 0L
    /** Last sequence and hash durably acknowledged by the sink (or equivalent for memory sinks). */
    private var persistedTailSeq: Long = 0L
    private var persistedTailHash: String = GENESIS_PREV_HASH
    private var droppedShardCount: Int = 0
    private var sinkRecordCount: Long = 0L

    init {
        restoreFromSink()
    }

    private fun restoreFromSink() {
        synchronized(lock) {
            val lines = runCatching { sink.readLines() }.getOrElse { err ->
                throw IllegalStateException("Unable to read audit sink for chain recovery", err)
            }
            val anchor = try {
                sink.readTailAnchor()
            } catch (err: Throwable) {
                throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: ${err.message}", err)
            }
            val externalAnchor = try {
                externalTailAnchorProvider?.invoke()
            } catch (err: Throwable) {
                throw IllegalStateException("AUDIT_EXTERNAL_ANCHOR_CORRUPT: ${err.message}", err)
            }
            val fileSink = sink as? FileAuditSink
            if (lines.isEmpty()) {
                if (anchor != null && anchor.lastSeq > 0) {
                    throw IllegalStateException("TAIL_TRUNCATION_DETECTED: anchor at seq=${anchor.lastSeq} but sink is empty")
                }
                if (externalAnchor != null && externalAnchor.lastSeq > 0) {
                    throw IllegalStateException(
                        "TAIL_TRUNCATION_DETECTED: external anchor at seq=${externalAnchor.lastSeq} but sink is empty",
                    )
                }
                if (fileSink != null && fileSink.hasPersistedMetadata()) {
                    throw IllegalStateException(
                        "AUDIT_RECOVERY_UNAVAILABLE: persisted manifest/anchor/shard metadata exists without readable events",
                    )
                }
                if (recoveryMode == RecoveryMode.GENESIS_ONLY && (anchor != null || externalAnchor != null)) {
                    throw IllegalStateException("AUDIT_RECOVERY_UNAVAILABLE: genesis-only logger received an existing anchor")
                }
                return
            }
            if (recoveryMode == RecoveryMode.GENESIS_ONLY) {
                throw IllegalStateException("AUDIT_RECOVERY_UNAVAILABLE: genesis-only logger received a non-empty sink")
            }
            var effectiveAnchor = anchor
            if (fileSink != null) {
                var issue = fileSink.validateRetainedIntegrityForVerification()
                if (issue != null &&
                    (issue.startsWith("AUDIT_MANIFEST_TAIL_MISMATCH") ||
                        issue.startsWith("AUDIT_TAIL_ANCHOR_MISMATCH") ||
                        issue.startsWith("AUDIT_SHARD_HEADER_MISSING") ||
                        issue.startsWith("AUDIT_SHARD_MISSING_OR_UNEXPECTED")) &&
                    fileSink.hasRecoverableMetadataLag()
                ) {
                    // A previous logger appended events and rotated but crashed before the
                    // manifest/anchor caught up. Verify shard bytes and the hash chain BEFORE
                    // rewriting any metadata from the retained tail.
                    fileSink.validateRetainedShardChainsForRecovery()
                    fileSink.reconcileMetadataFromRetainedForRecovery()
                    effectiveAnchor = fileSink.readTailAnchor()
                    issue = fileSink.validateRetainedIntegrityForVerification()
                }
                if (issue != null) {
                    throw IllegalStateException(issue)
                }
            }
            val firstObj = runCatching { MiniJson.parseObject(lines.first()) }.getOrNull()
                ?: throw IllegalStateException("Existing audit chain begins with malformed JSON")
            val firstSeq = (firstObj["seq"] as? com.spatialworkbench.agentcore.json.JsonNumber)?.asLong()
                ?: throw IllegalStateException("Existing audit chain first line has no seq")
            val firstPrev = firstObj.str("prev_hash").orEmpty()
            val manifest = fileSink?.let {
                try {
                    it.readManifestForVerification()
                } catch (err: Throwable) {
                    throw IllegalStateException("AUDIT_MANIFEST_CORRUPT: ${err.message}", err)
                }
            }
            val manifestDropped = (manifest?.get("droppedShardCount")
                as? com.spatialworkbench.agentcore.json.JsonNumber)?.asInt() ?: 0
            if (firstSeq == 1L) {
                if (!CanonicalJsonHasher.constantTimeEquals(firstPrev, GENESIS_PREV_HASH)) {
                    throw IllegalStateException("Existing audit chain begins at seq=1 with non-genesis prev_hash")
                }
            } else if (firstSeq > 1L) {
                val retainedDropped = maxOf(
                    manifestDropped,
                    anchor?.droppedShardCount ?: 0,
                    externalAnchor?.droppedShardCount ?: 0,
                )
                if (retainedDropped <= 0 || !TamperEvidentAuditLogger.isSha256Hex(firstPrev)) {
                    throw IllegalStateException(
                        "AUDIT_HEAD_TRUNCATION_DETECTED: sink begins at seq=$firstSeq without retained shard anchor",
                    )
                }
            } else {
                throw IllegalStateException("Existing audit chain first line has invalid seq=$firstSeq")
            }
            val firstExpectedPrev = if (firstSeq == 1L) GENESIS_PREV_HASH else firstPrev
            val verification = verifyLines(
                lines = lines,
                expectedInitialPrevHash = firstExpectedPrev,
                expectedInitialSeq = firstSeq,
            )
            if (!verification.valid) {
                throw IllegalStateException(
                    "Existing audit chain failed verification at line ${verification.failedLineIndex}: ${verification.reason}",
                )
            }
            val lastSeq = verification.tailSeq
            val lastHash = verification.tailHash
            if (effectiveAnchor == null) {
                throw IllegalStateException("AUDIT_TAIL_ANCHOR_MISSING: existing non-empty sink has no tail anchor")
            }
            validateRequiredAnchor(effectiveAnchor, lastSeq, lastHash, "sink")
            externalAnchor?.let { validateRequiredAnchor(it, lastSeq, lastHash, "external") }
            val effectiveDropped = maxOf(manifestDropped, effectiveAnchor.droppedShardCount, externalAnchor?.droppedShardCount ?: 0)
            if (firstSeq > 1L && effectiveDropped <= 0) {
                throw IllegalStateException("AUDIT_HEAD_TRUNCATION_DETECTED: no dropped shard count recorded")
            }
            if (manifest != null) {
                val manifestTailSeq = (manifest["tailSeq"]
                    as? com.spatialworkbench.agentcore.json.JsonNumber)?.asLong()
                val manifestTailHash = manifest.str("tailHash").orEmpty()
                if (manifestTailSeq == null || !TamperEvidentAuditLogger.isSha256Hex(manifestTailHash)) {
                    throw IllegalStateException("AUDIT_MANIFEST_TAIL_MISSING: manifest has no valid tail anchor")
                }
                validateRequiredAnchor(
                    TailAnchor(manifestTailSeq, manifestTailHash, 0, manifestDropped),
                    lastSeq,
                    lastHash,
                    "manifest",
                )
            }
            nextSeq = lastSeq + 1L
            prevHash = lastHash
            persistedTailSeq = lastSeq
            persistedTailHash = lastHash
            droppedShardCount = effectiveDropped
            sinkRecordCount = sink.readLines().size.toLong()
        }
    }

    private fun validateRequiredAnchor(
        anchor: TailAnchor,
        actualSeq: Long,
        actualHash: String,
        source: String,
    ) {
        if (anchor.lastSeq > actualSeq) {
            throw IllegalStateException(
                "TAIL_TRUNCATION_DETECTED: $source anchor at seq=${anchor.lastSeq} but sink ends at seq=$actualSeq",
            )
        }
        if (anchor.lastSeq < actualSeq) {
            throw IllegalStateException(
                "TAIL_ANCHOR_STALE: $source anchor at seq=${anchor.lastSeq} behind sink seq=$actualSeq",
            )
        }
        if (!TamperEvidentAuditLogger.isSha256Hex(anchor.lastEntryHash)) {
            throw IllegalStateException("AUDIT_TAIL_ANCHOR_CORRUPT: $source anchor hash is invalid")
        }
        if (!CanonicalJsonHasher.constantTimeEquals(anchor.lastEntryHash, actualHash)) {
            throw IllegalStateException("AUDIT_TAIL_ANCHOR_HASH_MISMATCH: $source anchor hash does not match sink tail")
        }
    }

    fun degradedFailureCount(): Long = synchronized(lock) { degradedWriteFailures }

    fun snapshotFallbackBuffer(): List<AuditEvent> = synchronized(lock) { fallbackBuffer.toList() }

    fun expectedTailAnchor(): TailAnchor = synchronized(lock) {
        TailAnchor(persistedTailSeq, persistedTailHash, 0, droppedShardCount)
    }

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
        // A crash can occur after rotation committed (and even after AUDIT_ROTATED was
        // appended) but before the on-disk anchor/manifest caught up. If this process has a
        // pending rotation whose event was already recorded, persist its anchors before
        // accepting the next event. Otherwise continue to write the pending rotation record.
        (sink as? FileAuditSink)?.let { fileSink ->
            val pending = fileSink.peekRotationNotice()
            if (pending?.eventRecorded == true) {
                try {
                    fileSink.reconcileMetadataFromRetainedForRecovery()
                    fileSink.ackRotationNotice(pending)
                    val reconciledAnchor = fileSink.readTailAnchor()
                    if (reconciledAnchor != null) {
                        droppedShardCount = maxOf(droppedShardCount, reconciledAnchor.droppedShardCount)
                    }
                } catch (err: Throwable) {
                    if (failClosed) return@synchronized Result.failure(
                        IOException("AUDIT_WRITE_FAILED: rotation metadata reconciliation failed", err),
                    )
                }
            }
        }

        val fallbackFlushed = fallbackBuffer.isEmpty() ||
            flushFallbackLocked(forceFlush = failClosed || forceFlush)
        if (!fallbackFlushed && failClosed) {
            return@synchronized Result.failure(IOException("AUDIT_WRITE_FAILED: fallback flush failed"))
        }
        if (fallbackBuffer.isEmpty() && persistedTailSeq > 0L && sink is FileAuditSink) {
            val durableTail = currentSinkTailLocked()
            if (durableTail == null ||
                durableTail.first != persistedTailSeq ||
                !CanonicalJsonHasher.constantTimeEquals(durableTail.second, persistedTailHash)
            ) {
                return@synchronized Result.failure(
                    IOException("AUDIT_WRITE_FAILED: durable audit sink no longer matches recovered tail"),
                )
            }
        }
        val externalAnchor = try {
            externalTailAnchorProvider?.invoke()
        } catch (err: Throwable) {
            return@synchronized Result.failure(
                IOException("AUDIT_WRITE_FAILED: external tail anchor unreadable: ${err.message}", err),
            )
        }
        externalAnchor?.let { external ->
            if (external.lastSeq > persistedTailSeq) {
                return@synchronized Result.failure(
                    IOException(
                        "AUDIT_WRITE_FAILED: external anchor seq=${external.lastSeq} is ahead of durable seq=$persistedTailSeq",
                    ),
                )
            }
            if (external.lastSeq < persistedTailSeq ||
                !CanonicalJsonHasher.constantTimeEquals(external.lastEntryHash, persistedTailHash)
            ) {
                return@synchronized Result.failure(
                    IOException("AUDIT_WRITE_FAILED: external tail anchor disagrees with durable tail"),
                )
            }
        }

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
        if (!fallbackFlushed) {
            if (fallbackBuffer.size >= fallbackBufferLimit) {
                degradedWriteFailures++
                return@synchronized Result.failure(
                    IOException("AUDIT_WRITE_FAILED: fallback buffer full; refusing to drop audit events"),
                )
            }
            fallbackBuffer.addLast(event)
            nextSeq = seq + 1L
            prevHash = entryHash
            degradedWriteFailures++
            return@synchronized Result.success(event)
        }

        var appended = false
        var durableTailSeq = seq
        var durableTailHash = entryHash
        // Rotation whose dropped shards are already folded into [droppedShardCount]; the catch
        // block must not add the same notice a second time when it retries the anchor write.
        var appliedRotation: AuditRotationNotice? = null
        return@synchronized try {
            sink.append(line, forceFlush = forceFlush)
            appended = true
            sinkRecordCount++
            var tailSeq = durableTailSeq
            var tailHash = durableTailHash
            val rotation = sink.peekRotationNotice()
            if (rotation != null) {
                appliedRotation = rotation
                val rotatedEvent = buildAuditEvent(
                    AuditEventInput(
                        traceId = input.traceId,
                        taskId = input.taskId,
                        contextId = input.contextId,
                        approvalId = input.approvalId,
                        callerKind = input.callerKind,
                        callerPeerId = input.callerPeerId,
                        callerAgentId = input.callerAgentId,
                        tainted = input.tainted,
                        toolName = input.toolName,
                        effect = input.effect,
                        risk = input.risk,
                        decision = "AUDIT_ROTATED",
                        reasonCode = "SHARD_ROTATED",
                        canonicalArgsSha256 = input.canonicalArgsSha256,
                        argsPreviewRedacted = input.argsPreviewRedacted,
                        outcome = "ROTATED",
                        errorCode = rotation.rotatedFile,
                    ),
                    tailSeq + 1L,
                    clock(),
                    tailHash,
                )
                sink.append(CanonicalJsonHasher.canonicalJson(rotatedEvent.toJsonObject()), forceFlush = forceFlush)
                sinkRecordCount++
                tailSeq = rotatedEvent.seq
                tailHash = rotatedEvent.entryHash
                durableTailSeq = tailSeq
                durableTailHash = tailHash
                droppedShardCount += rotation.droppedShardCount
                if (sink is FileAuditSink) {
                    if (rotation.rotatedShardRetained) {
                        sink.recordClosedShardAnchors(rotation.rotatedFile)
                    }
                }
                sink.markRotationEventRecorded(rotation)
            }
            nextSeq = tailSeq + 1L
            prevHash = tailHash
            persistedTailSeq = tailSeq
            persistedTailHash = tailHash
            sink.writeTailAnchor(
                TailAnchor(
                    lastSeq = tailSeq,
                    lastEntryHash = tailHash,
                    shardCount = 0,
                    droppedShardCount = droppedShardCount,
                ),
            )
            if (rotation != null) sink.ackRotationNotice(rotation)
            val actualTail = currentSinkTailLocked()
            if (actualTail != null &&
                (actualTail.first != tailSeq ||
                    !CanonicalJsonHasher.constantTimeEquals(actualTail.second, tailHash))
            ) {
                throw IOException("AUDIT_WRITE_FAILED: durable sink tail diverged after append")
            }
            Result.success(event)
        } catch (err: Throwable) {
            val actualTail = if (appended) runCatching { currentSinkTailLocked() }.getOrNull() else null
            val effectiveTailSeq = actualTail?.first ?: durableTailSeq
            val effectiveTailHash = actualTail?.second ?: durableTailHash
            val rotationStillPending = sink.peekRotationNotice()
            if (rotationStillPending != null) {
                if (rotationStillPending.rotatedShardRetained) {
                    runCatching { (sink as? FileAuditSink)?.recordClosedShardAnchors(rotationStillPending.rotatedFile) }
                }
                if (rotationStillPending.eventRecorded) {
                    val applied = appliedRotation
                    val alreadyCounted = applied != null &&
                        applied.rotatedFile == rotationStillPending.rotatedFile &&
                        applied.boundarySeq == rotationStillPending.boundarySeq
                    val retryDropped = if (alreadyCounted) {
                        droppedShardCount
                    } else {
                        droppedShardCount + rotationStillPending.droppedShardCount
                    }
                    runCatching { sink.writeTailAnchor(
                        TailAnchor(
                            lastSeq = effectiveTailSeq,
                            lastEntryHash = effectiveTailHash,
                            shardCount = 0,
                            droppedShardCount = retryDropped,
                        ),
                    ) }
                }
            }
            if (appended) {
                // The event (and possibly its AUDIT_ROTATED record) already reached the sink.
                // Advancing to the actually persisted tail prevents a retry from reusing a
                // sequence or forking the hash chain. The caller still receives failure so a
                // security-critical operation observes the metadata/anchor failure.
                degradedWriteFailures++
                nextSeq = effectiveTailSeq + 1L
                prevHash = effectiveTailHash
                persistedTailSeq = effectiveTailSeq
                persistedTailHash = effectiveTailHash
                Result.failure(err)
            } else if (failClosed) {
                Result.failure(err)
            } else if (fallbackBuffer.size >= fallbackBufferLimit) {
                degradedWriteFailures++
                Result.failure(IOException("AUDIT_WRITE_FAILED: fallback buffer full; refusing to drop audit events"))
            } else {
                degradedWriteFailures++
                fallbackBuffer.addLast(event)
                nextSeq = seq + 1L
                prevHash = entryHash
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
        val usingDefaultStart = expectedInitialSeq == 1L && expectedInitialPrevHash == GENESIS_PREV_HASH
        var actualInitialSeq = expectedInitialSeq
        var actualInitialPrev = expectedInitialPrevHash
        if (usingDefaultStart && lines.isNotEmpty()) {
            val first = runCatching { MiniJson.parseObject(lines.first()) }.getOrNull()
            val firstSeq = (first?.get("seq") as? com.spatialworkbench.agentcore.json.JsonNumber)?.asLong()
            if (firstSeq != null && firstSeq > 1L) {
                val manifest = try {
                    (sink as? FileAuditSink)?.readManifestForVerification()
                } catch (err: Throwable) {
                    return AuditChainVerificationResult(
                        valid = false,
                        checkedCount = 0,
                        failedLineIndex = 0,
                        reason = "AUDIT_MANIFEST_CORRUPT: ${err.message}",
                    )
                }
                val declaredDropped = (manifest?.get("droppedShardCount") as? com.spatialworkbench.agentcore.json.JsonNumber)?.asInt() ?: 0
                if (declaredDropped > 0) {
                    actualInitialSeq = firstSeq
                    actualInitialPrev = first!!.str("prev_hash").orEmpty()
                }
            }
            if (firstSeq == 1L &&
                !CanonicalJsonHasher.constantTimeEquals(first!!.str("prev_hash").orEmpty(), GENESIS_PREV_HASH)
            ) {
                return AuditChainVerificationResult(
                    valid = false,
                    checkedCount = 0,
                    failedLineIndex = 0,
                    reason = "GENESIS_PREV_HASH_MISMATCH",
                )
            }
        }
        val result = verifyLines(lines, actualInitialPrev, actualInitialSeq)
        if (!result.valid) return result
        if (sink is FileAuditSink) {
            val shardIssue = verifyRetainedShardManifest(sink, lines)
            if (shardIssue != null) return result.copy(valid = false, reason = shardIssue)
        }
        val anchor = try {
            sink.readTailAnchor()
        } catch (err: Throwable) {
            return result.copy(valid = false, reason = "AUDIT_TAIL_ANCHOR_CORRUPT: ${err.message}")
        }
        if (sink is FileAuditSink && anchor == null) {
            return result.copy(valid = false, reason = "AUDIT_TAIL_ANCHOR_MISSING")
        }
        val externalAnchor = try {
            externalTailAnchorProvider?.invoke()
        } catch (err: Throwable) {
            return result.copy(valid = false, reason = "AUDIT_EXTERNAL_ANCHOR_CORRUPT: ${err.message}")
        }
        for ((source, expected) in listOf("sink" to anchor, "external" to externalAnchor)) {
            if (expected != null && expected.lastSeq > 0) {
                if (result.tailSeq < expected.lastSeq) {
                    return result.copy(
                        valid = false,
                        reason = "TAIL_TRUNCATION_DETECTED: $source expectedSeq=${expected.lastSeq} actualSeq=${result.tailSeq}",
                    )
                }
                if (result.tailSeq > expected.lastSeq || !CanonicalJsonHasher.constantTimeEquals(result.tailHash, expected.lastEntryHash)) {
                    return result.copy(
                        valid = false,
                        reason = "TAIL_ANCHOR_MISMATCH: $source expectedSeq=${expected.lastSeq} actualSeq=${result.tailSeq}",
                    )
                }
            }
        }
        if (persistedTailSeq > 0 && result.tailSeq < persistedTailSeq) {
            return result.copy(
                valid = false,
                reason = "TAIL_TRUNCATION_DETECTED: expectedSeq=$persistedTailSeq actualSeq=${result.tailSeq}",
            )
        } else if (persistedTailSeq > 0 && !CanonicalJsonHasher.constantTimeEquals(result.tailHash, persistedTailHash)) {
            return result.copy(valid = false, reason = "TAIL_ANCHOR_HASH_MISMATCH")
        }
        return result
    }

    private fun verifyRetainedShardManifest(fileSink: FileAuditSink, lines: List<String>): String? {
        // One strict validator for recovery and verification: manifest schema/duplicates,
        // retained file set, every shard line, headers, dropped counts, and exact tail anchor.
        val structuralIssue = fileSink.validateRetainedIntegrityForVerification()
        if (structuralIssue != null) return structuralIssue
        val actualLines = runCatching { fileSink.readLines() }.getOrElse { err ->
            return err.message ?: "AUDIT_RETAINED_INTEGRITY_INVALID"
        }
        if (actualLines != lines) return "AUDIT_MANIFEST_LINES_MISMATCH"
        return null
    }

    private fun verifyLines(
        lines: List<String>,
        expectedInitialPrevHash: String,
        expectedInitialSeq: Long,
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
            tailSeq = expectedSeq - 1L,
        )
    }

    private fun flushFallbackLocked(forceFlush: Boolean): Boolean {
        if (fallbackBuffer.isEmpty()) return true
        // Make sure the persisted sink really ends at our acknowledged tail before appending
        // buffered events. A mismatch means either an external writer or tampering: refuse
        // to write rather than forking the hash chain.
        val initialTail = currentSinkTailLocked() ?: return false
        if (initialTail.first != persistedTailSeq ||
            !CanonicalJsonHasher.constantTimeEquals(initialTail.second, persistedTailHash)
        ) {
            return false
        }
        while (fallbackBuffer.isNotEmpty()) {
            val event = fallbackBuffer.peekFirst()
            if (event.seq != persistedTailSeq + 1L ||
                !CanonicalJsonHasher.constantTimeEquals(event.prevHash, persistedTailHash)
            ) {
                return false
            }
            val line = CanonicalJsonHasher.canonicalJson(event.toJsonObject())
            var appended = false
            var effectiveSeq = persistedTailSeq
            var effectiveHash = persistedTailHash
            var rotatedForRechain: AuditEvent? = null
            val ok = runCatching {
                sink.append(line, forceFlush = forceFlush)
                appended = true
                sinkRecordCount++
                effectiveSeq = event.seq
                effectiveHash = event.entryHash
                val rotation = sink.peekRotationNotice()
                if (rotation != null) {
                    val rotatedEvent = buildAuditEvent(
                        AuditEventInput(
                            traceId = event.traceId,
                            taskId = event.taskId,
                            contextId = event.contextId,
                            approvalId = event.approvalId,
                            callerKind = CallerKind.valueOf(event.callerKind),
                            callerPeerId = event.callerPeerId,
                            callerAgentId = event.callerAgentId,
                            tainted = event.tainted,
                            toolName = event.toolName,
                            effect = AcpEffectClass.fromWireId(event.effect) ?: AcpEffectClass.DESTRUCTIVE,
                            risk = RiskTier.fromWireId(event.risk) ?: RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
                            decision = "AUDIT_ROTATED",
                            reasonCode = "SHARD_ROTATED",
                            canonicalArgsSha256 = event.canonicalArgsSha256,
                            argsPreviewRedacted = event.argsPreviewRedacted,
                            outcome = "ROTATED",
                            errorCode = rotation.rotatedFile,
                        ),
                        event.seq + 1L,
                        clock(),
                        event.entryHash,
                    )
                    sink.append(CanonicalJsonHasher.canonicalJson(rotatedEvent.toJsonObject()), forceFlush = forceFlush)
                    sinkRecordCount++
                    effectiveSeq = rotatedEvent.seq
                    effectiveHash = rotatedEvent.entryHash
                    rotatedForRechain = rotatedEvent
                    if (sink is FileAuditSink && rotation.rotatedShardRetained) {
                        sink.recordClosedShardAnchors(rotation.rotatedFile)
                    }
                    sink.markRotationEventRecorded(rotation)
                }
                val newDropped = if (rotation != null) droppedShardCount + rotation.droppedShardCount else droppedShardCount
                sink.writeTailAnchor(
                    TailAnchor(
                        lastSeq = effectiveSeq,
                        lastEntryHash = effectiveHash,
                        shardCount = 0,
                        droppedShardCount = newDropped,
                    ),
                )
                if (rotation != null) sink.ackRotationNotice(rotation)
                val actualTail = currentSinkTailLocked()
                if (actualTail == null ||
                    actualTail.first != effectiveSeq ||
                    !CanonicalJsonHasher.constantTimeEquals(actualTail.second, effectiveHash)
                ) {
                    throw IOException("AUDIT_WRITE_FAILED: durable sink tail diverged after fallback flush")
                }
                if (rotation != null) {
                    droppedShardCount = newDropped
                    fallbackBuffer.removeFirst()
                    rechainBufferedAfterLocked(rotatedForRechain!!)
                } else {
                    fallbackBuffer.removeFirst()
                }
                persistedTailSeq = effectiveSeq
                persistedTailHash = effectiveHash
                nextSeq = effectiveSeq + 1L
                prevHash = effectiveHash
            }.isSuccess
            if (!ok) {
                // Reconcile in-memory sequence with what actually reached the sink. If an
                // append landed but metadata failed, the buffer is rechained relative to the
                // real sink tail on the next call instead of reusing seq/prev_hash.
                val actualTail = runCatching { currentSinkTailLocked() }.getOrNull()
                if (actualTail != null) {
                    effectiveSeq = actualTail.first
                    effectiveHash = actualTail.second
                }
                persistedTailSeq = effectiveSeq
                persistedTailHash = effectiveHash
                nextSeq = effectiveSeq + 1L
                prevHash = effectiveHash
                if (appended && fallbackBuffer.isNotEmpty()) {
                    val dropped = fallbackBuffer.removeFirst()
                    val lastPersisted = dropped.copy(
                        seq = effectiveSeq,
                        prevHash = dropped.prevHash,
                        entryHash = effectiveHash,
                    )
                    rechainBufferedAfterLocked(lastPersisted)
                }
                val pending = sink.peekRotationNotice()
                if (pending != null && pending.eventRecorded) {
                    val newDropped = droppedShardCount + pending.droppedShardCount
                    runCatching {
                        sink.writeTailAnchor(
                            TailAnchor(
                                lastSeq = effectiveSeq,
                                lastEntryHash = effectiveHash,
                                shardCount = 0,
                                droppedShardCount = newDropped,
                            ),
                        )
                    }.onSuccess {
                        droppedShardCount = newDropped
                        sink.ackRotationNotice(pending)
                    }
                }
                return false
            }
        }
        return true
    }

    private fun currentSinkTailLocked(): Pair<Long, String>? {
        val anchor = runCatching { sink.readTailAnchor() }.getOrNull()
        if (anchor != null) return anchor.lastSeq to anchor.lastEntryHash
        val lastLine = runCatching { sink.readLines().lastOrNull() }.getOrNull() ?: return 0L to GENESIS_PREV_HASH
        val obj = runCatching { MiniJson.parseObject(lastLine) }.getOrNull() ?: return null
        val seq = (obj["seq"] as? com.spatialworkbench.agentcore.json.JsonNumber)?.asLong() ?: return null
        val hash = obj.str("entry_hash").orEmpty()
        if (hash.length != 64) return null
        return seq to hash
    }

    private fun rechainBufferedAfterLocked(rotatedEvent: AuditEvent) {
        if (fallbackBuffer.isEmpty()) return
        val pending = fallbackBuffer.toList()
        fallbackBuffer.clear()
        var seq = rotatedEvent.seq
        var prev = rotatedEvent.entryHash
        pending.forEach { old ->
            seq += 1L
            val rebuilt = buildAuditEvent(
                AuditEventInput(
                    traceId = old.traceId,
                    taskId = old.taskId,
                    contextId = old.contextId,
                    approvalId = old.approvalId,
                    callerKind = CallerKind.valueOf(old.callerKind),
                    callerPeerId = old.callerPeerId,
                    callerAgentId = old.callerAgentId,
                    tainted = old.tainted,
                    toolName = old.toolName,
                    effect = AcpEffectClass.fromWireId(old.effect) ?: AcpEffectClass.DESTRUCTIVE,
                    risk = RiskTier.fromWireId(old.risk) ?: RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
                    decision = old.decision,
                    reasonCode = old.reasonCode,
                    canonicalArgsSha256 = old.canonicalArgsSha256,
                    argsPreviewRedacted = old.argsPreviewRedacted,
                    outcome = old.outcome,
                    durationMs = old.durationMs,
                    errorCode = old.errorCode,
                ),
                seq,
                old.timestampUnixMs,
                prev,
            )
            fallbackBuffer.addLast(rebuilt)
            prev = rebuilt.entryHash
        }
    }

    private fun buildAuditEvent(
        input: AuditEventInput,
        seq: Long,
        ts: Long,
        prev: String,
    ): AuditEvent {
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
        return AuditEvent(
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

        internal fun isSha256Hex(value: String): Boolean =
            value.length == 64 && value.all { it in "0123456789abcdef" }
    }
}
