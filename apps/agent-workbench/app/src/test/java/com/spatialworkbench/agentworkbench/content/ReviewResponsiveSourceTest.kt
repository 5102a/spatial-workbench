package com.spatialworkbench.agentworkbench.content

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM source contract for the BASE-01 responsive hardening of the review workspace panel
 * (R-3b / G-09).
 *
 * Compose rendering (narrow widths, font scaling, rendered ellipsis, scroll reachability) is not
 * verified here; this suite pins the source-level layout contracts so a later edit cannot silently
 * drop the width-class branching, restore the legacy 320dp height cap, squeeze the English
 * boundary/persistence notes into a narrow column, or hard-clip single-line labels.
 */
class ReviewResponsiveSourceTest {

    private val source: String by lazy { readReviewSource() }
    private val code: String by lazy { codeOnly(source) }

    @Test
    fun panelClassifiesWidthAndBranchesSectionLayouts() {
        assertTrue(
            "ReviewWorkspaceUi.kt must import BoxWithConstraints",
            code.contains("import androidx.compose.foundation.layout.BoxWithConstraints"),
        )
        assertTrue(
            "ReviewWorkspaceUi.kt must import SpatialResponsiveWidthV2",
            code.contains("import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveWidthV2"),
        )
        assertTrue(
            "ReviewWorkspaceUi.kt must import SpatialWidthClassV2",
            code.contains("import com.spatialworkbench.agentworkbench.spatialkit.SpatialWidthClassV2"),
        )
        val panelBody = functionBody(source, "fun ReviewWorkspacePanel(")
        val panelCode = codeOnly(panelBody)
        assertTrue("panel must use BoxWithConstraints", panelCode.contains("BoxWithConstraints("))
        assertTrue(
            "panel must classify width with SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)",
            panelCode.contains(
                "SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT",
            ),
        )
        assertTrue("panel must derive a compactLayout flag", panelCode.contains("val compactLayout ="))
        assertTrue("panel must branch its header on compactLayout", panelCode.contains("if (compactLayout)"))
        assertTrue(
            "compact header must stack the status tag below the title column",
            Regex("""if\s*\(compactLayout\)\s*\{\s*Column\([\s\S]*?SpatialStatusTag\(text = statusText, accent = statusAccent\)""")
                .containsMatchIn(panelCode),
        )
        assertTrue(
            "non-compact header must keep the weighted title column",
            panelCode.contains("Column(modifier = Modifier.weight(1f))"),
        )
        val sectionCalls = listOf(
            "ReviewCatalogSection",
            "ReviewIssueSection",
            "ReviewChangeRequestSection",
            "ReviewDecisionSection",
            "ReviewBoundarySection",
            "ReviewPersistenceSection",
        )
        sectionCalls.forEach { name ->
            assertTrue(
                "panel must pass compact = compactLayout to $name",
                Regex("""$name\([^)]*compact = compactLayout\)""").containsMatchIn(panelCode),
            )
            assertTrue(
                "$name must accept compact: Boolean",
                Regex("""fun $name\([\s\S]*?compact: Boolean""").containsMatchIn(code),
            )
        }
    }

    @Test
    fun panelKeepsBoundedVerticalScrollAndAvoidsLegacyHeightTrap() {
        val panelBody = functionBody(source, "fun ReviewWorkspacePanel(")
        val panelCode = codeOnly(panelBody)
        assertTrue(
            "panel content must keep heightIn(max = 520.dp)",
            panelCode.contains(".heightIn(max = 520.dp)"),
        )
        assertTrue(
            "panel content must keep verticalScroll(rememberScrollState())",
            panelCode.contains(".verticalScroll(rememberScrollState())"),
        )
        assertTrue(
            "bounded height must be applied before the vertical scroll",
            panelCode.indexOf(".heightIn(max = 520.dp)") < panelCode.indexOf(".verticalScroll(rememberScrollState())"),
        )
        assertFalse(
            "ReviewWorkspaceUi.kt must not reintroduce the legacy heightIn(max = 320.dp) cap",
            code.contains("heightIn(max = 320.dp)"),
        )
    }

