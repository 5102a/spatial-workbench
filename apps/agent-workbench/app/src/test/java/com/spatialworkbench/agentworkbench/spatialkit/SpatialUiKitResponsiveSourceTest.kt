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
 * scrolling, the focus-ownership rule that forbids stacking `.focusable()` on top of
 * `selectable`/`clickable`, or the call-site rule that forbids nesting a scrollable control inside
 * another horizontal scroller.
 */
class SpatialUiKitResponsiveSourceTest {

    private val uiKitSource: String by lazy { readSource("SpatialUiKit.kt") }
    private val errorBannerSource: String by lazy { readSource("SpatialErrorBanner.kt") }
    private val hitlCardSource: String by lazy { readSource("HitlApprovalCard.kt") }

    @Test
    fun everySingleLineTextInSpatialUiKitDeclaresEllipsisOverflow() {
        assertSingleLineTextsEllipsize(uiKitSource, "SpatialUiKit.kt", minimumSites = 10)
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
        assertSingleLineTextsEllipsize(errorBannerSource, "SpatialErrorBanner.kt", minimumSites = 2)
        val titleCall = textCallContaining(errorBannerSource, "text = model.title,")
        assertTrue(
            "error banner title must take the remaining row width",
            titleCall.contains("modifier = Modifier.weight(1f)"),
        )
        assertFalse("error banner title must be allowed to wrap", titleCall.contains("maxLines"))
        val actionLabelCall = textCallContaining(errorBannerSource, "text = action.label,")
        assertTrue(
            "error banner action label must stay single line inside the horizontally scrolling actions row",
            actionLabelCall.contains("maxLines = 1"),
        )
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
        assertSingleLineTextsEllipsize(hitlCardSource, "HitlApprovalCard.kt", minimumSites = 3)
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

    @Test
    fun scrollableControlsNeverNestInsideAnotherHorizontalScroller() {
        val synthetic = "Row(Modifier.horizontalScroll(rememberScrollState())) {\n    SpatialSegmentedControl()\n}"
        val syntheticRegions = scrollableRegions(synthetic)
        assertTrue("scrollableRegions must detect horizontalScroll containers", syntheticRegions.isNotEmpty())
        val syntheticCall = componentCallSites(synthetic, "SpatialSegmentedControl").single()
        assertTrue(
            "componentCallSites must locate the call inside the scrollable container",
            insideRegions(syntheticRegions, syntheticCall),
        )

        val trailingLambdaRow = "LazyRow {\n    item { SpatialTabs() }\n}"
        val trailingLambdaRegions = scrollableRegions(trailingLambdaRow)
        assertTrue(
            "scrollableRegions must detect LazyRow tailing-lambda containers without parentheses",
            trailingLambdaRegions.isNotEmpty(),
        )
        assertTrue(
            "SpatialTabs inside a parenthesized-free LazyRow must be flagged",
            violationsInSource(trailingLambdaRow, "synthetic-trailing-lambda").isNotEmpty(),
        )

        val commentedFalse = "Row(Modifier.horizontalScroll(rememberScrollState())) {\n" +
            "    SpatialSegmentedControl(options = emptyList() /* scrollable = false */)\n" +
            "}"
        assertTrue(
            "a commented-out scrollable = false argument must not satisfy the guard",
            violationsInSource(commentedFalse, "synthetic-comment").isNotEmpty(),
        )
        assertTrue(
            "a real scrollable = false argument must satisfy the guard",
            violationsInSource(
                "Row(Modifier.horizontalScroll(rememberScrollState())) {\n" +
                    "    SpatialSegmentedControl(scrollable = false)\n" +
                    "}",
                "synthetic-real-false",
            ).isEmpty(),
        )

        val verticalGrid = "LazyVerticalGrid(Modifier) {\n    item { SpatialSegmentedControl() }\n}"
        assertTrue(
            "LazyVerticalGrid is not a horizontal scroller ancestor",
            scrollableRegions(verticalGrid).isEmpty() && violationsInSource(verticalGrid, "synthetic-vertical-grid").isEmpty(),
        )

        val root = mainSourceRoot()
        val violations = mutableListOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val source = file.readText().replace("\r\n", "\n")
                violations += violationsInSource(source, relativePath(root, file))
            }
        assertTrue(violations.joinToString(separator = "\n"), violations.isEmpty())
    }

