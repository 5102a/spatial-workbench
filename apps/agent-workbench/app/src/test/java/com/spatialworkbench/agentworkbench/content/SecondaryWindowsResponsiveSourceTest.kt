package com.spatialworkbench.agentworkbench.content

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM source contract for the BASE-01 responsive hardening of the secondary windows (R-3c):
 * the overhead cockpit dashboard deck, the volumetric asset control bar and the cockpit wing
 * stream panel.
 *
 * Compose rendering (narrow windows, font scaling, rendered ellipsis, platform attachment sizing)
 * is not verified here; this test pins the source-level contracts so a later edit cannot silently
 * reintroduce the fixed 1120x104 / 480x108 / 250dp sizes or hard-clip single-line labels.
 */
class SecondaryWindowsResponsiveSourceTest {

    private val decksSource: String by lazy { readSource("EmbeddedCockpitDecks.kt") }
    private val volumeSource: String by lazy { readSource("AssetVolumeWindow.kt") }
    private val wingSource: String by lazy { readSource("CockpitWingPanels.kt") }

    @Test
    fun overheadDashboardDeckConstrainsWidthAndHeightInsteadOfFixingSize() {
        assertTrue(
            "EmbeddedCockpitDecks.kt must import TextOverflow",
            decksSource.contains("import androidx.compose.ui.text.style.TextOverflow"),
        )
        val deckBody = functionBody(decksSource, "fun OverheadCockpitDashboardDeck(")
        val deckCode = codeOnly(deckBody)
        assertFalse(
            "OverheadCockpitDashboardDeck must not force a fixed 1120dp width",
            deckCode.contains(".width(1120.dp)"),
        )
        assertFalse(
            "OverheadCockpitDashboardDeck must not force a fixed 104dp height",
            deckCode.contains(".height(104.dp)"),
        )
        assertFalse(
            "OverheadCockpitDashboardDeck must not fix its width with a hard-coded width(...) modifier",
            Regex("""\.width\(\s*\d+(?:\.\d+)?\.dp\s*\)""").containsMatchIn(deckCode),
        )
        assertTrue(
            "Overhead cockpit deck must cap width at 1120dp",
            deckCode.contains(".widthIn(max = 1120.dp)"),
        )
        assertTrue(
            "Overhead cockpit deck must fill the bounded parent width",
            deckCode.contains(".fillMaxWidth()"),
        )
        assertTrue(
            "Overhead cockpit deck must keep a minimum height of 104dp",
            deckCode.contains(".heightIn(min = 104.dp)"),
        )
        // The four instrument cards keep their existing weighted layout.
        assertEquals(
            "Overhead cockpit deck must keep the weighted glass cards",
            4,
            Regex("""SpatialGlassCard\(""").findAll(deckCode).count(),
        )
        listOf("weight(1.1f)", "weight(1.0f)", "weight(1.3f)").forEach { weight ->
            assertTrue("Overhead cockpit deck must keep $weight", deckCode.contains(weight))
        }
        assertTrue(
            "Overhead cockpit deck cards must fill their row height",
            deckCode.contains(".fillMaxHeight()"),
        )
    }

    @Test
    fun overheadDeckSingleLineTextsEllipsize() {
        assertAllMaxLinesTextCallsEllipsize(decksSource, "EmbeddedCockpitDecks.kt", minimumSites = 10)
        val singleLine = textCalls(decksSource).count { (_, call) ->
            codeOnly(call).contains("maxLines = 1")
        }
        assertTrue(
            "EmbeddedCockpitDecks.kt must keep at least nine single-line ellipsized Text calls, found $singleLine",
            singleLine >= 9,
        )
        val subtitleCall = textCallContaining(decksSource, "text = subtitle,")
        assertTrue(subtitleCall.contains("maxLines = 1"))
        assertTrue(subtitleCall.contains("overflow = TextOverflow.Ellipsis"))
    }