    @Test
    fun compactBranchesCoverEveryHorizontalRowGroup() {
        val catalogBody = codeOnly(functionBody(source, "fun ReviewCatalogSection("))
        val issueBody = codeOnly(functionBody(source, "fun ReviewIssueSection("))
        val changeRequestBody = codeOnly(functionBody(source, "fun ReviewChangeRequestSection("))
        val decisionBody = codeOnly(functionBody(source, "fun ReviewDecisionSection("))
        val boundaryBody = codeOnly(functionBody(source, "fun ReviewBoundarySection("))
        val persistenceBody = codeOnly(functionBody(source, "fun ReviewPersistenceSection("))

        assertTrue("catalog version row must branch on compact", catalogBody.contains("if (compact)"))
        assertTrue(
            "issue section must branch five horizontal groups on compact",
            Regex("""if \(compact\) \{""").findAll(issueBody).count() >= 5,
        )
        assertStacksUnderCompact(issueBody, "fields.chunked(2)")
        assertStacksUnderCompact(issueBody, "value = ui.draftText")
        assertStacksUnderCompact(issueBody, "text = copy.pendingCorrectionMessage(")
        assertStacksUnderCompact(issueBody, "text = view.issue.text")
        assertTrue(
            "change request section must branch two horizontal groups on compact",
            Regex("""if \(compact\) \{""").findAll(changeRequestBody).count() >= 2,
        )
        assertStacksUnderCompact(changeRequestBody, "copy.changeRequestSubmitButton")
        assertStacksUnderCompact(changeRequestBody, "copy.compareTargetButton(")
        assertTrue(
            "attach candidates must scroll horizontally outside compact",
            changeRequestBody.contains(".horizontalScroll(rememberScrollState())"),
        )
        assertEquals(
            "horizontalScroll must appear only once (attach candidates expanded row)",
            1,
            Regex("""\.horizontalScroll\(rememberScrollState\(\)\)""").findAll(code).count(),
        )
        assertFalse(
            "change request section must not host a segmented control under horizontalScroll",
            changeRequestBody.contains("SpatialSegmentedControl("),
        )
        assertStacksUnderCompact(decisionBody, "copy.decisionConfirmActive")
        assertStacksUnderCompact(boundaryBody, "enabled = action.enabled")
        assertStacksUnderCompact(persistenceBody, "copy.sectionPersistenceSave")
        assertTrue("decision section must branch on compact", decisionBody.contains("if (compact)"))
        assertTrue("boundary section must branch on compact", boundaryBody.contains("if (compact)"))
        assertTrue("persistence section must branch on compact", persistenceBody.contains("if (compact)"))
    }

    @Test
    fun compactBranchesGiveLongNotesTheFullRowWidth() {
        val decisionBody = functionBody(source, "fun ReviewDecisionSection(")
        val boundaryBody = functionBody(source, "fun ReviewBoundarySection(")
        val persistenceBody = functionBody(source, "fun ReviewPersistenceSection(")
        val issueBody = functionBody(source, "fun ReviewIssueSection(")

        assertNoteMovesBelow("text = copy.decisionBoundaryNote,", decisionBody)
        assertNoteMovesBelow("text = copy.persistenceNote,", persistenceBody)
        assertNoteMovesBelow("text = action.reason,", boundaryBody)
        assertNoteMovesBelow("text = copy.pendingCorrectionMessage(", issueBody)
    }

    @Test
    fun textsAllowWrappingAndButtonsUseEllipsizingControls() {
        val hardClipped = textCalls(source).filter { (_, call) ->
            val callCode = codeOnly(call)
            Regex("""\bmaxLines\s*=""").containsMatchIn(callCode) &&
                !callCode.contains("overflow = TextOverflow.Ellipsis")
        }
        assertTrue(
            "Text calls that set maxLines must declare overflow = TextOverflow.Ellipsis",
            hardClipped.isEmpty(),
        )
        val glassButtons = Regex("""SpatialGlassButton\(""").findAll(code).count()
        val ghostButtons = Regex("""SpatialGhostIconButton\(""").findAll(code).count()
        assertTrue("review panel must keep SpatialGlassButton call sites (found $glassButtons)", glassButtons >= 8)
        assertTrue("review panel must keep SpatialGhostIconButton call sites (found $ghostButtons)", ghostButtons >= 12)
        assertFalse(
            "review panel must not introduce raw hard-clipping Button calls",
            Regex("""(?<![A-Za-z0-9_])(Button|TextButton|OutlinedButton)\s*\(""").containsMatchIn(code),
        )
    }

