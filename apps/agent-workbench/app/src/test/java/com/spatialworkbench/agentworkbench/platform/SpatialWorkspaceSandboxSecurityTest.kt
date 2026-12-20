package com.spatialworkbench.agentworkbench.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialWorkspaceSandboxSecurityTest {
    private fun tryCreateDirectoryLink(link: File, target: File): Boolean {
        return try {
            if (File.separatorChar == '\\') {
                val process = ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.absolutePath, target.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                val finished = process.waitFor(10, TimeUnit.SECONDS)
                if (!finished) process.destroyForcibly()
                finished && process.exitValue() == 0 && link.exists()
            } else {
                Files.createSymbolicLink(link.toPath(), target.toPath())
                Files.isSymbolicLink(link.toPath())
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun removeDirectoryLink(link: File) {
        runCatching {
            if (File.separatorChar == '\\') {
                val process = ProcessBuilder("cmd.exe", "/c", "rmdir", link.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                process.waitFor(10, TimeUnit.SECONDS)
            } else {
                Files.deleteIfExists(link.toPath())
            }
        }
    }

    @Test
    fun classifiesSkillsPathsAsSensitiveAndOtherPathsAsStandard() {
        val sensitive = listOf(
            "",
            "   ",
            ".",
            "./",
            "CON",
            "notes/a:b",
            "notes/trailing.",
            "skills",
            "skills/a.md",
            "skills/evil.md",
            "skills/sub/plan.md",
            "Skills/Evil.MD",
            "./skills/a.md",
            "skills\\sub\\a.md",
            "/skills/a.md",
            "skills./a.md",
            "skills /a.md",
            "notes/../skills/a.md",
            "../skills/a.md",
            "C:/skills/a.md",
            "notes/../../escape.md",
        )
        for (path in sensitive) {
            assertEquals(
                "Expected SENSITIVE_SKILLS for '$path'",
                WorkspacePathClass.SENSITIVE_SKILLS,
                SpatialWorkspaceSandbox.classifyPath(path),
            )
            assertTrue("Expected isSensitivePath true for '$path'", SpatialWorkspaceSandbox.isSensitivePath(path))
        }
        val standard = listOf(
            "notes/a.md",
            "notes/plan.md",
            "notes/skills.md",
            "notskills/a.md",
            "skills2/a.md",
            "tasks/skills/a.md",
            "notes/../notes/plan.md",
            "a/b/c.txt",
        )
        for (path in standard) {
            assertEquals(
                "Expected STANDARD for '$path'",
                WorkspacePathClass.STANDARD,
                SpatialWorkspaceSandbox.classifyPath(path),
            )
            assertFalse("Expected isSensitivePath false for '$path'", SpatialWorkspaceSandbox.isSensitivePath(path))
        }
    }

    @Test
    fun blocksTraversalAbsoluteAndAmbiguousPathsAndKeepsLegalFiles() {
        val base = Files.createTempDirectory("spatial-sandbox-sec").toFile()
        try {
            val root = File(base, "workspace")
            val outside = File(base, "escape.txt")
            val sandbox = SpatialWorkspaceSandbox(root)

            val writeNote = sandbox.writeFile("notes/plan.md", "# Plan\nReview at 10:00\n")
            assertTrue(writeNote.ok)
            val appendNote = sandbox.writeFile("notes/plan.md", "Check A2A", append = true)
            assertTrue(appendNote.ok)
            val deep = sandbox.writeFile("notes/sub/deep.md", "deep")
            assertTrue(deep.ok)
            val skill = sandbox.writeFile("skills/guide.md", "sensitive skill content")
            assertTrue(skill.ok)
            val readNote = sandbox.readFile("notes/plan.md")
            assertTrue(readNote.ok)
            assertTrue(readNote.payload.str("content").orEmpty().contains("Check A2A"))
            val listed = sandbox.listFiles()
            assertTrue(listed.any { it.path == "notes/plan.md" })
            assertTrue(listed.any { it.path == "notes/sub/deep.md" })
            assertTrue(listed.any { it.path == "skills/guide.md" })
            assertEquals(
                WorkspacePathClass.SENSITIVE_SKILLS,
                SpatialWorkspaceSandbox.classifyPath("skills/guide.md"),
            )

            val denied = listOf(
                "../escape.txt",
                "notes/../../escape.txt",
                "/etc/passwd",
                "\\\\server\\share\\x",
                "C:/Windows/System32/evil.txt",
                "notes/file.txt:ads",
                "notes/trailing.",
                "CON",
                "notes/NUL.txt",
                "notes/file*",
                "notes/./plan.md",
                ".",
                "..",
            )
            for (path in denied) {
                val write = sandbox.writeFile(path, "pwn")
                assertFalse("write must be denied for '$path'", write.ok)
                assertEquals("write error code for '$path'", "SANDBOX_PATH_DENIED", write.error)
                assertFalse("read must be denied for '$path'", sandbox.readFile(path).ok)
                assertFalse("delete must be denied for '$path'", sandbox.deleteFile(path).ok)
            }
            assertFalse(outside.exists())

            val deleted = sandbox.deleteFile("notes/sub/deep.md")
            assertTrue(deleted.ok)
            assertFalse(sandbox.readFile("notes/sub/deep.md").ok)
            assertTrue(sandbox.writeFile("skills/guide.md", "updated", append = true).ok)
            val updated = sandbox.readFile("skills/guide.md")
            assertTrue(updated.ok)
            assertTrue(updated.payload.str("content").orEmpty().contains("updated"))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun rejectsSymlinkAndJunctionEscapeWritesReadsAndDeletes() {
        val base = Files.createTempDirectory("spatial-sandbox-link").toFile()
        val root = File(base, "workspace")
        val outside = File(base, "outside")
        val link = File(root, "linked")
        try {
            assertTrue(root.mkdirs())
            assertTrue(outside.mkdirs())
            val secret = File(outside, "secret.txt")
            secret.writeText("outside secret", Charsets.UTF_8)
            val linkReady = tryCreateDirectoryLink(link, outside)
            val injected = WorkspaceLinkDetector { path: Path -> path.fileName?.toString() == "linked" }
            val sandbox = if (linkReady) {
                SpatialWorkspaceSandbox(root)
            } else {
                SpatialWorkspaceSandbox(root, injected)
            }

            val writeOut = sandbox.writeFile("linked/escape.md", "pwn")
            assertFalse(writeOut.ok)
            assertEquals("SANDBOX_PATH_DENIED", writeOut.error)
            assertFalse(File(outside, "escape.md").exists())
            assertFalse(sandbox.readFile("linked/secret.txt").ok)
            assertFalse(sandbox.writeFile("linked/secret.txt", "overwritten").ok)
            assertEquals("outside secret", secret.readText(Charsets.UTF_8))
            assertFalse(sandbox.deleteFile("linked/secret.txt").ok)
            assertTrue(secret.exists())
            val listed = sandbox.listFiles()
            assertFalse("listFiles must not expose link target contents", listed.any { it.path.contains("linked") })
            assertFalse("listFiles must not expose outside files", listed.any { it.path.contains("secret.txt") })

            val legal = sandbox.writeFile("notes/ok.md", "safe")
            assertTrue(legal.ok)
            val readLegal = sandbox.readFile("notes/ok.md")
            assertTrue(readLegal.ok)
            assertEquals("safe", readLegal.payload.str("content"))
        } finally {
            removeDirectoryLink(link)
            base.deleteRecursively()
        }
    }

    @Test
    fun defaultLinkDetectorFlagsRealJunctionOrSymlink() {
        val base = Files.createTempDirectory("spatial-sandbox-detect").toFile()
        val target = File(base, "target")
        val link = File(base, "link")
        try {
            assertTrue(target.mkdirs())
            val ready = tryCreateDirectoryLink(link, target)
            assertTrue("Host must support creating a real junction/symlink for link-detector coverage", ready)
            assertTrue(
                "DefaultWorkspaceLinkDetector must identify a real junction/symlink",
                DefaultWorkspaceLinkDetector.isLink(link.toPath()),
            )
            assertFalse(
                "DefaultWorkspaceLinkDetector must not flag a regular directory",
                DefaultWorkspaceLinkDetector.isLink(target.toPath()),
            )
        } finally {
            removeDirectoryLink(link)
            base.deleteRecursively()
        }
    }

    @Test
    fun rejectsLinkPointingInsideRootWithDefaultDetector() {
        val base = Files.createTempDirectory("spatial-sandbox-innerlink").toFile()
        val root = File(base, "workspace")
        val real = File(root, "real")
        val link = File(root, "linked")
        try {
            assertTrue(real.mkdirs())
            val secret = File(real, "secret.txt")
            secret.writeText("inside secret", Charsets.UTF_8)
            val linkReady = tryCreateDirectoryLink(link, real)
            val sandbox = if (linkReady) {
                SpatialWorkspaceSandbox(root)
            } else {
                SpatialWorkspaceSandbox(
                    root,
                    WorkspaceLinkDetector { path: Path -> path.fileName?.toString() == "linked" },
                )
            }

            val writeThroughLink = sandbox.writeFile("linked/escape.md", "pwn")
            assertFalse(writeThroughLink.ok)
            assertEquals("SANDBOX_PATH_DENIED", writeThroughLink.error)
            assertFalse(File(real, "escape.md").exists())

            val readThroughLink = sandbox.readFile("linked/secret.txt")
            assertFalse(readThroughLink.ok)
            assertEquals("SANDBOX_PATH_DENIED", readThroughLink.error)

            val deleteThroughLink = sandbox.deleteFile("linked/secret.txt")
            assertFalse(deleteThroughLink.ok)
            assertEquals("SANDBOX_PATH_DENIED", deleteThroughLink.error)
            assertTrue(secret.exists())

            val overwriteThroughLink = sandbox.writeFile("linked/secret.txt", "overwritten")
            assertFalse(overwriteThroughLink.ok)
            assertEquals("SANDBOX_PATH_DENIED", overwriteThroughLink.error)
            assertEquals("inside secret", secret.readText(Charsets.UTF_8))

            assertFalse(sandbox.listFiles().any { it.path.startsWith("linked") })
            assertTrue(sandbox.writeFile("notes/ok.md", "safe").ok)
        } finally {
            removeDirectoryLink(link)
            base.deleteRecursively()
        }
    }

    @Test
    fun rejectsInjectedLinksAndContainmentEscapeDeterministically() {
        val base = Files.createTempDirectory("spatial-sandbox-inject").toFile()
        try {
            val root = File(base, "workspace")
            val visible = File(root, "notes/visible.md")
            val linkedDir = File(root, "linked")
            val nested = File(linkedDir, "inner.md")
            val aliasFile = File(root, "alias.md")
            assertTrue(root.mkdirs())
            assertTrue(linkedDir.mkdirs())
            assertTrue(visible.parentFile!!.mkdirs())
            visible.writeText("visible", Charsets.UTF_8)
            nested.writeText("inside", Charsets.UTF_8)
            aliasFile.writeText("target", Charsets.UTF_8)

            val detector = WorkspaceLinkDetector { path: Path ->
                val name = path.fileName?.toString()
                name == "linked" || name == "alias.md"
            }
            val sandbox = SpatialWorkspaceSandbox(root, detector)

            val writeLinked = sandbox.writeFile("linked/escape.md", "pwn")
            assertFalse(writeLinked.ok)
            assertEquals("SANDBOX_PATH_DENIED", writeLinked.error)
            assertFalse(File(linkedDir, "escape.md").exists())
            assertFalse(sandbox.writeFile("alias.md", "overwritten").ok)
            assertEquals("target", aliasFile.readText(Charsets.UTF_8))
            assertFalse(sandbox.readFile("alias.md").ok)
            assertFalse(sandbox.deleteFile("alias.md").ok)
            assertTrue(aliasFile.exists())
            assertFalse(sandbox.listFiles().any { it.path == "alias.md" || it.path.startsWith("linked") })
            assertTrue(sandbox.listFiles().any { it.path == "notes/visible.md" })
        } finally {
            base.deleteRecursively()
        }
    }
}
