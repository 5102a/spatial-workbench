package com.spatialworkbench.agentworkbench.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeResponsiveSourceTest {

    @Test
    fun productHeaderUsesResponsiveWidthClassifierAndTwoRowBelowExpanded() {
        val source = readHomePage()
        val body = functionBody(source, "fun ProductHeaderBar(")
        assertTrue("Header must measure its own constraints", body.contains("BoxWithConstraints("))
        assertTrue(
            "Header must classify width with SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)",
            body.contains("SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)"),
        )
        assertTrue("Header must branch on SpatialWidthClassV2.EXPANDED", body.contains("SpatialWidthClassV2.EXPANDED"))
        assertTrue("Header must contain a narrow-window Column layout", body.contains("Column("))
        assertTrue(
            "Narrow header must scroll modes and voice pill horizontally",
            body.contains("horizontalScroll(rememberScrollState())"),
        )
        assertTrue(
            "Modes inside the header horizontal scroller must opt out of internal scrolling",
            body.contains("scrollable = false"),
        )
        assertEquals("Header must render the segmented mode switcher once per branch", 2, countOf(body, "SpatialSegmentedControl("))
        assertEquals("Header must render the voice pill once per branch", 2, countOf(body, "SpatialVoiceHeaderPill("))
        assertEquals("Header must share utility controls across both branches", 2, countOf(body, "ProductHeaderUtilityControls("))
        val controls = functionBody(source, "fun ProductHeaderUtilityControls(")
        assertEquals(
            "Utility controls must keep all three ghost buttons",
            3,
            countOf(controls, "SpatialGhostIconButton("),
        )
    }

    @Test
    fun controlCenterHeaderStacksSearchAndTabsBelowExpanded() {
        val source = readHomePage()
        val body = functionBody(source, "fun LowFrequencySettingsDropdown(")
        assertTrue("Control center header must measure its own constraints", body.contains("BoxWithConstraints("))
        assertTrue(
            "Control center header must classify width with SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)",
            body.contains("SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)"),
        )
        assertTrue(
            "Control center header must keep the expanded single-row branch",
            body.contains("SpatialWidthClassV2.EXPANDED"),
        )
        assertEquals("Control center header must keep search field in both branches", 2, countOf(body, "TextField("))
        assertEquals("Control center header must keep tabs in both branches", 2, countOf(body, "SpatialTabs("))
        assertTrue(
            "Narrow control center tabs must be scrollable and span the row",
            body.contains("scrollable = true") && body.contains("modifier = Modifier.fillMaxWidth()"),
        )
        assertTrue(body.contains("ControlCenterRoleDomains.tabs"))
        assertTrue(body.contains("SpatialControlSizeV2.SM"))
        assertTrue(body.contains("contentDesc = if (isZh) \"关闭控制中心\" else \"Close Control Center\""))
        val scrollIndex = body.indexOf(".verticalScroll(rememberScrollState())")
        assertTrue("Control center body must keep its single vertical scroll region", scrollIndex > 0)
        val scrollWindow = body.substring((scrollIndex - 400).coerceAtLeast(0), scrollIndex)
        assertTrue(scrollWindow.contains(".weight(1f, fill = false)"))
        assertTrue(scrollWindow.contains(".fillMaxWidth()"))
        val diagnosticsIndex = body.indexOf("SpatialRoleDomainV2.DIAGNOSTICS -> DiagnosticsDomainContent(")
        assertTrue("Diagnostics domain must stay after the scrolling body", diagnosticsIndex > scrollIndex)
    }

    @Test
    fun kpiStripUsesTwoByTwoBelowExpandedAndEllipsizesText() {
        val source = readHomePage()
        val body = functionBody(source, "fun VisualCommandDashboardDeck(")
        assertTrue("KPI strip must measure available width", body.contains("BoxWithConstraints("))
        assertTrue(
            "KPI strip must branch on SpatialWidthClassV2.EXPANDED",
            body.contains("SpatialWidthClassV2.EXPANDED"),
        )
        assertTrue(
            "Below expanded KPI strip must stack two rows in a Column",
            body.contains("} else {") && body.contains("Column(verticalArrangement = Arrangement.spacedBy(kpiGap))"),
        )
        assertEquals("KPI agents card appears in expanded and narrow layouts", 2, countOf(body, "KpiAgentsCard("))
        assertEquals("KPI approvals card appears in expanded and narrow layouts", 2, countOf(body, "KpiApprovalsCard("))
        assertEquals("KPI stream card appears in expanded and narrow layouts", 2, countOf(body, "KpiStreamCard("))
        assertEquals("KPI hybrid card appears in expanded and narrow layouts", 2, countOf(body, "KpiHybridCard("))
        assertTrue(
            "Cards must share available width with Modifier.weight(1f)",
            countOf(body, "modifier = Modifier.weight(1f)") >= 8,
        )
        for (card in listOf("KpiAgentsCard", "KpiApprovalsCard", "KpiStreamCard", "KpiHybridCard")) {
            val cardBody = functionBody(source, "fun $card(")
            assertTrue("$card must truncate single-line labels", cardBody.contains("overflow = TextOverflow.Ellipsis"))
        }
        for (card in listOf("KpiAgentsCard", "KpiApprovalsCard", "KpiStreamCard")) {
            val cardBody = functionBody(source, "fun $card(")
            assertTrue(
                "$card primary value must claim remaining width so dot/tag does not squeeze it",
                cardBody.contains("modifier = Modifier.weight(1f)"),
            )
        }
    }

    @Test
    fun compactKpiCardsAllowTwoLineWrappingWhileExpandedAndMediumStaySingleLine() {
        val source = readHomePage()
        val body = functionBody(source, "fun VisualCommandDashboardDeck(")
        assertTrue(
            "KPI wrapping flag must derive only from SpatialWidthClassV2.COMPACT",
            body.contains("val compactKpi = widthClass == SpatialWidthClassV2.COMPACT"),
        )
        assertEquals(
            "Only the COMPACT wrapping flag may branch on COMPACT; 2x2 layout must stay EXPANDED-based",
            1,
            countOf(body, "SpatialWidthClassV2.COMPACT"),
        )
        assertTrue(
            "KPI layout must keep branching on SpatialWidthClassV2.EXPANDED",
            body.contains("if (widthClass == SpatialWidthClassV2.EXPANDED)"),
        )
        val expectedMaxLines = linkedMapOf(
            "KpiAgentsCard" to 2,
            "KpiApprovalsCard" to 2,
            "KpiStreamCard" to 3,
            "KpiHybridCard" to 3,
        )
        for ((card, expectedCount) in expectedMaxLines) {
            assertEquals(
                "$card must be invoked once per layout branch",
                2,
                countOf(body, "$card("),
            )
            val cardBody = functionBody(source, "fun $card(")
            assertTrue("$card must accept the compact wrapping flag", cardBody.contains("compact: Boolean"))
            assertEquals(
                "$card must allow two lines only when compact and stay single-line otherwise",
                expectedCount,
                countOf(cardBody, "maxLines = if (compact) 2 else 1"),
            )
            assertFalse(
                "$card must not keep fixed single-line maxLines = 1",
                Regex("""\bmaxLines\s*=\s*1\b""").containsMatchIn(cardBody),
            )
            assertTrue("$card must keep ellipsis overflow", cardBody.contains("overflow = TextOverflow.Ellipsis"))
        }
        assertEquals(
            "All four KPI cards in both layout branches must receive compact = compactKpi",
            8,
            countOf(body, "compact = compactKpi,"),
        )
    }

    @Test
    fun homePageAvoidsCardOverridesFixedHudWidthAndDebugMarkers() {
        val source = readHomePage()
        assertFalse("HomePage must not use LocalSpatialThemeTokens", source.contains("LocalSpatialThemeTokens"))
        assertFalse("HomePage must not override card padding", source.contains("contentPaddingDp ="))
        assertFalse("HomePage must not override card corner radius", source.contains("cornerRadiusDp ="))
        assertFalse("HomePage must not reintroduce nested fixed-height control center body", source.contains("heightIn(max = 320.dp)"))
        assertFalse("HomePage must not keep the fixed 340dp hybrid HUD width", Regex("""\.width\(\s*340\.dp\s*\)""").containsMatchIn(source))
        assertTrue(
            "Hybrid HUD must cap its width and fill available width instead",
            Regex("""\.widthIn\(max = 340\.dp\)\s*\n\s*\.fillMaxWidth\(\)""").containsMatchIn(source),
        )
        val wipMarker = "TO" + "DO"
        val suppressMarker = "@Sup" + "press"
        val ignoreMarker = "@Ig" + "nore"
        assertFalse(
            "HomePage must not add work-in-progress markers",
            Regex("""\b$wipMarker\b""").containsMatchIn(stripCommentsAndLiterals(source)),
        )
        assertFalse("HomePage must not add suppression annotations", source.contains(suppressMarker))
        assertFalse("HomePage must not add ignored-test annotations", source.contains(ignoreMarker))
    }

    @Test
    fun homeSingleLineTextsDeclareEllipsisOverflow() {
        val source = readHomePage()
        val code = stripCommentsAndLiterals(source)
        val violations = mutableListOf<String>()
        val maxLinesMarker = Regex("""\bmaxLines\s*=""")
        maxLinesMarker.findAll(code).forEach { match ->
            val callStart = code.lastIndexOf("Text(", match.range.first)
            if (callStart < 0) {
                violations += "maxLines outside a Text call at offset ${match.range.first}"
                return@forEach
            }
            val callEnd = scanBalanced(code, callStart + 5, '(', ')')
            val call = code.substring(callStart, callEnd)
            if (!call.contains("overflow = TextOverflow.Ellipsis")) {
                violations += "Text call at line ${lineNumber(code, match.range.first)} sets maxLines without Ellipsis overflow"
            }
        }
        assertTrue(violations.joinToString(separator = "\n"), violations.isEmpty())
    }

    @Test
    fun compactControlsStackAndSettingsCopyIsPreserved() {
        val source = readHomePage()
        val appBody = functionBody(source, "fun AppDomainContent(")
        assertTrue("App settings must respond to compact width", countOf(appBody, "SpatialWidthClassV2.COMPACT") >= 2)
        assertTrue(appBody.contains("CockpitGeometryQuickButtons("))
        assertTrue(appBody.contains("CockpitGeometryOptionRow("))
        assertTrue(appBody.contains("SpatialSectionHeader(title = if (isZh) \"智能体 & A2A\" else \"AGENT & A2A\")"))
        assertTrue(appBody.contains("AgentAndA2aSettingsSection(strings = strings, approvalSheetState = approvalSheetState)"))
        val triStateBody = functionBody(source, "fun ViewerOverrideTriStateRow(")
        assertTrue(
            "Tri-state override rows must stack below compact width",
            triStateBody.contains("SpatialWidthClassV2.COMPACT") && triStateBody.contains("ViewerOverrideTriStateControl("),
        )
        val diagnosticsBody = functionBody(source, "fun DiagnosticsDomainContent(")
        assertTrue(
            "Diagnostics status row must scroll horizontally instead of clipping",
            diagnosticsBody.contains("horizontalScroll(rememberScrollState())"),
        )
        assertTrue(diagnosticsBody.contains("overflow = TextOverflow.Ellipsis"))
    }

    @Test
    fun cockpitDesignSystemStructuralContractsRemainPresent() {
        val source = readHomePage()
        val required = listOf(
            "SpatialTabs(",
            "ControlCenterRoleDomains.tabs",
            "SpatialControlSizeV2.SM",
            "selectedIndex",
            "onPreviewKeyEvent",
            "controlCenterDismissesOnKey(event.key, event.type)",
            "focusRequester.requestFocus()",
            "focusRequester(focusRequester)",
            "focusable()",
            "contentDescription = dialogTitle",
            "LocalSpatialV2Tokens.current",
            "SpatialDesignTokensV2.spacing",
            "appHealthAccent(",
            "agentStatusAccent(",
            "ViewerDomainContent(",
            "HostDomainContent(",
            "AppDomainContent(",
            "DiagnosticsDomainContent(",
            "ViewerOverrideContract.BOUNDARY_NOTICE_ZH",
            "SpatialPanelScaffold(bottomAugmentBar = null)",
            "Rotation3D(",
            "NormalizedPoint3D.Right",
            "NormalizedPoint3D.Left",
            "degree = wingCurveDeg",
            "degree = -wingCurveDeg",
        )
        val missing = required.filterNot { source.contains(it) }
        assertTrue("Missing cockpit design-system contracts: $missing", missing.isEmpty())
    }

    private fun readHomePage(): String {
        val candidates = listOf(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt",
            "app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt",
            "../app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt",
            "src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt",
            "../../apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt",
        )
        val file = candidates.map(::File).firstOrNull { it.isFile }
        assertTrue(
            "Unable to locate HomePage.kt from ${File(".").absolutePath}; tried $candidates",
            file != null,
        )
        return file!!.readText().replace("\r\n", "\n")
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

    private fun skipLiteralOrComment(source: String, start: Int): Int? {
        if (start + 1 >= source.length) return null
        return when {
            source.startsWith("//", start) -> {
                val newline = source.indexOf('\n', start)
                if (newline < 0) source.length else newline
            }
            source.startsWith("/*", start) -> {
                val end = source.indexOf("*/", start + 2)
                if (end < 0) source.length else end + 2
            }
            source.startsWith("\"\"\"", start) -> {
                val end = source.indexOf("\"\"\"", start + 3)
                if (end < 0) source.length else end + 3
            }
            source[start] == '"' -> skipStringLiteral(source, start)
            source[start] == '\'' -> skipCharLiteral(source, start)
            else -> null
        }
    }

    private fun skipStringLiteral(source: String, quoteIndex: Int): Int {
        var i = quoteIndex + 1
        while (i < source.length) {
            when (source[i]) {
                '\\' -> i += 2
                '"' -> return i + 1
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
                else -> i++
            }
        }
        return source.length
    }

    private fun countOf(source: String, marker: String): Int {
        var count = 0
        var index = source.indexOf(marker)
        while (index >= 0) {
            count++
            index = source.indexOf(marker, index + marker.length)
        }
        return count
    }

    private fun lineNumber(source: String, offset: Int): Int =
        1 + source.substring(0, offset).count { it == '\n' }
}