    private fun violationsInSource(source: String, label: String): List<String> {
        val nestedControls = listOf("SpatialSegmentedControl", "SpatialTabs")
        val regions = scrollableRegions(source)
        if (regions.isEmpty()) return emptyList()
        val violations = mutableListOf<String>()
        nestedControls.forEach { name ->
            componentCallSites(source, name).forEach { callStart ->
                if (insideRegions(regions, callStart)) {
                    val args = stripCommentsAndLiterals(callArguments(source, callStart, name))
                    if (!SCROLLABLE_DISABLED_ARG.containsMatchIn(args)) {
                        violations += "$label:${lineNumber(source, callStart)} " +
                            "$name must pass scrollable = false inside a horizontal scroller"
                    }
                }
            }
        }
        componentCallSites(source, "SpatialErrorBanner").forEach { callStart ->
            if (insideRegions(regions, callStart)) {
                violations += "$label:${lineNumber(source, callStart)} " +
                    "SpatialErrorBanner has an internal horizontalScroll and must not sit inside another horizontal scroller"
            }
        }
        return violations
    }

    private fun assertSingleLineTextsEllipsize(source: String, fileName: String, minimumSites: Int) {
        val sites = codeOccurrences(source, "maxLines = 1")
        assertTrue("Expected at least $minimumSites single-line text sites in $fileName", sites.size >= minimumSites)
        sites.forEach { index ->
            val call = textCallAt(source, index)
            assertTrue(
                "$fileName:${lineNumber(source, index)} maxLines = 1 must be inside a Text call with overflow = TextOverflow.Ellipsis",
                call.contains("overflow = TextOverflow.Ellipsis"),
            )
        }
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

    private fun mainSourceRoot(): File {
        val candidates = listOf(
            File("apps/agent-workbench/app/src/main/java"),
            File("app/src/main/java"),
            File("src/main/java"),
            File("../src/main/java"),
            File("../app/src/main/java"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Main source root not found")
    }

    private fun relativePath(root: File, file: File): String =
        file.relativeTo(root).path.replace(File.separatorChar, '/')

    private fun insideRegions(regions: List<Pair<Int, Int>>, offset: Int): Boolean =
        regions.any { offset >= it.first && offset <= it.second }

    private fun lineNumber(source: String, offset: Int): Int =
        source.substring(0, offset).count { it == '\n' } + 1

    /** Finds [needle] only in code, skipping string/char literals and comments. */
    private fun codeOccurrences(source: String, needle: String): List<Int> {
        val result = mutableListOf<Int>()
        var i = 0
        while (i < source.length) {
            val skipped = skipLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                i = skipped
                continue
            }
            if (source.startsWith(needle, i)) {
                result += i
                i += needle.length
            } else {
                i++
            }
        }
        return result
    }

    private fun skipLiteralOrComment(source: String, index: Int): Int? {
        if (source.startsWith("//", index)) {
            val newline = source.indexOf('\n', index + 2)
            return if (newline < 0) source.length else newline + 1
        }
        if (source.startsWith("/*", index)) {
            var depth = 1
            var i = index + 2
            while (i < source.length && depth > 0) {
                when {
                    source.startsWith("/*", i) -> {
                        depth++
                        i += 2
                    }
                    source.startsWith("*/", i) -> {
                        depth--
                        i += 2
                    }
                    else -> i++
                }
            }
            return i
        }
        return when (source[index]) {
            '"' -> skipStringLiteral(source, index)
            '\'' -> skipCharLiteral(source, index)
            else -> null
        }
    }

    private fun skipStringLiteral(source: String, quoteIndex: Int): Int {
        if (source.startsWith("\"\"\"", quoteIndex)) {
            var i = quoteIndex + 3
            while (i < source.length) {
                if (source[i] == '$' && i + 1 < source.length && source[i + 1] == '{') {
                    i = scanBalanced(source, i + 2, '{', '}')
                } else if (source.startsWith("\"\"\"", i)) {
                    return i + 3
                } else {
                    i++
                }
            }
            return source.length
        }
        var i = quoteIndex + 1
        while (i < source.length) {
            val c = source[i]
            when {
                c == '\\' -> i += 2
                c == '"' -> return i + 1
                c == '$' && i + 1 < source.length && source[i + 1] == '{' -> {
                    i = scanBalanced(source, i + 2, '{', '}')
                }
                else -> i++
            }
        }
        return source.length
    }

    private fun skipCharLiteral(source: String, quoteIndex: Int): Int {
        var i = quoteIndex + 1
        while (i < source.length) {
            when (source[i]) {
                '\\' -> i += 2
                '\'' -> return i + 1
                '\n' -> return i + 1
                else -> i++
            }
        }
        return source.length
    }

    /** Scans from just after an opening delimiter to just after its matching closing delimiter. */
    private fun scanBalanced(source: String, startAfterOpen: Int, open: Char, close: Char): Int {
        var depth = 1
        var i = startAfterOpen
        while (i < source.length) {
            val skipped = skipLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                i = skipped
                continue
            }
            val c = source[i]
            if (c == open) {
                depth++
            } else if (c == close) {
                depth--
                if (depth == 0) return i + 1
            }
            i++
        }
        return source.length
    }

    private fun nextCodeChar(source: String, start: Int, target: Char): Int {
        var i = start
        while (i < source.length) {
            val skipped = skipLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                i = skipped
                continue
            }
            if (source[i] == target) return i
            i++
        }
        return -1
    }

