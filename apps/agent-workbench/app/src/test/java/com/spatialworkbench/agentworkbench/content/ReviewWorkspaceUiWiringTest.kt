package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.spatialkit.locateAppFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(uiRaw.contains("remoteDispatchStatusLabel"))
        assertTrue(uiRaw.contains("remoteReceiptStatusLabel"))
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
        assertTrue(raw.contains("NOT_IMPLEMENTED_UPSTREAM"))
        assertTrue(raw.contains("NOT_AVAILABLE_UPSTREAM"))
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
        listOf("REVIEW-01", "REVIEW-02", "REVIEW-03", "REVIEW-04").forEach { section ->
            assertTrue("review UI must render $section", uiRaw.contains(section))
        }
    }
}

private const val REVIEW_CONTENT_DIR = "src/main/java/com/spatialworkbench/agentworkbench/content/"
