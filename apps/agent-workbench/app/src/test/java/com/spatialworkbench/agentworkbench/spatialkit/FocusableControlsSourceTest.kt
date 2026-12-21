package com.spatialworkbench.agentworkbench.spatialkit

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pure-JVM source contract for focus ownership and focus rings on [SpatialTabs] and
 * [SpatialSegmentedControl]. Runs without the Compose runtime so it can be executed offline;
 * Compose focus traversal and rendering still belong to the device / Compose UI test harness.
 *
 * Keyboard/D-pad focus and the 2 dp accent focus ring come from the built-in focusable node of
 * `Modifier.selectable` / `Modifier.clickable` bound to the shared `interactionSource`. Stacking an
 * explicit `.focusable()` on top of them would create a second focus target (double traversal stop)
 * whose first stop cannot handle Enter/DPAD-center activation, so these tests pin the absence of
 * such a stacked `.focusable()`.
 */
class FocusableControlsSourceTest {

    private val source: String by lazy { locateUiKit().readText().replace("\r\n", "\n") }

    @Test
    fun spatialTabsRelyOnSelectableBuiltInFocusableWithSharedInteractionSourceAndFocusRing() {
        val tabsBody = functionSlice(source, "fun SpatialTabs(")
        val tabBox = firstCallArguments(tabsBody, "Box(")
        val selectableArgs = firstCallArguments(tabBox, ".selectable(")

        assertTrue(
            "SpatialTabs must not import androidx.compose.foundation.focusable",
            !source.contains("import androidx.compose.foundation.focusable"),
        )
        assertTrue(
            "SpatialTabs must not stack an explicit .focusable() on top of selectable",
            !tabsBody.contains(".focusable("),
        )
        assertTrue(
            "SpatialTabs must bind the same interactionSource that drives focus state",
            tabsBody.contains("val interactionSource = remember(idx) { MutableInteractionSource() }") &&
                tabsBody.contains("val isFocused by interactionSource.collectIsFocusedAsState()") &&
                tabsBody.contains("focused = isFocused"),
        )
        assertTrue("SpatialTabs must keep hover interaction binding", tabBox.contains(".hoverable(interactionSource)"))
        assertTrue("SpatialTabs must keep Modifier.selectable", tabBox.contains(".selectable("))
        assertTrue(
            "SpatialTabs selectable must share the interactionSource driving focus state",
            selectableArgs.contains("interactionSource = interactionSource"),
        )
        assertTrue(
            "SpatialTabs selectable must keep enabled/role/selected/onClick wiring",
            selectableArgs.contains("selected = tabState.semanticsSelected") &&
                selectableArgs.contains("enabled = tabState.enabled") &&
                selectableArgs.contains("role = tabState.role") &&
                selectableArgs.contains("onClick = { onSelect(idx) }"),
        )
        assertTrue("SpatialTabs must keep Role.Tab semantics", tabBox.contains("role = tabState.role"))
        assertTrue(
            "SpatialTabs must keep selected semantics",
            tabBox.contains("this.selected = tabState.semanticsSelected"),
        )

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
    fun spatialSegmentedControlReliesOnClickableBuiltInFocusableWithSharedInteractionSourceAndFocusRing() {
        val segmentedBody = functionSlice(source, "fun SpatialSegmentedControl(")
        val segmentBox = firstCallArguments(segmentedBody, "Box(")
        val clickableArgs = firstCallArguments(segmentBox, ".clickable(")

        assertTrue(
            "SpatialSegmentedControl must not import androidx.compose.foundation.focusable",
            !source.contains("import androidx.compose.foundation.focusable"),
        )
        assertTrue(
            "SpatialSegmentedControl must not stack an explicit .focusable() on top of clickable",
            !segmentedBody.contains(".focusable("),
        )
        assertTrue(
            "SpatialSegmentedControl must bind the same interactionSource that drives focus state",
            segmentedBody.contains("val interactionSource = remember(idx) { MutableInteractionSource() }") &&
                segmentedBody.contains("val isFocused by interactionSource.collectIsFocusedAsState()") &&
                segmentedBody.contains("focused = isFocused"),
        )
        assertTrue(
            "SpatialSegmentedControl must keep hover interaction binding",
            segmentBox.contains(".hoverable(interactionSource)"),
        )
        assertTrue("SpatialSegmentedControl must keep Modifier.clickable", segmentBox.contains(".clickable("))
        assertTrue(
            "SpatialSegmentedControl clickable must share the interactionSource driving focus state",
            clickableArgs.contains("interactionSource = interactionSource"),
        )
        assertTrue(
            "SpatialSegmentedControl must keep the clickable indication/role/onClick wiring",
            clickableArgs.contains("indication = LocalIndication.current") &&
                clickableArgs.contains("role = Role.Button") &&
                clickableArgs.contains("onClick = { onSelect(idx) }"),
        )
        assertTrue("SpatialSegmentedControl must keep Role.Button semantics", segmentBox.contains("role = Role.Button"))
        assertTrue(
            "SpatialSegmentedControl must keep selected semantics",
            segmentBox.contains("this.selected = selected"),
        )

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