    @Test
    fun assetVolumeControlBarConstrainsSizeScrollsButtonsAndEllipsizesHeader() {
        assertTrue(
            "AssetVolumeWindow.kt must import TextOverflow",
            volumeSource.contains("import androidx.compose.ui.text.style.TextOverflow"),
        )
        val volumeCode = codeOnly(volumeSource)
        assertFalse(
            "AssetVolumeWindow.kt must not force a fixed 480x108dp control bar",
            volumeCode.contains(".size(width = 480.dp, height = 108.dp)"),
        )
        assertFalse(
            "AssetVolumeWindow.kt must not fix the control bar with a hard-coded size(...) modifier",
            Regex("""\.size\(\s*width\s*=\s*\d+(?:\.\d+)?\.dp\s*,\s*height\s*=\s*\d+(?:\.\d+)?\.dp\s*\)""")
                .containsMatchIn(volumeCode),
        )
        assertTrue(
            "Asset volume control bar must cap width at 480dp",
            volumeCode.contains(".widthIn(max = 480.dp)"),
        )
        assertTrue(
            "Asset volume control bar must fill the bounded attachment width",
            volumeCode.contains(".fillMaxWidth()"),
        )
        assertTrue(
            "Asset volume control bar must keep a minimum height of 108dp",
            volumeCode.contains(".heightIn(min = 108.dp)"),
        )

        val functionBody = functionBody(volumeSource, "fun AssetVolumeWindow()")
        val headerCall = textCallContaining(functionBody, "text = strings.volumeHeader(summary, state.activeAgent),")
        assertTrue(
            "Asset volume header must be single-line",
            headerCall.contains("maxLines = 1"),
        )
        assertTrue(
            "Asset volume header must ellipsize",
            headerCall.contains("overflow = TextOverflow.Ellipsis"),
        )
        assertTrue(
            "Asset volume header must fill the constrained panel width",
            headerCall.contains("Modifier.fillMaxWidth()"),
        )

        val firstButton = functionBody.indexOf("SpatialGlassButton(")
        assertTrue("Asset volume control bar must keep its action buttons", firstButton >= 0)
        val rowStart = functionBody.lastIndexOf("Row(", firstButton)
        assertTrue("Asset volume buttons must live in a Row", rowStart >= 0)
        val rowOpen = nextCodeChar(functionBody, rowStart + 4, '{')
        assertTrue("Asset volume button Row must have a lambda body", rowOpen > rowStart)
        val rowEnd = scanBalanced(functionBody, rowOpen + 1, '{', '}') - 1
        assertTrue("Asset volume button Row must be balanced", rowEnd > rowOpen)
        val buttonRow = functionBody.substring(rowStart, rowEnd + 1)
        assertTrue(
            "Asset volume button Row must scroll horizontally instead of overflowing",
            codeOnly(buttonRow).contains("horizontalScroll(rememberScrollState())"),
        )
        assertEquals(
            "Asset volume control bar must keep all three action buttons",
            3,
            Regex("""SpatialGlassButton\(""").findAll(codeOnly(buttonRow)).count(),
        )
        listOf(
            "text = strings.rotateButton",
            "text = strings.themeShortButton",
            "text = strings.closeButton",
        ).forEach { marker ->
            assertTrue("Asset volume button Row must keep $marker", buttonRow.contains(marker))
        }
        assertNoNestedHorizontalScrollerControls(buttonRow, "AssetVolumeWindow.kt button Row")
        assertAllMaxLinesTextCallsEllipsize(volumeSource, "AssetVolumeWindow.kt", minimumSites = 1)
    }

