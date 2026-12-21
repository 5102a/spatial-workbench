package com.spatialworkbench.agentworkbench.spatialkit

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM source contract for the BASE-01 responsive hardening of the shared spatialkit controls.
 *
 * Compose rendering and runtime behavior (font scaling, rendered ellipsis, focus traversal inside a
 * horizontally scrolling row) are not verified here; this test pins the source-level contracts so a
 * later edit cannot silently drop ellipsis overflow, flexible action-button height, horizontal
 * scrolling, or the focus-ownership rule that forbids stacking `.focusable()` on top of
 * `selectable`/`clickable`.
 */
class SpatialUiKitResponsiveSourceTest {

    private val uiKitSource: String by lazy { readSource("SpatialUiKit.kt") }
    private val errorBannerSource: String by lazy { readSource("SpatialErrorBanner.kt") }
    private val hitlCardSource: String by lazy { readSource("HitlApprovalCard.kt") }

    @Test
    fun everySingleLineTextInSpatialUiKitDeclaresEllipsisOverflow() {
        val sites = occurrences(uiKitSource, "maxLines = 1")
        assertTrue("Expected at least 10 single-line text sites in SpatialUiKit.kt", sites.size >= 10)
        sites.forEach { index ->
            val window = uiKitSource.substring(index, minOf(uiKitSource.length, index + 160))
            assertTrue(
                "maxLines = 1 at offset $index must declare overflow = TextOverflow.Ellipsis",
                window.contains("overflow = TextOverflow.Ellipsis"),
            )
        }
        assertTrue(
            "SpatialUiKit.kt must import TextOverflow",
            uiKitSource.contains("import androidx.compose.ui.text.style.TextOverflow"),
        )
        val statusTagBody = functionBody(uiKitSource, "fun SpatialStatusTag(")
        assertTrue(statusTagBody.contains("maxLines = 1"))
        assertTrue(statusTagBody.contains("overflow = TextOverflow.Ellipsis"))
        val ghostBody = functionBody(uiKitSource, "fun SpatialGhostIconButton(")
        assertTrue(ghostBody.contains("maxLines = 1"))
        assertTrue(ghostBody.contains("overflow = TextOverflow.Ellipsis"))
    }

    @Test
    fun segmentedControlAndTabsScrollHorizontallyOnlyWhenNotFillWidth() {
        listOf(
            "fun SpatialSegmentedControl(" to "SpatialSegmentedControl",
            "fun SpatialTabs(" to "SpatialTabs",
        ).forEach { (declaration, name) ->
            val body = functionBody(uiKitSource, declaration)
            assertTrue("$name must expose scrollable: Boolean = true", body.contains("scrollable: Boolean = true"))
            assertTrue(
                "$name must remember a scroll state and apply horizontalScroll",
                body.contains("val scrollState = rememberScrollState()") &&
                    body.contains("Modifier.horizontalScroll(scrollState)"),
            )
            assertTrue(
                "$name must keep horizontal scroll conditional on scrollable && !fillWidth",
                body.contains("if (scrollable && !fillWidth)"),
            )
            assertTrue(
                "$name must keep fillWidth weight semantics",
                body.contains("if (fillWidth) Modifier.weight(1f) else Modifier"),
            )
        }
        val tabsBody = functionBody(uiKitSource, "fun SpatialTabs(")
        assertTrue(tabsBody.contains(".selectableGroup()"))
        assertTrue(tabsBody.contains(".selectable("))
        assertTrue(tabsBody.contains("role = tabState.role"))
        assertTrue(tabsBody.contains("this.selected = tabState.semanticsSelected"))
        assertTrue(tabsBody.contains(".height(2.dp)"))
        assertTrue(tabsBody.contains(".background(indicatorColor)"))
        val segmentedBody = functionBody(uiKitSource, "fun SpatialSegmentedControl(")
        assertTrue(segmentedBody.contains("role = Role.Button"))
        assertTrue(segmentedBody.contains("this.selected = selected"))
    }

    @Test
    fun spatialUiKitDoesNotStackAnExplicitFocusableOnSelectableOrClickable() {
        assertFalse(
            "SpatialUiKit.kt must not import androidx.compose.foundation.focusable",
            uiKitSource.contains("import androidx.compose.foundation.focusable"),
        )
        listOf(
            "fun SpatialTabs(",
            "fun SpatialSegmentedControl(",
            "fun SpatialGlassButton(",
            "fun SpatialGhostIconButton(",
            "fun SpatialToggleRow(",
            "fun SpatialThemeSwatchItem(",
        ).forEach { declaration ->
            val body = functionBody(uiKitSource, declaration)
            assertFalse(
                "$declaration must rely on the built-in focusable node instead of stacking .focusable(",
                body.contains(".focusable("),
            )
        }
    }

