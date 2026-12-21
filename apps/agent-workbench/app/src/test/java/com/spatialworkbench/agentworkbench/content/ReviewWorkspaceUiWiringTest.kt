package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.review.ReviewFixtures
import com.spatialworkbench.agentworkbench.review.ReviewStateFileStore
import com.spatialworkbench.agentworkbench.spatialkit.locateAppFile
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wiring contract for the REVIEW-01..04 panel.
 *
 * The module has no Robolectric or compose-ui-test dependency, so the Compose tree itself is not
 * instantiated here. Behavioral state transitions live in [ReviewUiControllerTest]; this suite
 * pins the thin wiring: HomePage mounts [ReviewWorkspacePanel], the panel delegates every state
 * read/write to [ReviewWorkspaceUiController] and renders with v2 tokens only, and neither file
 * introduces network calls, automatic approvals, or side-effect invocations.
 */
class ReviewWorkspaceUiWiringTest {
    private val uiPath = "src/main/java/com/spatialworkbench/agentworkbench/content/ReviewWorkspaceUi.kt"
    private val controllerPath =
        "src/main/java/com/spatialworkbench/agentworkbench/review/ReviewWorkspaceUiController.kt"

    @Test
    fun homePageMountsReviewPanelAndUiUsesControllerAndTokens() {
        val homeRaw = locateAppFile(REVIEW_CONTENT_DIR + "HomePage.kt").readText().replace("\r\n", "\n")
        val homeCode = stripKotlinCommentsAndStrings(homeRaw)
        assertTrue(homeCode.contains("ReviewWorkspacePanel()"))

        val uiRaw = locateAppFile(uiPath).readText().replace("\r\n", "\n")
        val uiCode = stripKotlinCommentsAndStrings(uiRaw)
        assertTrue(containsIdentifier(uiCode, "ReviewWorkspacePanel"))
        assertTrue(uiCode.contains("ReviewWorkspaceUiController"))
        assertTrue(uiCode.contains("controller.uiState"))
        assertTrue(uiCode.contains("controller.action()"))
        assertTrue(uiCode.contains("LocalSpatialV2Tokens.current"))
        assertTrue(uiCode.contains("toComposeColor()"))
        assertTrue(uiCode.contains("SpatialGlassCard("))
        assertTrue(uiCode.contains("ReviewStateFileStore("))
        assertTrue(uiCode.contains("workspace: ReviewWorkspace? = null"))
        assertTrue(uiCode.contains("store: ReviewStateFileStore? = null"))
        assertTrue(uiCode.contains("createReviewWorkspaceController("))
        assertTrue(uiCode.contains("reopenFromStore()"))
        val uiCodeWithStrings = stripKotlinCommentsKeepStrings(uiRaw)
        assertTrue(uiCodeWithStrings.contains("remoteDispatchStatusLabel"))
        assertTrue(uiCodeWithStrings.contains("remoteReceiptStatusLabel"))
        assertTrue(uiCode.contains("unavailableActions"))
        assertFalse("UI must not define a second state holder", uiCode.contains("class ReviewUiState"))
        assertTrue("review UI must not add hardcoded colors", findHardcodedColorLiterals(uiRaw).isEmpty())
        assertFalse(uiRaw.contains("@Suppress"))
        assertFalse(uiRaw.contains("@Ignore"))
        assertFalse(uiRaw.contains("@Disabled"))
        assertFalse(uiRaw.contains("TODO"))
    }

