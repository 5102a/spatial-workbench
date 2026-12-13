package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.acp.AcpActionOutcome
import com.spatialworkbench.acp.AcpWorkspaceFileEntry
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Strictly sandboxed UTF-8 file storage rooted inside app-private `<filesDir>/agent-workspace/`
 * so星澜 (Nova) can safely create, read, list, append, and delete notes, summaries, task plans,
 * and custom skill documents without ever escaping the sandbox boundary.
 */
class SpatialWorkspaceSandbox(
    private val rootDir: File,
) {
    private fun ensureRoot(): File {
        if (!rootDir.exists()) rootDir.mkdirs()
        return rootDir.canonicalFile
    }

    private fun resolveSafe(relativePath: String, allowRoot: Boolean = false): Result<File> {
        val raw = relativePath.trim().replace('\\', '/')
        if (raw.isEmpty()) {
            return if (allowRoot) Result.success(ensureRoot())
            else Result.failure(IllegalArgumentException("Path must not be empty"))
        }
        if (raw.startsWith("/") || raw.contains('\u0000') || Regex("^[A-Za-z]:").containsMatchIn(raw)) {
            return Result.failure(SecurityException("Absolute or invalid path is not allowed: '$relativePath'"))
        }
        val segments = raw.split('/').filter { it.isNotEmpty() }
        if (segments.any { it == ".." || it == "." }) {
            return Result.failure(SecurityException("Path traversal ('..') is blocked inside workspace sandbox"))
        }
        val root = ensureRoot()
        val candidate = File(root, segments.joinToString(File.separator)).canonicalFile
        val rootPath = root.toPath()
        val candPath = candidate.toPath()
        if (!candPath.startsWith(rootPath)) {
            return Result.failure(SecurityException("Resolved path escapes workspace sandbox"))
        }
        if (!allowRoot && candPath == rootPath) {
            return Result.failure(IllegalArgumentException("Target must be a file inside workspace"))
        }
        return Result.success(candidate)
    }

    fun listFiles(subDir: String = ""): List<AcpWorkspaceFileEntry> {
        val root = ensureRoot()
        val base = resolveSafe(subDir, allowRoot = true).getOrNull() ?: return emptyList()
        if (!base.exists() || !base.isDirectory) return emptyList()
        val rootPath = root.toPath()
        val out = ArrayList<AcpWorkspaceFileEntry>()
        fun walk(dir: File, depth: Int) {
            if (depth > 4 || out.size >= MAX_LIST_ENTRIES) return
            dir.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { child ->
                if (out.size >= MAX_LIST_ENTRIES) return@forEach
                val canonPath = runCatching { child.canonicalFile.toPath() }.getOrNull() ?: return@forEach
                if (!canonPath.startsWith(rootPath)) return@forEach
                val rel = rootPath.relativize(canonPath).toString().replace('\\', '/')
                if (child.isDirectory) {
                    out += AcpWorkspaceFileEntry(
                        path = "$rel/",
                        sizeBytes = 0L,
                        lastModifiedMs = child.lastModified(),
                        isDirectory = true,
                    )
                    walk(child, depth + 1)
                } else if (child.isFile) {
                    out += AcpWorkspaceFileEntry(
                        path = rel,
                        sizeBytes = child.length(),
                        lastModifiedMs = child.lastModified(),
                        isDirectory = false,
                    )
                }
            }
        }
        walk(base, 0)
        return out
    }

    fun readFile(relativePath: String, maxChars: Int = 12_000): AcpActionOutcome {
        val target = resolveSafe(relativePath).getOrElse { err ->
            return AcpActionOutcome(ok = false, summary = err.message ?: "Invalid path", error = "SANDBOX_PATH_DENIED")
        }
        if (!target.exists() || !target.isFile) {
            return AcpActionOutcome(
                ok = false,
                summary = "File '$relativePath' does not exist in agent workspace",
                error = "FILE_NOT_FOUND",
                fixHint = "Call workspace.list_files to inspect existing files.",
            )
        }
        if (target.length() > MAX_FILE_BYTES) {
            return AcpActionOutcome(
                ok = false,
                summary = "File exceeds ${MAX_FILE_BYTES / 1024}KB sandbox read limit",
                error = "FILE_TOO_LARGE",
            )
        }
        val text = target.readText(StandardCharsets.UTF_8)
        val truncated = text.length > maxChars
        val body = if (truncated) text.take(maxChars) else text
        return AcpActionOutcome(
            ok = true,
            summary = "Read '${relativePath.trim()}' (${body.length} chars)",
            payload = jsonObject {
                put("path", relativePath.trim().replace('\\', '/'))
                put("sizeBytes", target.length())
                put("truncated", truncated)
                put("content", body)
            },
        )
    }

    fun writeFile(relativePath: String, content: String, append: Boolean = false): AcpActionOutcome {
        val target = resolveSafe(relativePath).getOrElse { err ->
            return AcpActionOutcome(ok = false, summary = err.message ?: "Invalid path", error = "SANDBOX_PATH_DENIED")
        }
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        val existingLen = if (append && target.exists()) target.length() else 0L
        if (existingLen + bytes.size > MAX_FILE_BYTES) {
            return AcpActionOutcome(
                ok = false,
                summary = "Write exceeds ${MAX_FILE_BYTES / 1024}KB per-file sandbox limit",
                error = "FILE_TOO_LARGE",
            )
        }
        val root = ensureRoot()
        if (!target.exists() && countFiles(root) >= MAX_TOTAL_FILES) {
            return AcpActionOutcome(
                ok = false,
                summary = "Workspace sandbox reached max file limit ($MAX_TOTAL_FILES)",
                error = "WORKSPACE_QUOTA_REACHED",
            )
        }
        target.parentFile?.mkdirs()
        if (append && target.exists()) {
            target.appendText(content, StandardCharsets.UTF_8)
        } else {
            target.writeText(content, StandardCharsets.UTF_8)
        }
        val rel = root.toPath().relativize(target.canonicalFile.toPath()).toString().replace('\\', '/')
        return AcpActionOutcome(
            ok = true,
            summary = "${if (append) "Appended to" else "Saved"} '$rel' (${target.length()} bytes)",
            payload = jsonObject {
                put("path", rel)
                put("sizeBytes", target.length())
                put("append", append)
            },
        )
    }

    fun deleteFile(relativePath: String): AcpActionOutcome {
        val target = resolveSafe(relativePath).getOrElse { err ->
            return AcpActionOutcome(ok = false, summary = err.message ?: "Invalid path", error = "SANDBOX_PATH_DENIED")
        }
        if (!target.exists()) {
            return AcpActionOutcome(ok = false, summary = "File '$relativePath' not found", error = "FILE_NOT_FOUND")
        }
        if (target.isDirectory) {
            return AcpActionOutcome(ok = false, summary = "Refusing to delete directory '$relativePath'", error = "IS_DIRECTORY")
        }
        val deleted = target.delete()
        return AcpActionOutcome(
            ok = deleted,
            summary = if (deleted) "Deleted '${relativePath.trim()}'" else "Failed to delete '${relativePath.trim()}'",
            error = if (deleted) null else "DELETE_FAILED",
        )
    }

    private fun countFiles(dir: File): Int {
        var count = 0
        dir.walkTopDown().maxDepth(5).forEach { if (it.isFile) count++ }
        return count
    }

    companion object {
        private const val MAX_FILE_BYTES = 256 * 1024L
        private const val MAX_TOTAL_FILES = 200
        private const val MAX_LIST_ENTRIES = 120
    }
}