    @Test
    fun cockpitWingPanelKeepsPlatformGeometryAndUsesHeightRange() {
        assertTrue(
            "CockpitWingPanels.kt must import TextOverflow",
            wingSource.contains("import androidx.compose.ui.text.style.TextOverflow"),
        )
        val wingCode = codeOnly(wingSource)
        assertTrue(
            "CockpitWingPanels.kt must keep the platform wing width clamp coerceIn(280, 520)",
            wingCode.contains(".width(wingWidthDp.coerceIn(280, 520).dp)"),
        )
        assertFalse(
            "CockpitWingPanels.kt must not fix the side stream height at 250dp",
            wingCode.contains(".height(250.dp)"),
        )
        assertTrue(
            "CockpitWingPanels.kt must bound the side stream height with a 200dp..250dp range",
            wingCode.contains(".heightIn(min = 200.dp, max = 250.dp)"),
        )
        val wingFunction = functionBody(wingSource, "fun PcStreamPreviewWingContent(")
        val streamCall = wingFunction.substring(
            wingFunction.indexOf("EmbeddedAetherDesktopDeck("),
            wingFunction.indexOf("SpatialGlassCard(", wingFunction.indexOf("EmbeddedAetherDesktopDeck(")),
        )
        assertTrue(
            "Side stream preview must keep fillMaxWidth",
            streamCall.contains(".fillMaxWidth()"),
        )
        assertTrue(
            "Side stream preview must use the height range",
            streamCall.contains(".heightIn(min = 200.dp, max = 250.dp)"),
        )
        assertAllMaxLinesTextCallsEllipsize(wingSource, "CockpitWingPanels.kt", minimumSites = 6)
        val singleLine = textCalls(wingSource).count { (_, call) ->
            codeOnly(call).contains("maxLines = 1")
        }
        assertTrue(
            "CockpitWingPanels.kt must keep at least five single-line ellipsized Text calls, found $singleLine",
            singleLine >= 5,
        )
    }

    @Test
    fun narrowRowsGiveLeadingTextWeightSoTrailingControlsKeepWidth() {
        val subtitleCall = textCallContaining(decksSource, "text = subtitle,")
        assertTrue(
            "Overhead deck subtitle must claim remaining row width with Modifier.weight(1f)",
            codeOnly(subtitleCall).contains("modifier = Modifier.weight(1f)"),
        )
        assertTrue(
            "Overhead deck subtitle must keep single-line ellipsis",
            subtitleCall.contains("maxLines = 1") && subtitleCall.contains("overflow = TextOverflow.Ellipsis"),
        )
        val subtitleRow = enclosingRowHeader(decksSource, "text = subtitle,")
        assertTrue(
            "Overhead deck status Row must take remaining width after the trailing controls",
            subtitleRow.contains("Modifier.weight(1f)"),
        )
        val envLabelCall = textCallContaining(decksSource, "text = overheadEnvLabel,")
        assertTrue(
            "Overhead env label must claim remaining row width with Modifier.weight(1f)",
            codeOnly(envLabelCall).contains("modifier = Modifier.weight(1f)"),
        )
        assertTrue(
            "Overhead env label must keep single-line ellipsis",
            envLabelCall.contains("maxLines = 1") && envLabelCall.contains("overflow = TextOverflow.Ellipsis"),
        )
        val wingTitleCall = textCallContaining(wingSource, "strings.wingModuleLabel(module)")
        assertTrue(
            "Cockpit wing title must claim remaining row width with Modifier.weight(1f)",
            codeOnly(wingTitleCall).contains("modifier = Modifier.weight(1f)"),
        )
        assertTrue(
            "Cockpit wing title must keep single-line ellipsis",
            wingTitleCall.contains("maxLines = 1") && wingTitleCall.contains("overflow = TextOverflow.Ellipsis"),
        )
    }