    @Test
    fun compactCatalogRowBoundsStatusTagBeforeOpenButton() {
        val catalogBody = functionBody(source, "fun ReviewCatalogSection(")
        val catalogCode = codeOnly(catalogBody)
        val compactIndex = catalogCode.indexOf("if (compact) {")
        assertTrue("catalog section must keep its compact branch", compactIndex >= 0)
        val branchEnd = catalogCode.indexOf("} else {", compactIndex)
        assertTrue("catalog compact branch must keep its expanded fallback", branchEnd > compactIndex)
        val compactBranch = catalogCode.substring(compactIndex, branchEnd)
        assertTrue(
            "COMPACT catalog status tag must be bounded with weight(1f, fill = false) so the Open button keeps its width",
            Regex("""Box\(\s*modifier = Modifier\.weight\(1f, fill = false\)\)\s*\{\s*SpatialStatusTag\(""")
                .containsMatchIn(compactBranch),
        )
        assertTrue("COMPACT catalog row must keep the Open button", compactBranch.contains("SpatialGhostIconButton("))
    }

    @Test
    fun panelPreservesHygieneAndControllerTokenWiring() {
        val colorPatterns = listOf(
            Regex("""Color\s*\(\s*0x[0-9A-Fa-f]+\s*\)"""),
            Regex("""#[0-9A-Fa-f]{6}\b"""),
            Regex("""rgba?\s*\("""),
        )
        val colorLiterals = colorPatterns.flatMap { pattern -> pattern.findAll(code).map { it.value }.toList() }
        assertTrue("ReviewWorkspaceUi.kt must not add hardcoded colors: $colorLiterals", colorLiterals.isEmpty())
        assertFalse("ReviewWorkspaceUi.kt must not add @Suppress", source.contains("@Suppress"))
        assertFalse("ReviewWorkspaceUi.kt must not add @Ignore", source.contains("@Ignore"))
        assertFalse("ReviewWorkspaceUi.kt must not add @Disabled", source.contains("@Disabled"))
        assertFalse("ReviewWorkspaceUi.kt must not add TODO", source.contains("TODO"))
        assertFalse(
            "ReviewWorkspaceUi.kt must not hardcode Chinese copy outside the bilingual table",
            Regex("[\\u4e00-\\u9fff]").containsMatchIn(source),
        )
        listOf(
            "LocalSpatialV2Tokens.current",
            "toComposeColor()",
            "ReviewWorkspaceUiController",
            "ReviewWorkspaceCopySpec.copyFor(language)",
            "ReviewStateFileStore(",
            "controller.action()",
            "controller.uiState",
        ).forEach { marker ->
            assertTrue("ReviewWorkspaceUi.kt must preserve $marker", code.contains(marker))
        }
    }

