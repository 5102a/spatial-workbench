package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.acp.AcpActionOutcome
import com.spatialworkbench.acp.AcpWorkspaceFileEntry
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * Stable sensitivity classification for a workspace-relative path.
 *
 * `skills` and every path beneath it (case-insensitive, Windows trailing dot/space aliases included, and
 * paths that resolve into `skills/` through `.`/`..`) are [SENSITIVE_SKILLS] so the caller can
 * elevate them to T3. Invalid, absolute, or escaping paths fail closed as [SENSITIVE_SKILLS].
 */
enum class WorkspacePathClass {
    STANDARD,
    SENSITIVE_SKILLS,
}

internal fun interface WorkspaceLinkDetector {
    fun isLink(path: Path): Boolean
}

internal object DefaultWorkspaceLinkDetector : WorkspaceLinkDetector {
    override fun isLink(path: Path): Boolean {
        if (Files.isSymbolicLink(path)) return true
        val attrs = runCatching {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull() ?: return false
        // Windows junctions are reparse points that NIO reports as `isOther` (often alongside
        // `isDirectory`) under NOFOLLOW_LINKS, while `Files.isSymbolicLink` returns false.
        return attrs.isSymbolicLink || attrs.isOther
    }
}

/**
 * Strictly sandboxed UTF-8 file storage rooted inside app-private `<filesDir>/agent-workspace/`
 * so 星澜 (Nova) can safely create, read, list, append, and delete notes, summaries, task plans,
 * and custom skill documents without ever escaping the sandbox boundary.
 *
 * Security guarantees:
 * - Traversal (`..`), `.` segments, absolute paths, drive/UNC paths, NULs, ADS (`:`), Windows
 *   trailing dot/space aliases, and reserved device names are rejected on every platform.
 * - Symbolic links and junctions (Windows) are rejected at every path segment and excluded from
 *   directory listings; writes are additionally checked against the real path of the nearest
 *   existing ancestor, so a link pointing outside the root can never be written through.
 * - [classifyPath] marks the entire `skills/` subtree as [WorkspacePathClass.SENSITIVE_SKILLS] for T3 elevation.
 */
class SpatialWorkspaceSandbox internal constructor(
    private val rootDir: File,
    private val linkDetector: WorkspaceLinkDetector,
) {
    constructor(rootDir: File) : this(rootDir, DefaultWorkspaceLinkDetector)

    private fun ensureRoot(): Path {
        val rawPath = rootDir.toPath()
        if (!Files.exists(rawPath, LinkOption.NOFOLLOW_LINKS)) {
            rootDir.mkdirs()
        }
        return runCatching { rawPath.toRealPath() }
            .getOrElse { runCatching { rootDir.canonicalFile.toPath() }.getOrElse { rawPath.toAbsolutePath().normalize() } }
    }

    private fun resolveSafe(relativePath: String, allowRoot: Boolean = false): Result<Path> {
        val raw = relativePath.trim().replace('\\', '/')
        if (raw.isEmpty()) {
            return if (allowRoot) Result.success(ensureRoot())
            else Result.failure(IllegalArgumentException("Path must not be empty"))
        }
        if (raw.startsWith("/") || raw.contains('\u0000') || DRIVE_PREFIX.containsMatchIn(raw)) {
            return Result.failure(SecurityException("Absolute or invalid path is not allowed: '$relativePath'"))
        }
        val segments = raw.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            return Result.failure(IllegalArgumentException("Path must not be empty"))
        }
        for (segment in segments) {
            if (segment == ".." || segment == ".") {
                return Result.failure(SecurityException("Path traversal ('..') is blocked inside workspace sandbox"))
            }
            if (!isSafeSegment(segment)) {
                return Result.failure(SecurityException("Ambiguous or reserved path segment is blocked: '$segment'"))
            }
        }
        val root = ensureRoot()
        var current = root
        for (segment in segments) {
            current = current.resolve(segment)
            if (linkDetector.isLink(current)) {
                return Result.failure(SecurityException("Symbolic link or junction is blocked inside workspace sandbox"))
            }
        }
        val realCandidate = resolveRealAllowMissing(current, root)
            ?: return Result.failure(SecurityException("Resolved path escapes workspace sandbox"))
        if (!realCandidate.startsWith(root)) {
            return Result.failure(SecurityException("Resolved path escapes workspace sandbox"))
        }
        if (!allowRoot && realCandidate == root) {
            return Result.failure(IllegalArgumentException("Target must be a file inside workspace"))
        }
        return Result.success(realCandidate)
    }

