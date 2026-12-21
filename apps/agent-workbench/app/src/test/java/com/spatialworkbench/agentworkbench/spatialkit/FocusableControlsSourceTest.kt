package com.spatialworkbench.agentworkbench.spatialkit

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pure-JVM source contract for explicit focusability and focus rings on [SpatialTabs] and
 * [SpatialSegmentedControl]. Runs without the Compose runtime so it can be executed offline;
 * Compose focus traversal and rendering still belong to the device / Compose UI test harness.
 */
class FocusableControlsSourceTest {

    private val source: String by lazy { locateUiKit().readText().replace("\r\n", "\n") }

    @Test
    fun spatialTabsBindsExplicitFocusableToSharedInteractionSourceAndDrawsFocusRing() {
        val tabsBody = functionSlice(source, "fun SpatialTabs(")
        val tabBox = firstCallArguments(tabsBody, "Box(")

        assertTrue(
            "SpatialTabs must import androidx.compose.foundation.focusable",
            source.contains("import androidx.compose.foundation.focusable"),
        )
        assertTrue(
            "SpatialTabs must bind the same interactionSource that drives focus state",
            tabsBody.contains("val interactionSource = remember(idx) { MutableInteractionSource() }") &&
                tabsBody.contains("val isFocused by interactionSource.collectIsFocusedAsState()"),
        )
        assertTrue(
            "SpatialTabs tab must be explicitly focusable with the shared interactionSource",
            tabBox.contains(
                ".focusable(enabled = tabState.enabled, interactionSource = interactionSource)",
            ),
        )
        assertTrue("SpatialTabs must keep Modifier.selectable", tabBox.contains(".selectable("))
        assertTrue("SpatialTabs must keep hover interaction binding", tabBox.contains(".hoverable(interactionSource)"))
        assertTrue("SpatialTabs must keep Role.Tab", tabBox.contains("role = tabState.role"))
        assertTrue(
            "SpatialTabs must keep selected semantics",
            tabBox.contains("this.selected = tabState.semanticsSelected"),
        )
        assertTrue("SpatialTabs must keep click selection", tabBox.contains("onClick = { onSelect(idx) }"))

        assertTrue(
            "SpatialTabs must draw the focus ring from the resolved focus state",
            tabsBody.contains("if (tabState.focusRingVisible)"),
        )
        assertTrue(
            "SpatialTabs focus ring must be a 2dp accent border using the focus shape",
            tabsBody.contains(".border(2.dp, accent, focusShape)"),
        )
        assertTrue(
            "SpatialTabs focus ring must come from the v2 accent token",
            tabsBody.contains("val accent = colors.accent.toComposeColor()"),
        )
    }

    @Test
    fun spatialSegmentedControlBindsExplicitFocusableToSharedInteractionSourceAndDrawsFocusRing() {
        val segmentedBody = functionSlice(source, "fun SpatialSegmentedControl(")
        val segmentBox = firstCallArguments(segmentedBody, "Box(")

        assertTrue(
            "SpatialSegmentedControl must bind the same interactionSource that drives focus state",
            segmentedBody.contains("val interactionSource = remember(idx) { MutableInteractionSource() }") &&
                segmentedBody.contains("val isFocused by interactionSource.collectIsFocusedAsState()"),
        )
        assertTrue(
            "SpatialSegmentedControl segment must be explicitly focusable with the shared interactionSource",
            segmentBox.contains(".focusable(interactionSource = interactionSource)"),
        )
        assertTrue("SpatialSegmentedControl must keep Modifier.clickable", segmentBox.contains(".clickable("))
        assertTrue(
            "SpatialSegmentedControl must keep the clickable interactionSource binding",
            segmentBox.contains("interactionSource = interactionSource"),
        )
        assertTrue(
            "SpatialSegmentedControl must keep the clickable indication binding",
            segmentBox.contains("indication = LocalIndication.current"),
        )
        assertTrue("SpatialSegmentedControl must keep Role.Button", segmentBox.contains("role = Role.Button"))
        assertTrue(
            "SpatialSegmentedControl must keep selected semantics",
            segmentBox.contains("this.selected = selected"),
        )
        assertTrue("SpatialSegmentedControl must keep click selection", segmentBox.contains("onClick = { onSelect(idx) }"))

        assertTrue(
            "SpatialSegmentedControl must draw the focus ring from the resolved focus state",
            segmentedBody.contains("controlState.focusRingVisible -> accent"),
        )
        assertTrue(
            "SpatialSegmentedControl focus ring must be a 2dp border",
            segmentedBody.contains("if (controlState.focusRingVisible) 2.dp"),
        )
        assertTrue(
            "SpatialSegmentedControl focus ring must come from the v2 accent token",
            segmentedBody.contains("val accent = colors.accent.toComposeColor()"),
        )
    }
}

private fun locateUiKit(): File {
    val relative = "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/SpatialUiKit.kt"
    val candidates = listOf(
        File(relative),
        File("app/$relative"),
        File("../$relative"),
        File("apps/agent-workbench/$relative"),
        File("apps/agent-workbench/app/$relative"),
    )
    return candidates.firstOrNull { it.isFile }
        ?: error("Unable to locate SpatialUiKit.kt from ${File(".").absolutePath}")
}

private fun functionSlice(source: String, declaration: String): String {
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

/** Returns the full argument list of the first [anchor] call, paren-matched. */
private fun firstCallArguments(body: String, anchor: String): String {
    val anchorIndex = body.indexOf(anchor)
    assertTrue("Missing anchor $anchor", anchorIndex >= 0)
    val open = anchorIndex + anchor.length - 1
    var depth = 0
    var index = open
    while (index < body.length) {
        when (body[index]) {
            '(' -> depth++
            ')' -> {
                depth--
                if (depth == 0) return body.substring(open, index + 1)
            }
        }
        index++
    }
    error("Unbalanced call arguments after $anchor")
}