    @Test
    fun errorBannerWrapsTitleScrollsActionsAndLetsButtonsGrow() {
        val singleLineSites = occurrences(errorBannerSource, "maxLines = 1")
        assertTrue("SpatialErrorBanner.kt must keep its single-line badge", singleLineSites.isNotEmpty())
        singleLineSites.forEach { index ->
            val window = errorBannerSource.substring(index, minOf(errorBannerSource.length, index + 120))
            assertTrue(
                "SpatialErrorBanner.kt maxLines = 1 at offset $index must declare ellipsis",
                window.contains("overflow = TextOverflow.Ellipsis"),
            )
        }
        val titleCall = textCallContaining(errorBannerSource, "text = model.title,")
        assertTrue(
            "error banner title must take the remaining row width",
            titleCall.contains("modifier = Modifier.weight(1f)"),
        )
        assertFalse("error banner title must be allowed to wrap", titleCall.contains("maxLines"))
        val actionLabelCall = textCallContaining(errorBannerSource, "text = action.label,")
        assertTrue("error banner action label must allow two lines", actionLabelCall.contains("maxLines = 2"))
        assertTrue(
            "error banner action label must ellipsize",
            actionLabelCall.contains("overflow = TextOverflow.Ellipsis"),
        )
        assertTrue(
            "error banner action row must scroll horizontally",
            errorBannerSource.contains(".horizontalScroll(rememberScrollState())"),
        )
        assertTrue(
            "error banner action button must use heightIn(min = ...)",
            errorBannerSource.contains(".heightIn(min = SpatialErrorBannerSpec.actionButtonHeightDp.dp)"),
        )
        assertFalse(
            "error banner action button must not use a fixed height",
            Regex("""\.height\(\s*SpatialErrorBannerSpec\.actionButtonHeightDp\.dp\s*\)""")
                .containsMatchIn(errorBannerSource),
        )
        assertTrue(errorBannerSource.contains("heightIn(max = policy.messageViewportMaxHeightDp.dp)"))
        assertTrue(errorBannerSource.contains("verticalScroll(rememberScrollState())"))
        assertTrue(errorBannerSource.contains("SpatialErrorBannerActionHandler(model, onAction)"))
    }

    @Test
    fun hitlCardEllipsizesBadgesAndPreviewHeaderAndLetsActionButtonsGrow() {
        val singleLineSites = occurrences(hitlCardSource, "maxLines = 1")
        assertTrue(
            "HitlApprovalCard.kt must keep its single-line badges and preview header",
            singleLineSites.size >= 3,
        )
        singleLineSites.forEach { index ->
            val window = hitlCardSource.substring(index, minOf(hitlCardSource.length, index + 120))
            assertTrue(
                "HitlApprovalCard.kt maxLines = 1 at offset $index must declare ellipsis",
                window.contains("overflow = TextOverflow.Ellipsis"),
            )
        }
        val actionLabelCall = textCallContaining(hitlCardSource, "text = label,")
        assertTrue("HITL action label must allow two lines", actionLabelCall.contains("maxLines = 2"))
        assertTrue(
            "HITL action label must ellipsize",
            actionLabelCall.contains("overflow = TextOverflow.Ellipsis"),
        )
        assertTrue(
            "HITL action button must use heightIn(min = ...)",
            hitlCardSource.contains(".heightIn(min = HitlApprovalSpec.actionButtonHeightDp.dp)"),
        )
        assertFalse(
            "HITL action button must not use a fixed height",
            Regex("""\.height\(\s*HitlApprovalSpec\.actionButtonHeightDp\.dp\s*\)""")
                .containsMatchIn(hitlCardSource),
        )
        assertFalse(
            "HITL title must stay wrapping",
            textCallContaining(hitlCardSource, "text = currentRequest.title,").contains("maxLines"),
        )
        assertFalse(
            "HITL summary must stay wrapping",
            textCallContaining(hitlCardSource, "text = currentRequest.summary,").contains("maxLines"),
        )
        assertFalse(
            "HITL command preview body must stay wrapping",
            textCallContaining(hitlCardSource, "text = currentRequest.commandPreview,").contains("maxLines"),
        )
    }

    private fun readSource(fileName: String): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/$fileName"
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../$relative"),
            File("apps/agent-workbench/$relative"),
            File("apps/agent-workbench/app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }
            ?.readText()
            ?.replace("\r\n", "\n")
            ?: error("Component source not found: $fileName")
    }

    private fun occurrences(source: String, needle: String): List<Int> {
        val indices = mutableListOf<Int>()
        var index = source.indexOf(needle)
        while (index >= 0) {
            indices += index
            index = source.indexOf(needle, index + needle.length)
        }
        return indices
    }

    private fun functionBody(source: String, declaration: String): String {
        val start = source.indexOf(declaration)
        assertTrue("Missing declaration $declaration", start >= 0)
        val boundaries = listOf(
            source.indexOf("\n@Composable\nfun ", start + declaration.length),
            source.indexOf("\nprivate ", start + declaration.length),
            source.indexOf("\n/**", start + declaration.length),
        ).filter { it > start }
        val end = boundaries.minOrNull() ?: source.length
        return source.substring(start, end)
    }

    /** Returns the full `Text(...)` call that contains [marker], paren-matched. */
    private fun textCallContaining(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        assertTrue("Missing marker $marker", markerIndex >= 0)
        val callStart = source.lastIndexOf("Text(", markerIndex)
        assertTrue("Missing Text( before marker $marker", callStart >= 0)
        var depth = 0
        for (index in callStart until source.length) {
            when (source[index]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return source.substring(callStart, index + 1)
                }
            }
        }
        error("Unbalanced Text( call containing $marker")
    }
}