    private fun resolveRealAllowMissing(candidate: Path, root: Path): Path? {
        var existing: Path? = candidate
        val missing = ArrayDeque<String>()
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            val name = existing.fileName?.toString() ?: return null
            missing.addFirst(name)
            existing = existing.parent
        }
        if (existing == null) return null
        val existingReal = runCatching { existing.toRealPath() }.getOrNull() ?: return null
        if (!existingReal.startsWith(root)) return null
        var resolved = existingReal
        for (name in missing) {
            resolved = resolved.resolve(name)
        }
        return resolved.normalize()
    }

    fun listFiles(subDir: String = ""): List<AcpWorkspaceFileEntry> {
        val root = ensureRoot()
        val basePath = resolveSafe(subDir, allowRoot = true).getOrNull() ?: return emptyList()
        val base = basePath.toFile()
        if (!base.exists() || !base.isDirectory) return emptyList()
        val out = ArrayList<AcpWorkspaceFileEntry>()
        fun walk(dir: File, depth: Int) {
            if (depth > 4 || out.size >= MAX_LIST_ENTRIES) return
            dir.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { child ->
                if (out.size >= MAX_LIST_ENTRIES) return@forEach
                val childPath = child.toPath()
                if (linkDetector.isLink(childPath)) return@forEach
                val realPath = runCatching { childPath.toRealPath() }.getOrNull() ?: return@forEach
                if (!realPath.startsWith(root)) return@forEach
                val rel = root.relativize(realPath).toString().replace('\\', '/')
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
        val targetPath = resolveSafe(relativePath).getOrElse { err ->
            return AcpActionOutcome(ok = false, summary = err.message ?: "Invalid path", error = "SANDBOX_PATH_DENIED")
        }
        val target = targetPath.toFile()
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
        val targetPath = resolveSafe(relativePath).getOrElse { err ->
            return AcpActionOutcome(ok = false, summary = err.message ?: "Invalid path", error = "SANDBOX_PATH_DENIED")
        }
        val target = targetPath.toFile()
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
        if (!target.exists() && countFiles(root, root.toFile(), 0) >= MAX_TOTAL_FILES) {
            return AcpActionOutcome(
                ok = false,
                summary = "Workspace sandbox reached max file limit ($MAX_TOTAL_FILES)",
                error = "WORKSPACE_QUOTA_REACHED",
            )
        }
        val parent = targetPath.parent
        if (parent != null) {
            Files.createDirectories(parent)
        }
        if (append && target.exists()) {
            target.appendText(content, StandardCharsets.UTF_8)
        } else {
            target.writeText(content, StandardCharsets.UTF_8)
        }
        val rel = root.relativize(targetPath).toString().replace('\\', '/')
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
        }.toFile()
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

    private fun countFiles(root: Path, dir: File, depth: Int): Int {
        if (depth > 5) return 0
        var count = 0
        dir.listFiles()?.forEach { child ->
            val childPath = child.toPath()
            if (linkDetector.isLink(childPath)) return@forEach
            val realPath = runCatching { childPath.toRealPath() }.getOrNull() ?: return@forEach
            if (!realPath.startsWith(root)) return@forEach
            if (child.isDirectory) {
                count += countFiles(root, child, depth + 1)
            } else if (child.isFile) {
                count += 1
            }
        }
        return count
    }

    companion object {
        private const val MAX_FILE_BYTES = 256 * 1024L
        private const val MAX_TOTAL_FILES = 200
        private const val MAX_LIST_ENTRIES = 120

        private val DRIVE_PREFIX = Regex("^[A-Za-z]:")
        private val WINDOWS_RESERVED_NAMES = Regex(
            "^(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?$",
            RegexOption.IGNORE_CASE,
        )
        private val FORBIDDEN_SEGMENT_CHARS = setOf(':', '*', '?', '<', '>', '|', '"')

        private fun isSafeSegment(segment: String): Boolean {
            if (segment.endsWith('.') || segment.endsWith(' ')) return false
            if (segment.any { it in FORBIDDEN_SEGMENT_CHARS }) return false
            if (WINDOWS_RESERVED_NAMES.matches(segment)) return false
            return true
        }

        /**
         * Classify a workspace-relative path. `skills` and every path beneath it are always
         * [WorkspacePathClass.SENSITIVE_SKILLS]; case, separators, leading `./`, and `..`
         * traversal are normalized before classification. Empty, invalid, absolute, escaping,
         * reserved, trailing dot/space, or otherwise ambiguous input fails closed as
         * [WorkspacePathClass.SENSITIVE_SKILLS].
         */
        fun classifyPath(relativePath: String): WorkspacePathClass {
            val segments = classificationSegments(relativePath) ?: return WorkspacePathClass.SENSITIVE_SKILLS
            return if (segments.firstOrNull() == "skills") {
                WorkspacePathClass.SENSITIVE_SKILLS
            } else {
                WorkspacePathClass.STANDARD
            }
        }

        fun isSensitivePath(relativePath: String): Boolean =
            classifyPath(relativePath) == WorkspacePathClass.SENSITIVE_SKILLS

        private fun classificationSegments(raw: String): List<String>? {
            val cleaned = raw.trim().replace('\\', '/')
            if (cleaned.isEmpty() || cleaned.contains('\u0000') || cleaned.startsWith("/") || DRIVE_PREFIX.containsMatchIn(cleaned)) {
                return null
            }
            val stack = ArrayList<String>()
            for (part in cleaned.split('/')) {
                if (part.isEmpty() || part == ".") continue
                if (part == "..") {
                    if (stack.isEmpty()) return null
                    stack.removeAt(stack.size - 1)
                } else {
                    if (!isSafeSegment(part)) return null
                    stack += part.trimEnd('.', ' ').lowercase(Locale.ROOT)
                }
            }
            if (stack.isEmpty()) return null
            return stack
        }
    }
}