    @Test
    fun sourceScannerDetectsHardClipCommentsAndNestedBraces() {
        val missing = "Text(\n    text = label,\n    maxLines = 1,\n)"
        assertEquals(1, textCalls(missing).size)
        assertTrue(
            textCalls(missing).any { (_, call) ->
                Regex("""\bmaxLines\s*=""").containsMatchIn(codeOnly(call)) &&
                    !codeOnly(call).contains("overflow = TextOverflow.Ellipsis")
            },
        )
        val fixed = "Text(\n    text = label,\n    maxLines = 1,\n    overflow = TextOverflow.Ellipsis,\n)"
        assertFalse(
            textCalls(fixed).any { (_, call) ->
                Regex("""\bmaxLines\s*=""").containsMatchIn(codeOnly(call)) &&
                    !codeOnly(call).contains("overflow = TextOverflow.Ellipsis")
            },
        )
        assertEquals(
            "helper composable calls must not be treated as Text calls",
            0,
            textCalls("SpatialGhostIconButton(text = label, maxLines = 1)").size,
        )
        val synthetic = "fun demo() {\n    // } comment\n    if (x) { Text(\"}\") }\n}"
        assertEquals(synthetic, functionBody(synthetic, "fun demo("))
        assertFalse(
            "comment-only ellipsis must not satisfy the scanner",
            codeOnly("Text(text = label, maxLines = 1) /* overflow = TextOverflow.Ellipsis */")
                .contains("overflow = TextOverflow.Ellipsis"),
        )
        assertFalse(
            "string color literals must not trip the color gate",
            Regex("""#[0-9A-Fa-f]{6}\b""").containsMatchIn(codeOnly("val x = \"#FFFFFF\"")),
        )
        assertTrue(
            "hardcoded Color(0x...) literals must trip the color gate",
            Regex("""Color\s*\(\s*0x[0-9A-Fa-f]+\s*\)""").containsMatchIn(codeOnly("val x = Color(0xFF112233)")),
        )
        assertFalse(
            "comment-only compact branch must not satisfy code-only scans",
            codeOnly("/* if (compact) { Column( } */ value = ui.draftText").contains("if (compact)"),
        )
        assertFalse(
            "commented-out horizontalScroll must not satisfy code-only scans",
            codeOnly("/* .horizontalScroll(rememberScrollState()) */").contains(".horizontalScroll(rememberScrollState())"),
        )
    }

    private fun assertStacksUnderCompact(body: String, marker: String) {
        val bodyCode = codeOnly(body)
        val markerIndex = bodyCode.indexOf(marker)
        assertTrue("Missing marker $marker", markerIndex >= 0)
        val compactIndex = bodyCode.lastIndexOf("if (compact)", markerIndex)
        assertTrue("$marker must sit inside an if (compact) branch", compactIndex >= 0)
        val compactSnippet = bodyCode.substring(compactIndex, markerIndex)
        assertTrue("$marker compact branch must stack with Column", compactSnippet.contains("Column("))
        assertTrue(
            "$marker compact branch must not squeeze with Row weight",
            !compactSnippet.contains("Modifier.weight(1f)"),
        )
    }

    private fun assertNoteMovesBelow(callMarker: String, body: String) {
        val bodyCode = codeOnly(body)
        val calls = textCalls(bodyCode).map { it.second }.filter { it.contains(callMarker) }
        assertEquals("$callMarker must render in compact and expanded branches", 2, calls.size)
        assertTrue(
            "$callMarker must take full width in the compact branch",
            calls[0].contains("modifier = Modifier.fillMaxWidth(),"),
        )
        assertTrue(
            "$callMarker must take the remaining row width in the expanded branch",
            calls[1].contains("modifier = Modifier.weight(1f),"),
        )
    }

    private fun readReviewSource(): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/content/ReviewWorkspaceUi.kt"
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
            ?: error("ReviewWorkspaceUi.kt not found from ${File(".").absolutePath}")
    }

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

    private fun codeOnly(source: String): String {
        val builder = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val skipped = skipLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                repeat(skipped - i) { builder.append(' ') }
                i = skipped
                continue
            }
            builder.append(source[i])
            i++
        }
        return builder.toString()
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
        val openBrace = nextCodeChar(source, start + declaration.length, '{')
        assertTrue("Missing body for $declaration", openBrace > start)
        val closeBrace = scanBalanced(source, openBrace + 1, '{', '}') - 1
        assertTrue(
            "Unbalanced body for $declaration",
            closeBrace > openBrace && source[closeBrace] == '}',
        )
        return source.substring(start, closeBrace + 1)
    }

    /** Returns `(start, fullCall)` for every `Text(...)` call in code, skipping literals/comments. */
    private fun textCalls(source: String): List<Pair<Int, String>> {
        val calls = mutableListOf<Pair<Int, String>>()
        codeOccurrences(source, "Text(").forEach { start ->
            val previous = if (start > 0) source[start - 1] else '\n'
            if (previous.isLetterOrDigit() || previous == '_') return@forEach
            val end = scanBalanced(source, start + 5, '(', ')')
            if (end > start + 5 && end <= source.length && source[end - 1] == ')') {
                calls += start to source.substring(start, end)
            }
        }
        return calls
    }
}