    @Test
    fun controllerReusesWorkspaceReducerAndAddsNoNetworkOrSideEffectCalls() {
        val raw = locateAppFile(controllerPath).readText().replace("\r\n", "\n")
        val code = stripKotlinCommentsAndStrings(raw)
        assertTrue(code.contains("workspace.openVersion("))
        assertTrue(code.contains("workspace.submitIssue("))
        assertTrue(code.contains("workspace.updateIssue("))
        assertTrue(code.contains("workspace.submitChangeRequest("))
        assertTrue(code.contains("workspace.attachTargetVersion("))
        assertTrue(code.contains("workspace.setHumanDecision("))
        assertTrue(code.contains("workspace.toJson()"))
        assertTrue(code.contains("ReviewWorkspace.fromJson("))
        val codeWithStrings = stripKotlinCommentsKeepStrings(raw)
        assertTrue(codeWithStrings.contains("NOT_IMPLEMENTED_UPSTREAM"))
        assertTrue(codeWithStrings.contains("NOT_AVAILABLE_UPSTREAM"))
        assertTrue(code.contains("ReviewWorkspace("))

        val forbiddenTokens = listOf(
            "java.net",
            "HttpURLConnection",
            "okhttp",
            "URL(",
            "Socket(",
            "http://",
            "https://",
            "Runtime.getRuntime",
            "ProcessBuilder",
            "sideEffects.publish(",
            "sideEffects.sendExternal(",
            "sideEffects.deleteOriginal(",
            "sideEffects.overwriteOriginal(",
        )
        forbiddenTokens.forEach { token ->
            assertFalse("controller must not contain $token", code.contains(token))
        }
        val callableForbidden = listOf("fun publish", "fun sendExternal", "fun deleteOriginal", "fun overwriteOriginal")
        callableForbidden.forEach { token ->
            assertFalse("controller must not expose $token", code.contains(token))
        }
        assertFalse(raw.contains("@Suppress"))
        assertFalse(raw.contains("@Ignore"))
        assertFalse(raw.contains("@Disabled"))
        assertFalse(raw.contains("TODO"))
    }

    @Test
    fun reviewUiRendersAllFourReviewSectionsWithTokenColorsOnly() {
        val uiRaw = locateAppFile(uiPath).readText().replace("\r\n", "\n")
        val controllerRaw = locateAppFile(controllerPath).readText().replace("\r\n", "\n")
        assertEquals(emptyList<String>(), findHardcodedColorLiterals(uiRaw))
        assertEquals(emptyList<String>(), findHardcodedColorLiterals(controllerRaw))
        // Strip comments but keep string literals so section assertions only match rendered calls.
        val uiCodeWithStrings = stripKotlinCommentsKeepStrings(uiRaw)
        listOf("REVIEW-01", "REVIEW-02", "REVIEW-03", "REVIEW-04").forEach { section ->
            val renderedHeader = Regex("SpatialSectionHeader\\s*\\(\\s*title\\s*=\\s*\"$section")
            assertTrue(
                "review UI must render $section in a section header call, not only comments",
                renderedHeader.containsMatchIn(uiCodeWithStrings),
            )
        }
    }

    @Test
    fun boundaryActionsUseControllerEnabledFlagAndNoOpClicks() {
        val uiRaw = locateAppFile(uiPath).readText().replace("\r\n", "\n")
        val uiCode = stripKotlinCommentsAndStrings(uiRaw)
        val boundaryCode = extractFunctionBody(uiCode, "ReviewBoundarySection")
        assertNotNull("ReviewBoundarySection must exist", boundaryCode)
        boundaryCode!!
        assertTrue(
            "boundary buttons must bind enabled to action.enabled",
            boundaryCode.contains("enabled = action.enabled"),
        )
        val clickBodies = Regex("onClick\\s*=\\s*\\{([^}]*)}").findAll(boundaryCode)
            .map { it.groupValues[1].trim() }
            .toList()
        assertTrue("boundary section must render at least one button", clickBodies.isNotEmpty())
        assertTrue("disabled boundary buttons must have empty onClick lambdas", clickBodies.all { it.isEmpty() })
        assertFalse("boundary section must not call controller actions", boundaryCode.contains("run {"))
        assertFalse("boundary section must not reference the controller", boundaryCode.contains("controller"))
        assertFalse("boundary section must not invoke side effects", boundaryCode.contains("sideEffects"))
    }