    @Test
    fun sourceScannerDetectsMissingEllipsisAndFixedDimensions() {
        val missing = "Text(\n    text = label,\n    maxLines = 1,\n)"
        val calls = textCalls(missing).filter { (_, call) ->
            codeOnly(call).contains("maxLines = 1") &&
                !codeOnly(call).contains("overflow = TextOverflow.Ellipsis")
        }
        assertEquals(1, calls.size)
        val fixed = "Text(\n    text = label,\n    maxLines = 1,\n    overflow = TextOverflow.Ellipsis,\n)"
        assertEquals(
            0,
            textCalls(fixed).count { (_, call) ->
                codeOnly(call).contains("maxLines = 1") &&
                    !codeOnly(call).contains("overflow = TextOverflow.Ellipsis")
            },
        )
        assertEquals(
            "helper composable arguments named maxLines must not be treated as Text calls",
            0,
            textCalls("OverheadStatusRow(maxLines = 1)").size,
        )
        val synthetic = "fun demo() {\n    // } comment\n    if (x) { Text(\"}\") }\n}"
        assertEquals(synthetic, functionBody(synthetic, "fun demo("))
        assertFalse(
            "width(1120.dp) inside a comment or string must not be flagged as code",
            codeOnly("// .width(1120.dp)\nval label = \".width(1120.dp)\"").contains(".width(1120.dp)"),
        )
        val nested = "Row(Modifier.horizontalScroll(rememberScrollState())) { SpatialSegmentedControl() }"
        assertNestedControlViolationDetected(nested)
    }

    private fun assertNestedControlViolationDetected(source: String) {
        val violations = mutableListOf<String>()
        listOf("SpatialSegmentedControl", "SpatialTabs").forEach { name ->
            Regex("""\b$name\s*\(""").findAll(source).forEach { match ->
                val openParen = source.indexOf('(', match.range.first)
                val closeParen = scanBalanced(source, openParen + 1, '(', ')') - 1
                val args = source.substring(openParen + 1, closeParen)
                if (!Regex("""\bscrollable\s*=\s*false\b""").containsMatchIn(args)) {
                    violations += name
                }
            }
        }
        assertEquals(listOf("SpatialSegmentedControl"), violations)
    }

    private fun assertNoNestedHorizontalScrollerControls(source: String, where: String) {
        listOf("SpatialSegmentedControl", "SpatialTabs").forEach { name ->
            Regex("""\b$name\s*\(""").findAll(source).forEach { match ->
                val openParen = source.indexOf('(', match.range.first)
                val closeParen = scanBalanced(source, openParen + 1, '(', ')') - 1
                val args = source.substring(openParen + 1, closeParen)
                assertTrue(
                    "$where: $name inside a horizontal scroller must pass scrollable = false",
                    Regex("""\bscrollable\s*=\s*false\b""").containsMatchIn(args),
                )
            }
        }
    }

    private fun assertAllMaxLinesTextCallsEllipsize(source: String, fileName: String, minimumSites: Int) {
        val calls = textCalls(source).filter { (_, call) -> Regex("""\bmaxLines\s*=""").containsMatchIn(codeOnly(call)) }
        assertTrue(
            "Expected at least $minimumSites Text calls with maxLines in $fileName, found ${calls.size}",
            calls.size >= minimumSites,
        )
        calls.forEach { (start, call) ->
            assertTrue(
                "$fileName:${lineNumber(source, start)} Text call with maxLines must declare overflow = TextOverflow.Ellipsis",
                codeOnly(call).contains("overflow = TextOverflow.Ellipsis"),
            )
        }
    }

    /** Returns the `Row(...)` header text (up to its lambda brace) enclosing [marker]. */
    private fun enclosingRowHeader(source: String, marker: String): String {
        val index = source.indexOf(marker)
        assertTrue("Missing marker $marker", index >= 0)
        val rowStart = source.lastIndexOf("Row(", index)
        assertTrue("Missing Row( before $marker", rowStart >= 0)
        val openBrace = nextCodeChar(source, rowStart + 4, '{')
        assertTrue("Row containing $marker must have a lambda body", openBrace > rowStart)
        return codeOnly(source.substring(rowStart, openBrace))
    }

    private fun readSource(fileName: String): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/content/$fileName"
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
