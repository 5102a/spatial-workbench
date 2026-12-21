package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.review.ReviewFixtures
import com.spatialworkbench.agentworkbench.review.ReviewStateFileStore
import com.spatialworkbench.agentworkbench.review.ReviewWorkspace
import com.spatialworkbench.agentworkbench.review.ReviewWorkspaceUiController
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Q4 review semantics decisions (#67 O1/O2).
 *
 * Behavior tests are pure JVM controller tests. The UI source contract pins the notice severity
 * color mapping because the module has no Robolectric / compose-ui-test dependency.
 */
class ReviewVersionComparisonDecisionTest {
    @Test
    fun versionSwitchClearsForeignComparisonAndKeepsCurrentVersionSelection() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val ui = ReviewWorkspaceUiController(workspace = workspace)

        // V1 request attaches V2 and shows V1 -> V2 comparison.
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        ui.setCursor(1_000L, isPaused = true)
        ui.updateDraftText("V1 issue")
        assertTrue(ui.submitIssue())
        ui.toggleIssueChecked("issue-1")
        ui.updateRoundId("round-1")
        assertTrue(ui.submitChangeRequest())
        assertTrue(ui.attachTargetVersion(ReviewFixtures.VERSION_V2))
        val v1Comparison = ui.uiState.comparison
        assertNotNull(v1Comparison)
        assertEquals(ReviewFixtures.VERSION_V1, v1Comparison!!.beforeVersionId)
        assertEquals(ReviewFixtures.VERSION_V2, v1Comparison.afterVersionId)

        // Switching to V2, which has no request yet, must not surface V1's comparison.
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
        assertTrue(ui.uiState.changeRequests.none { it.sourceVersionId == ReviewFixtures.VERSION_V2 })
        assertNull("foreign comparison must not leak across versions", ui.uiState.comparison)

        // Explicit target selection on V2 stays scoped to V2's own request.
        ui.setCursor(2_000L, isPaused = true)
        ui.updateDraftText("V2 issue")
        assertTrue(ui.submitIssue())
        ui.toggleIssueChecked("issue-2")
        ui.updateRoundId("round-2")
        assertTrue(ui.submitChangeRequest())
        assertTrue(ui.attachTargetVersion(ReviewFixtures.VERSION_V1))
        val v2Comparison = ui.uiState.comparison
        assertNotNull(v2Comparison)
        assertEquals(ReviewFixtures.VERSION_V2, v2Comparison!!.beforeVersionId)
        assertEquals(ReviewFixtures.VERSION_V1, v2Comparison.afterVersionId)

        // Returning to V1 falls back only to V1's own comparison, never V2's.
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        val backOnV1 = ui.uiState.comparison
        assertNotNull("current version comparison must still auto-select", backOnV1)
        assertEquals(ReviewFixtures.VERSION_V1, backOnV1!!.beforeVersionId)
        assertEquals(ReviewFixtures.VERSION_V2, backOnV1.afterVersionId)
    }

    @Test
    fun missingStateNoticeUsesWarningChannelAndOtherNoticesKeepSeverity() {
        val dir = Files.createTempDirectory("review-semantics-state-")
        try {
            val missingStore = ReviewStateFileStore(File(dir.toFile(), "absent/review_state.json"))
            val missingUi = ReviewWorkspaceUiController(
                workspace = ReviewFixtures.workspaceWithTwoVersions(),
                store = missingStore,
            )
            assertFalse(missingUi.reopenFromStore())
            val missing = missingUi.uiState.notice
            assertNotNull("missing state must still surface a notice", missing)
            assertFalse("missing state is a degraded warning, not a hard error", missing!!.isError)
            assertTrue("missing state must use the warning channel", missing.isWarning)
            assertTrue(missing.message.contains("未找到本地审阅状态文件"))

            // The next normal notice on the same controller must clear the warning channel.
            assertTrue(missingUi.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            val openedAfterWarning = missingUi.uiState.notice
            assertNotNull("version open must replace the missing-state notice", openedAfterWarning)
            assertFalse("version open notice is not an error", openedAfterWarning!!.isError)
            assertFalse("next normal notice must clear the warning channel", openedAfterWarning.isWarning)

            // Successful save, reopen, and version-open notices stay neutral success notices.
            val stateFile = File(dir.toFile(), "review_state.json")
            val store = ReviewStateFileStore(stateFile)
            val workspace = ReviewFixtures.workspaceWithTwoVersions()
            val ui = ReviewWorkspaceUiController(workspace = workspace, store = store)
            assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            ui.setCursor(1_000L, isPaused = true)
            ui.updateDraftText("state issue")
            assertTrue(ui.submitIssue())
            val savedIssueNotice = ui.uiState.notice!!
            assertFalse(savedIssueNotice.isError)
            assertFalse(savedIssueNotice.isWarning)
            assertTrue(ui.saveToStore())
            val saved = ui.uiState.notice!!
            assertFalse(saved.isError)
            assertFalse(saved.isWarning)
            val reopenedUi = ReviewWorkspaceUiController(workspace = ReviewWorkspace(), store = store)
            assertTrue(reopenedUi.reopenFromStore())
            val reopened = reopenedUi.uiState.notice!!
            assertFalse(reopened.isError)
            assertFalse(reopened.isWarning)
            assertTrue(reopenedUi.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            val opened = reopenedUi.uiState.notice!!
            assertFalse(opened.isError)
            assertFalse(opened.isWarning)

            // Hard errors keep isError=true without the warning flag.
            stateFile.writeText("{not-json", Charsets.UTF_8)
            val corruptUi = ReviewWorkspaceUiController(workspace = ReviewWorkspace(), store = store)
            assertFalse(corruptUi.reopenFromStore())
            val corrupt = corruptUi.uiState.notice!!
            assertTrue(corrupt.isError)
            assertFalse(corrupt.isWarning)
            val noStoreUi = ReviewWorkspaceUiController(workspace = ReviewWorkspace())
            assertFalse(noStoreUi.reopenFromStore())
            val unavailable = noStoreUi.uiState.notice!!
            assertTrue(unavailable.isError)
            assertFalse(unavailable.isWarning)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun reviewPanelRendersNoticeSeveritiesWithErrorWarnAndSuccessTokens() {
        val ui = stripKotlinComments(locateReviewUiSource().readText().replace("\r\n", "\n"))
        val noticeBlock = balancedBlockAfter(ui, "ui.notice?.let { notice ->")
        assertNotNull("ReviewWorkspacePanel must render ui.notice", noticeBlock)
        val block = noticeBlock!!
        assertTrue(
            "error notices must keep the danger token",
            Regex("""notice\.isError\s*->\s*colors\.danger\.toComposeColor\(\)""").containsMatchIn(block),
        )
        assertTrue(
            "warning notices must render with the warn token",
            Regex("""notice\.isWarning\s*->\s*colors\.warn\.toComposeColor\(\)""").containsMatchIn(block),
        )
        assertTrue(
            "neutral success notices must keep the success token",
            Regex("""else\s*->\s*colors\.success\.toComposeColor\(\)""").containsMatchIn(block),
        )
        assertFalse("notice rendering must not add hardcoded colors", Regex("Color\\(0x").containsMatchIn(block))
    }
}

private fun locateReviewUiSource(): File {
    val relative = "src/main/java/com/spatialworkbench/agentworkbench/content/ReviewWorkspaceUi.kt"
    val candidates = listOf(
        File(relative),
        File("app/$relative"),
        File("../$relative"),
        File("apps/agent-workbench/$relative"),
        File("apps/agent-workbench/app/$relative"),
    )
    return candidates.firstOrNull { it.isFile }
        ?: error("ReviewWorkspaceUi.kt not found from ${File(".").absolutePath}")
}

private fun stripKotlinComments(source: String): String {
    val out = StringBuilder(source.length)
    var i = 0
    while (i < source.length) {
        val c = source[i]
        when {
            c == '/' && i + 1 < source.length && source[i + 1] == '/' -> {
                while (i < source.length && source[i] != '\n') {
                    out.append(' ')
                    i++
                }
            }
            c == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                while (i < source.length) {
                    if (i + 1 < source.length && source[i] == '*' && source[i + 1] == '/') {
                        out.append("  ")
                        i += 2
                        break
                    }
                    out.append(if (source[i] == '\n') '\n' else ' ')
                    i++
                }
            }
            c == '"' || c == '\'' -> {
                val quote = c
                out.append(c)
                i++
                while (i < source.length && source[i] != quote) {
                    if (source[i] == '\\' && i + 1 < source.length) {
                        out.append(source[i]).append(source[i + 1])
                        i += 2
                    } else {
                        out.append(source[i])
                        i++
                    }
                }
                if (i < source.length) {
                    out.append(source[i])
                    i++
                }
            }
            else -> {
                out.append(c)
                i++
            }
        }
    }
    return out.toString()
}

private fun balancedBlockAfter(source: String, marker: String): String? {
    val start = source.indexOf(marker)
    if (start < 0) return null
    val open = source.indexOf('{', start)
    if (open < 0) return null
    var depth = 0
    for (i in open until source.length) {
        when (source[i]) {
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return source.substring(open, i + 1)
            }
        }
    }
    return null
}