    @Test
    fun panelFactoryRestoresSavedStateAndDegradesSafely() {
        val dir = Files.createTempDirectory("review-ui-panel-")
        try {
            val stateFile = File(dir.toFile(), "review/review_state.json")
            val store = ReviewStateFileStore(stateFile)

            // Fresh install: no state file -> empty catalog with an honest, non-crashing notice.
            val fresh = createReviewWorkspaceController(store = store)
            assertTrue(fresh.uiState.works.isEmpty())
            assertNull(fresh.uiState.selectedVersionId)
            val freshNotice = fresh.uiState.notice
            assertNotNull("missing state must surface an honest notice", freshNotice)
            assertFalse(freshNotice!!.isError)
            assertTrue(freshNotice.message.contains("空目录"))
            assertFalse(stateFile.exists())

            // Explicit workspace injection keeps the local synthetic seed when no state exists.
            val injected = createReviewWorkspaceController(
                workspace = ReviewFixtures.workspaceWithTwoVersions(),
                store = store,
            )
            assertEquals(listOf(ReviewFixtures.WORK_ID), injected.uiState.works.map { it.workId })
            assertEquals(2, injected.uiState.works.single().versions.size)
            assertTrue(injected.uiState.notice?.isError == false)
            assertTrue(injected.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            injected.setCursor(1_000L, isPaused = true)
            injected.updateDraftText("启动恢复测试意见")
            assertTrue(injected.submitIssue())
            assertTrue(injected.saveToStore())
            assertTrue(stateFile.isFile)

            // First composition of a fresh panel controller restores the persisted local state.
            val restored = createReviewWorkspaceController(store = store)
            assertEquals(listOf(ReviewFixtures.WORK_ID), restored.uiState.works.map { it.workId })
            assertEquals(ReviewFixtures.VERSION_V1, restored.uiState.selectedVersionId)
            assertEquals(1, restored.uiState.issueViews.size)
            assertEquals("启动恢复测试意见", restored.uiState.issueViews.single().issue.text)
            assertTrue(restored.uiState.notice?.isError == false)
            assertEquals("NOT_IMPLEMENTED_UPSTREAM", restored.uiState.remoteDispatchStatusLabel)
            assertEquals("NOT_AVAILABLE_UPSTREAM", restored.uiState.remoteReceiptStatusLabel)

            // Corrupt state fails closed to the empty catalog with an error notice, no throw.
            stateFile.writeText("{not-json", Charsets.UTF_8)
            val corrupt = createReviewWorkspaceController(store = store)
            assertTrue(corrupt.uiState.works.isEmpty())
            assertNull(corrupt.uiState.selectedVersionId)
            assertTrue(corrupt.uiState.notice?.isError == true)

            // Injected seed catalog with a missing state file is preserved and honestly reported.
            val missingStore = ReviewStateFileStore(File(dir.toFile(), "absent/review_state.json"))
            val seededOnly = createReviewWorkspaceController(
                workspace = ReviewFixtures.workspaceWithTwoVersions(),
                store = missingStore,
            )
            assertEquals(listOf(ReviewFixtures.WORK_ID), seededOnly.uiState.works.map { it.workId })
            assertTrue(seededOnly.uiState.notice?.isError == false)
            assertTrue(seededOnly.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
            assertEquals(ReviewFixtures.VERSION_V2, seededOnly.uiState.selectedVersionId)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}

private const val REVIEW_CONTENT_DIR = "src/main/java/com/spatialworkbench/agentworkbench/content/"

/**
 * Removes Kotlin line/block comments while keeping string and char literals intact, so rendered
 * string arguments can be asserted without matching commented-out text.
 */
private fun stripKotlinCommentsKeepStrings(source: String): String {
    val out = StringBuilder(source.length)
    var i = 0
    val n = source.length
    while (i < n) {
        val c = source[i]
        when {
            c == '/' && i + 1 < n && source[i + 1] == '/' -> {
                while (i < n && source[i] != '\n') {
                    out.append(' ')
                    i++
                }
            }
            c == '/' && i + 1 < n && source[i + 1] == '*' -> {
                var depth = 0
                while (i < n) {
                    if (i + 1 < n && source[i] == '/' && source[i + 1] == '*') {
                        depth++
                        out.append("  ")
                        i += 2
                    } else if (i + 1 < n && source[i] == '*' && source[i + 1] == '/') {
                        depth--
                        out.append("  ")
                        i += 2
                        if (depth == 0) break
                    } else {
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }
            }
            c == '"' && i + 2 < n && source.startsWith("\"\"\"", i) -> {
                val start = i
                i += 3
                while (i < n && !source.startsWith("\"\"\"", i)) i++
                if (i < n) i += 3
                out.append(source, start, i)
            }
            c == '"' || c == '\'' -> {
                val quote = c
                val start = i
                i++
                while (i < n && source[i] != quote) {
                    if (source[i] == '\\' && i + 1 < n) i += 2 else i++
                }
                if (i < n) i++
                out.append(source, start, i)
            }
            else -> {
                out.append(c)
                i++
            }
        }
    }
    return out.toString()
}

private fun extractFunctionBody(code: String, functionName: String): String? {
    val start = code.indexOf("fun $functionName(")
    if (start < 0) return null
    val openBrace = code.indexOf('{', start)
    if (openBrace < 0) return null
    var depth = 0
    for (i in openBrace until code.length) {
        when (code[i]) {
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return code.substring(openBrace, i + 1)
            }
        }
    }
    return null
}
