package com.spatialworkbench.agentworkbench.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
        val bodyCode = stripCommentsAndLiterals(body)
        assertTrue("Control center header must measure its own constraints", bodyCode.contains("BoxWithConstraints("))
        assertTrue(
            "Control center header must classify width with SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)",
            bodyCode.contains("SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)"),
        )
        assertTrue(
            "Control center header must keep the expanded single-row branch",
            bodyCode.contains("SpatialWidthClassV2.EXPANDED"),
        )
        assertEquals("Control center header must keep search field in both branches", 2, countOf(bodyCode, "TextField("))
        assertEquals("Control center header must keep tabs in both branches", 2, countOf(bodyCode, "SpatialTabs("))
        assertTrue(
            "Narrow control center tabs must be scrollable and span the row",
            bodyCode.contains("scrollable = true") && bodyCode.contains("modifier = Modifier.fillMaxWidth()"),
        )
        assertTrue(bodyCode.contains("ControlCenterRoleDomains.tabs"))
        assertTrue(bodyCode.contains("SpatialControlSizeV2.SM"))
        assertTrue(body.contains("contentDesc = if (isZh) \"关闭控制中心\" else \"Close Control Center\""))

        val (scrollArgs, scrollBody) = scrollColumnRegion(bodyCode)
        val scrollModifierArgs = topLevelArguments(scrollArgs).filter { it.contains(".verticalScroll(") }
        assertEquals(
            "Control center body must keep exactly one vertical scroll modifier argument",
            1,
            scrollModifierArgs.size,
        )
        val scrollModifier = scrollModifierArgs.single()
        assertTrue(
            "Scroll region must be bounded via weight(1f, fill = false) on the same modifier chain",
            Regex("""\.\s*weight\s*\(\s*1f\s*,\s*fill\s*=\s*false\s*\)""").containsMatchIn(scrollModifier),
        )
        assertTrue(
            "Scroll region must fill the card width on the same modifier chain",
            Regex("""\.\s*fillMaxWidth\s*\(\s*\)""").containsMatchIn(scrollModifier),
        )
        assertTrue(
            "Scroll region must keep verticalScroll(rememberScrollState())",
            Regex("""\.\s*verticalScroll\s*\(\s*rememberScrollState\s*\(\s*\)\s*\)""").containsMatchIn(scrollModifier),
        )
        assertTrue(
            "Control center scroll body must dispatch the when over role domains",
            Regex("""\bwhen\s*\(\s*domain\.roleDomain\s*\)""").containsMatchIn(scrollBody),
        )
        listOf("ViewerDomainContent", "HostDomainContent", "AppDomainContent", "DiagnosticsDomainContent").forEach { name ->
            assertTrue(
                "$name must stay inside the scrolling body",
                Regex("""(?<![A-Za-z0-9_])$name\s*\(""").containsMatchIn(scrollBody),
            )
        }
        assertTrue(
            "Diagnostics domain must be dispatched inside the scrolling body",
            Regex("""SpatialRoleDomainV2\s*\.\s*DIAGNOSTICS\s*->\s*DiagnosticsDomainContent\s*\(""").containsMatchIn(scrollBody),
        )
    }

    @Test
    fun kpiStripUsesTwoByTwoBelowExpandedAndEllipsizesText() {
        val source = readHomePage()
        val body = functionBody(source, "fun VisualCommandDashboardDeck(")
        val bodyCode = stripCommentsAndLiterals(body)
        assertTrue("KPI strip must measure available width", bodyCode.contains("BoxWithConstraints("))
        assertTrue(
            "KPI strip must branch on SpatialWidthClassV2.EXPANDED",
            bodyCode.contains("SpatialWidthClassV2.EXPANDED"),
        )
        assertTrue(
            "Below expanded KPI strip must stack two rows in a Column",
            bodyCode.contains("} else {") &&
                Regex(
                    """Column\s*\(\s*verticalArrangement\s*=\s*Arrangement\.spacedBy\s*\(\s*kpiGap\s*\)\s*\)""",
                ).containsMatchIn(bodyCode),
        )
        val (expandedBranch, compactBranch) = ifElseBranches(
            bodyCode,
            Regex("""\bif\s*\(\s*widthClass\s*==\s*SpatialWidthClassV2\.EXPANDED\s*\)"""),
        )
        assertTrue(
            "EXPANDED KPI strip must be wrapped in a Row",
            Regex("""^\s*Row\s*\(""").containsMatchIn(expandedBranch),
        )
        val expandedRows = callBlocks(expandedBranch, "Row")
        assertEquals("EXPANDED KPI strip must have exactly one Row", 1, expandedRows.size)
        val expandedRow = expandedRows.single()
        val cards = listOf("KpiAgentsCard", "KpiApprovalsCard", "KpiStreamCard", "KpiHybridCard")
        cards.forEach { card ->
            assertEquals("$card must appear once in the EXPANDED Row", 1, countCall(expandedRow.body, card))
        }

        assertTrue(
            "Non-expanded KPI strip must start with a Column",
            Regex("""^\s*Column\s*\(""").containsMatchIn(compactBranch),
        )
        val compactColumns = callBlocks(compactBranch, "Column")
        assertEquals("Non-expanded KPI strip must be a single Column", 1, compactColumns.size)
        val compactColumn = compactColumns.single()
        assertTrue(
            "Non-expanded KPI Column must preserve kpiGap spacing",
            Regex("""verticalArrangement\s*=\s*Arrangement\.spacedBy\s*\(\s*kpiGap\s*\)""")
                .containsMatchIn(compactColumn.args),
        )
        val compactRows = callBlocks(compactColumn.body, "Row")
        assertEquals("Non-expanded KPI strip must stack exactly two Rows", 2, compactRows.size)
        assertEquals(
            "No KPI Row may sit outside the non-expanded Column",
            compactRows.size,
            callBlocks(compactBranch, "Row").size,
        )
        val rowFor = cards.associateWith { card ->
            compactRows.indexOfFirst { row -> countCall(row.body, card) == 1 }
        }
        rowFor.forEach { (card, rowIndex) ->
            assertTrue("$card must appear in exactly one non-expanded Row", rowIndex >= 0)
        }
        assertEquals(
            "Agents and Approvals must share the first non-expanded Row",
            rowFor.getValue("KpiAgentsCard"),
            rowFor.getValue("KpiApprovalsCard"),
        )
        assertEquals(
            "Stream and Hybrid must share the second non-expanded Row",
            rowFor.getValue("KpiStreamCard"),
            rowFor.getValue("KpiHybridCard"),
        )
        assertNotEquals(
            "Agents and Stream must sit in different non-expanded Rows",
            rowFor.getValue("KpiAgentsCard"),
            rowFor.getValue("KpiStreamCard"),
        )
        cards.forEach { card ->
            assertEquals(
                "$card must appear exactly once below EXPANDED",
                1,
                compactRows.sumOf { row -> countCall(row.body, card) },
            )
        }

        assertEquals("KPI agents card appears in expanded and narrow layouts", 2, countOf(bodyCode, "KpiAgentsCard("))
        assertEquals("KPI approvals card appears in expanded and narrow layouts", 2, countOf(bodyCode, "KpiApprovalsCard("))
        assertEquals("KPI stream card appears in expanded and narrow layouts", 2, countOf(bodyCode, "KpiStreamCard("))
        assertEquals("KPI hybrid card appears in expanded and narrow layouts", 2, countOf(bodyCode, "KpiHybridCard("))
        assertTrue(
            "Cards must share available width with Modifier.weight(1f)",
            countOf(bodyCode, "modifier = Modifier.weight(1f)") >= 8,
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
        val code = stripCommentsAndLiterals(readHomePage())
        val violations = singleLineTextViolations(code)
        assertTrue(violations.joinToString(separator = "\n"), violations.isEmpty())

        // Probe for the old "last Text( before maxLines" heuristic: an isolated maxLines after a
        // complete ellipsized Text call must not borrow that call's overflow.
        val isolated = """
            fun demo() {
                Text(text = "ok", maxLines = 1, overflow = TextOverflow.Ellipsis)
                val maxLines = 2
            }
        """.trimIndent()
        assertTrue(
            "maxLines outside a Text call must be reported",
            singleLineTextViolations(isolated).any { it.contains("maxLines outside a Text call") },
        )
        val clipped = """
            fun demo() {
                Text(text = "label", maxLines = 1)
            }
        """.trimIndent()
        assertTrue(
            "Text(maxLines) without Ellipsis overflow must be reported",
            singleLineTextViolations(clipped).any { it.contains("without Ellipsis overflow") },
        )
        val nested = """
            fun demo() {
                Column {
                    Text(text = "a", maxLines = 1)
                }
                Text(text = "b", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        """.trimIndent()
        assertTrue(
            "A later ellipsized Text call must not cover an earlier clipped Text call",
            singleLineTextViolations(nested).any { it.contains("without Ellipsis overflow") },
        )
        val fixed = """
            fun demo() {
                Text(text = "label", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        """.trimIndent()
        assertTrue(singleLineTextViolations(fixed).isEmpty())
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
        if (start >= source.length) return null
        return when {
            source.startsWith("//", start) -> {
                val newline = source.indexOf('\n', start)
                if (newline < 0) source.length else newline
            }
            source.startsWith("/*", start) -> {
                var depth = 1
                var i = start + 2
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
                i
            }
            source.startsWith("\"\"\"", start) -> skipRawStringLiteral(source, start)
            source[start] == '"' -> skipStringLiteral(source, start)
            source[start] == '\'' -> skipCharLiteral(source, start)
            else -> null
        }
    }

    private fun skipRawStringLiteral(source: String, quoteIndex: Int): Int {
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

    private fun skipStringLiteral(source: String, quoteIndex: Int): Int {
        var i = quoteIndex + 1
        while (i < source.length) {
            val c = source[i]
            when {
                c == '\\' && i + 1 < source.length -> i += 2
                c == '"' -> return i + 1
                c == '\n' -> return i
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
                '\n' -> return i
                else -> i++
            }
        }
        return source.length
    }

    private fun scrollColumnRegion(code: String): Pair<String, String> {
        val scrollMarker = Regex("""\.\s*verticalScroll\s*\(\s*rememberScrollState\s*\(\s*\)\s*\)""").find(code)
        assertTrue("Control center domain body must be vertically scrollable", scrollMarker != null)
        val scrollStart = scrollMarker!!.range.first
        var depth = 0
        var cursor = scrollStart - 1
        while (cursor >= 0) {
            when (code[cursor]) {
                ')' -> depth++
                '(' -> if (depth == 0) break else depth--
            }
            cursor--
        }
        assertTrue("verticalScroll must be chained inside a call", cursor >= 0)
        val openParen = cursor
        var nameCursor = openParen - 1
        while (nameCursor >= 0 && code[nameCursor].isWhitespace()) nameCursor--
        val nameEnd = nameCursor + 1
        while (nameCursor >= 0 && (code[nameCursor].isLetterOrDigit() || code[nameCursor] == '_')) nameCursor--
        val callee = code.substring(nameCursor + 1, nameEnd)
        assertEquals("Scroll region must be a Column modifier chain", "Column", callee)
        val closeParen = scanBalanced(code, openParen + 1, '(', ')') - 1
        assertTrue("Unbalanced scroll Column arguments", closeParen > openParen && code[closeParen] == ')')
        val args = code.substring(openParen + 1, closeParen)
        val openBrace = nextCodeChar(code, closeParen + 1, '{')
        assertTrue("Scroll Column must have a trailing content block", openBrace > closeParen)
        assertTrue(
            "Scroll Column content block must directly follow the modifier arguments",
            code.substring(closeParen + 1, openBrace).isBlank(),
        )
        val closeBrace = scanBalanced(code, openBrace + 1, '{', '}') - 1
        assertTrue("Unbalanced scroll Column body", closeBrace > openBrace && code[closeBrace] == '}')
        return args to code.substring(openBrace + 1, closeBrace)
    }

    private fun topLevelArguments(args: String): List<String> {
        val result = mutableListOf<String>()
        var depth = 0
        var start = 0
        for (index in args.indices) {
            when (args[index]) {
                '(', '{', '[' -> depth++
                ')', '}', ']' -> depth--
                ',' -> if (depth == 0) {
                    result += args.substring(start, index)
                    start = index + 1
                }
            }
        }
        result += args.substring(start)
        return result.filter { it.isNotBlank() }
    }

    private fun ifElseBranches(code: String, condition: Regex): Pair<String, String> {
        val match = condition.find(code)
        assertTrue("Missing condition ${condition.pattern}", match != null)
        val afterCondition = match!!.range.last + 1
        val openIf = nextCodeChar(code, afterCondition, '{')
        assertTrue("Missing if block for ${condition.pattern}", openIf > afterCondition)
        assertTrue(
            "Unexpected tokens between condition and if block",
            code.substring(afterCondition, openIf).isBlank(),
        )
        val closeIf = scanBalanced(code, openIf + 1, '{', '}') - 1
        assertTrue("Unbalanced if block for ${condition.pattern}", closeIf > openIf && code[closeIf] == '}')
        var cursor = closeIf + 1
        while (cursor < code.length && code[cursor].isWhitespace()) cursor++
        assertTrue("Expected else after if block", code.startsWith("else", cursor))
        val openElse = nextCodeChar(code, cursor + 4, '{')
        assertTrue("Missing else block for ${condition.pattern}", openElse > cursor)
        assertTrue(
            "Unexpected tokens between else and its block",
            code.substring(cursor + 4, openElse).isBlank(),
        )
        val closeElse = scanBalanced(code, openElse + 1, '{', '}') - 1
        assertTrue("Unbalanced else block for ${condition.pattern}", closeElse > openElse && code[closeElse] == '}')
        return code.substring(openIf + 1, closeIf) to code.substring(openElse + 1, closeElse)
    }

    private data class CallBlock(val name: String, val start: Int, val args: String, val body: String)

    private fun callBlocks(source: String, name: String): List<CallBlock> {
        val pattern = Regex("""(?<![A-Za-z0-9_])${Regex.escape(name)}\s*\(""")
        val blocks = mutableListOf<CallBlock>()
        pattern.findAll(source).forEach { match ->
            val openParen = match.range.last
            val closeParen = scanBalanced(source, openParen + 1, '(', ')') - 1
            if (closeParen <= openParen || source.getOrNull(closeParen) != ')') return@forEach
            var cursor = closeParen + 1
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
            if (source.getOrNull(cursor) != '{') return@forEach
            val closeBrace = scanBalanced(source, cursor + 1, '{', '}') - 1
            if (closeBrace <= cursor || source.getOrNull(closeBrace) != '}') return@forEach
            blocks += CallBlock(
                name = name,
                start = match.range.first,
                args = source.substring(openParen + 1, closeParen),
                body = source.substring(cursor + 1, closeBrace),
            )
        }
        return blocks
    }

    private fun countCall(source: String, name: String): Int =
        Regex("""(?<![A-Za-z0-9_])${Regex.escape(name)}\s*\(""").findAll(source).count()

    private fun singleLineTextViolations(code: String): List<String> {
        val calls = textCallSpans(code)
        val violations = mutableListOf<String>()
        Regex("""\bmaxLines\s*=""").findAll(code).forEach { match ->
            val containing = calls.filter { match.range.first in it }
            when {
                containing.isEmpty() ->
                    violations += "maxLines outside a Text call at offset ${match.range.first}"
                containing.size > 1 ->
                    violations += "maxLines nested in multiple Text calls at offset ${match.range.first}"
                else -> {
                    val call = containing.single()
                    val callText = code.substring(call.first, call.last + 1)
                    if (!Regex("""overflow\s*=\s*TextOverflow\.Ellipsis""").containsMatchIn(callText)) {
                        violations +=
                            "Text call at line ${lineNumber(code, match.range.first)} sets maxLines without Ellipsis overflow"
                    }
                }
            }
        }
        return violations
    }

    private fun textCallSpans(code: String): List<IntRange> {
        val spans = mutableListOf<IntRange>()
        Regex("""(?<![A-Za-z0-9_])Text\s*\(""").findAll(code).forEach { match ->
            val openParen = match.range.last
            val end = scanBalanced(code, openParen + 1, '(', ')')
            if (end > openParen + 1 && end <= code.length && code[end - 1] == ')') {
                spans += match.range.first until end
            }
        }
        return spans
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