    private fun functionBody(source: String, declaration: String): String {
        val start = source.indexOf(declaration)
        assertTrue("Missing declaration $declaration", start >= 0)
        val openBrace = if (declaration.endsWith("(")) {
            val afterParameters = scanBalanced(source, start + declaration.length, '(', ')')
            nextCodeChar(source, afterParameters, '{')
        } else {
            nextCodeChar(source, start + declaration.length, '{')
        }
        assertTrue("Missing body for $declaration", openBrace > start)
        val closeBrace = scanBalanced(source, openBrace + 1, '{', '}') - 1
        assertTrue(
            "Unbalanced body for $declaration",
            closeBrace > openBrace && source[closeBrace] == '}',
        )
        return source.substring(start, closeBrace + 1)
    }

    /** Returns the full `Text(...)` call enclosing [offset], paren-matched while skipping literals/comments. */
    private fun textCallAt(source: String, offset: Int): String {
        val callStart = source.lastIndexOf("Text(", offset)
        assertTrue("Missing Text( call enclosing offset $offset", callStart >= 0)
        val callEnd = scanBalanced(source, callStart + 5, '(', ')')
        assertTrue(
            "Unbalanced Text( call at offset $callStart",
            callEnd > callStart + 5 && source[callEnd - 1] == ')',
        )
        return source.substring(callStart, callEnd)
    }

    /** Returns the full `Text(...)` call that contains [marker]. */
    private fun textCallContaining(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        assertTrue("Missing marker $marker", markerIndex >= 0)
        return textCallAt(source, markerIndex)
    }

    /** Replaces comments and string/char literals with spaces while preserving offsets and newlines. */
    private fun stripCommentsAndLiterals(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val skipped = skipLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                repeat(skipped - i) {
                    out.append(if (source[i + it] == '\n') '\n' else ' ')
                }
                i = skipped
            } else {
                out.append(source[i])
                i++
            }
        }
        return out.toString()
    }

    private fun scrollableRegions(source: String): List<Pair<Int, Int>> {
        val code = stripCommentsAndLiterals(source)
        val regions = mutableListOf<Pair<Int, Int>>()
        HORIZONTAL_SCROLLER_MARKER.findAll(code).forEach { match ->
            val openBrace = nextCodeChar(source, match.range.last + 1, '{')
            if (openBrace >= 0) {
                val closeBrace = scanBalanced(source, openBrace + 1, '{', '}') - 1
                if (closeBrace > openBrace && source[closeBrace] == '}') {
                    regions += (openBrace + 1) to closeBrace
                }
            }
        }
        return regions
    }

    private fun componentCallSites(source: String, name: String): List<Int> =
        codeOccurrences(source, "$name(").filter { index ->
            val previous = if (index > 0) source[index - 1] else '\n'
            val isIdentifierBoundary = !previous.isLetterOrDigit() && previous != '_'
            isIdentifierBoundary && !source.substring(0, index).trimEnd().endsWith("fun")
        }

    private fun callArguments(source: String, nameStart: Int, name: String): String {
        val openParen = source.indexOf('(', nameStart + name.length)
        assertTrue("Missing argument list for $name at offset $nameStart", openParen >= 0)
        val closeParen = scanBalanced(source, openParen + 1, '(', ')') - 1
        assertTrue(
            "Unbalanced argument list for $name at offset $nameStart",
            closeParen > openParen && source[closeParen] == ')',
        )
        return source.substring(openParen + 1, closeParen)
    }
}

private val HORIZONTAL_SCROLLER_MARKER = Regex("""\b(?:horizontalScroll|LazyRow|LazyHorizontalGrid)\s*(?=\(|\{)""")
private val SCROLLABLE_DISABLED_ARG = Regex("""\bscrollable\s*=\s*false\b""")
