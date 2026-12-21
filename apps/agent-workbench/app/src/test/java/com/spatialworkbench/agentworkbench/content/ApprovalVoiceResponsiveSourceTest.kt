package com.spatialworkbench.agentworkbench.content

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM source contract for the BASE-01 responsive hardening of the approval sheet and the
 * voice / Agent Hub UI (R-3a).
 *
 * Compose rendering (narrow widths, font scaling, rendered ellipsis, two-line button labels) is
 * not verified here; this test pins the source-level contracts so a later edit cannot silently
 * reintroduce the forced 320dp sheet minimum, drop the responsive width branches, or hard-clip
 * approval/deny labels and single-line Hub labels without ellipsis.
 */
class ApprovalVoiceResponsiveSourceTest {

    private val approvalSheetSource: String by lazy { readSource("SpatialApprovalSheet.kt") }
    private val hubSource: String by lazy { readSource("AgentVoiceAndHubUi.kt") }

    @Test
    fun approvalSheetUsesResponsiveWidthWithoutForcedMinimum() {
        assertFalse(
            "SpatialApprovalSheet.kt must not force a 320dp minimum width",
            codeOnly(approvalSheetSource).contains("widthIn(min = 320.dp)"),
        )
        assertTrue(
            "SpatialApprovalSheet.kt must cap width with widthIn(max = 560.dp)",
            approvalSheetSource.contains(".widthIn(max = 560.dp)"),
        )
        val sheetBody = functionBody(approvalSheetSource, "fun SpatialApprovalSheet(")
        assertTrue(
            "approval sheet column must fill the bounded parent width",
            sheetBody.contains(".widthIn(max = 560.dp)") && sheetBody.contains(".fillMaxWidth()"),
        )
        assertTrue("approval sheet must use BoxWithConstraints", sheetBody.contains("BoxWithConstraints("))
        assertTrue(
            "approval sheet must classify width with SpatialResponsiveWidthV2",
            sheetBody.contains("SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)"),
        )
        assertTrue(
            "approval sheet header must branch on the width class",
            sheetBody.contains("SpatialWidthClassV2.EXPANDED") &&
                sheetBody.contains("if (stackedHeader)"),
        )
        assertFalse(
            "approval sheet must not fix its width with a hard-coded width(...) modifier",
            Regex("""\.width\(\s*\d+(?:\.\d+)?\.dp\s*\)""").containsMatchIn(codeOnly(sheetBody)),
        )
        assertTrue(
            "SpatialApprovalSheet.kt must import TextOverflow",
            approvalSheetSource.contains("import androidx.compose.ui.text.style.TextOverflow"),
        )
    }

    @Test
    fun approvalSheetButtonsAllowTwoLinesAndKeepDecisionSemantics() {
        val buttonBody = functionBody(approvalSheetSource, "fun ApprovalSheetButton(")
        assertTrue("approval button label must allow two lines", buttonBody.contains("maxLines = 2"))
        assertTrue(
            "approval button label must ellipsize",
            buttonBody.contains("overflow = TextOverflow.Ellipsis"),
        )
        assertFalse(
            "approval button label must not be hard-clipped to one line",
            codeOnly(buttonBody).contains("maxLines = 1"),
        )
        assertFalse(
            "approval button must not fix its height",
            Regex("""\.height\(\s*[^)]*\)""").containsMatchIn(codeOnly(buttonBody)),
        )
        val sheetBody = functionBody(approvalSheetSource, "fun SpatialApprovalSheet(")
        val firstButton = sheetBody.indexOf("ApprovalSheetButton(")
        val lastButton = sheetBody.lastIndexOf("ApprovalSheetButton(")
        assertTrue("approval sheet must keep both decision buttons", firstButton >= 0 && lastButton > firstButton)
        val buttonRowStart = sheetBody.lastIndexOf("Row(", firstButton)
        assertTrue("approval buttons must live in a Row", buttonRowStart >= 0)
        val buttonRowOpen = nextCodeChar(sheetBody, buttonRowStart + 3, '{')
        assertTrue("approval button Row must have a lambda body", buttonRowOpen > buttonRowStart)
        val buttonRowEnd = scanBalanced(sheetBody, buttonRowOpen + 1, '{', '}')
        val buttonRow = sheetBody.substring(buttonRowStart, buttonRowEnd)
        assertEquals(
            "approve and deny buttons must keep equal weight(1f)",
            2,
            Regex("""modifier = Modifier\.weight\(1f\)""").findAll(buttonRow).count(),
        )
        listOf(
            "text = ApprovalSheetSpec.approveButtonLabel(item, language)",
            "text = copy.deny",
            "onClick = onApprove",
            "onClick = onDeny",
            "enabled = item.approveEnabled",
        ).forEach { marker ->
            assertTrue("approval button row must keep $marker", buttonRow.contains(marker))
        }
        assertTrue(
            "approval guard timing must stay unchanged",
            approvalSheetSource.contains("const val APPROVE_GUARD_MS: Long = 800L"),
        )
        assertTrue(
            "voice approval refusal boundary must stay in place",
            approvalSheetSource.contains("VOICE_APPROVAL_FORBIDDEN"),
        )
    }

    @Test
    fun approvalSheetTextsEllipsizeAndHeaderStacksOnNarrowWidths() {
        assertAllMaxLinesTextCallsEllipsize(approvalSheetSource, "SpatialApprovalSheet.kt", minimumSites = 10)
        val titleBody = functionBody(approvalSheetSource, "fun ApprovalSheetHeaderTitle(")
        assertTrue(titleBody.contains("maxLines = 2"))
        assertTrue(titleBody.contains("overflow = TextOverflow.Ellipsis"))
        val queueBody = functionBody(approvalSheetSource, "fun ApprovalSheetHeaderQueue(")
        assertTrue(queueBody.contains("maxLines = 1"))
        assertTrue(queueBody.contains("overflow = TextOverflow.Ellipsis"))
        val sheetBody = functionBody(approvalSheetSource, "fun SpatialApprovalSheet(")
        assertTrue(
            "stacked and expanded headers must both render title and queue",
            Regex("""ApprovalSheetHeaderTitle\(""").findAll(sheetBody).count() >= 2 &&
                Regex("""ApprovalSheetHeaderQueue\(""").findAll(sheetBody).count() >= 2,
        )
        val noticeBody = functionBody(approvalSheetSource, "fun SpatialApprovalHost(")
        assertTrue(
            "approval notice must wrap up to three lines with ellipsis",
            noticeBody.contains("maxLines = 3") && noticeBody.contains("overflow = TextOverflow.Ellipsis"),
        )
    }

    @Test
    fun agentHubStateTagAndVoicePillEllipsize() {
        val stateTagBody = functionBody(hubSource, "fun AgentHubStateTag(")
        assertTrue(stateTagBody.contains("maxLines = 1"))
        assertTrue(stateTagBody.contains("overflow = TextOverflow.Ellipsis"))
        val pillBody = functionBody(hubSource, "fun SpatialVoiceHeaderPill(")
        assertFalse(
            "voice header pill must not keep the forced 128dp minimum",
            codeOnly(pillBody).contains("widthIn(min = 128.dp)"),
        )
        assertTrue(
            "voice header pill must shrink and cap at 240dp",
            pillBody.contains(".widthIn(min = 96.dp, max = 240.dp)"),
        )
        val pillLabel = textCallContaining(pillBody, "text = label,")
        assertTrue(pillLabel.contains("maxLines = 1"))
        assertTrue(pillLabel.contains("overflow = TextOverflow.Ellipsis"))
    }

    @Test
    fun hubConversationHeaderAndRemoteAgentCardsEllipsize() {
        val headerMetaCall = textCallContaining(hubSource, "text = headerMeta,")
        assertTrue(
            "conversation header meta must take remaining row width without a fixed width",
            headerMetaCall.contains("Modifier.weight(1f, fill = false)"),
        )
        assertTrue(headerMetaCall.contains("maxLines = 1"))
        assertTrue(headerMetaCall.contains("overflow = TextOverflow.Ellipsis"))
        val statusLineCall = textCallContaining(hubSource, "text = statusLine,")
        assertTrue(statusLineCall.contains("maxLines = 2"))
        assertTrue(statusLineCall.contains("overflow = TextOverflow.Ellipsis"))

        val sectionBody = functionBody(hubSource, "fun AgentAndA2aSettingsSection(")
        val nameCall = textCallContaining(sectionBody, "text = \"\${ra.peerName}:\${ra.agentId} (\${ra.name})\",")
        assertTrue(nameCall.contains("maxLines = 1"))
        assertTrue(nameCall.contains("overflow = TextOverflow.Ellipsis"))
        val skillsCall = textCallContaining(sectionBody, "text = \"\${ra.adapter} · \${ra.skills.joinToString(\", \")}\",")
        assertTrue(skillsCall.contains("maxLines = 1"))
        assertTrue(skillsCall.contains("overflow = TextOverflow.Ellipsis"))
        val descriptionCall = textCallContaining(sectionBody, "text = agentDescription,")
        assertTrue(descriptionCall.contains("maxLines = 2"))
        assertTrue(descriptionCall.contains("overflow = TextOverflow.Ellipsis"))
        assertTrue(
            "remote agent card must keep the single-line SpatialStatusTag",
            sectionBody.contains("SpatialStatusTag("),
        )
    }

    @Test
    fun hubConfigRowsAndA2aHeaderBranchOnCompactWidth() {
        val sectionBody = functionBody(hubSource, "fun AgentAndA2aSettingsSection(")
        assertTrue(
            "Hub settings section must classify width at least four times",
            Regex("""SpatialResponsiveWidthV2\.fromWidthDp\(maxWidth\.value\)""").findAll(sectionBody).count() >= 4,
        )
        assertTrue(
            "Hub settings section must use BoxWithConstraints for each responsive row",
            Regex("""BoxWithConstraints\(""").findAll(sectionBody).count() >= 4,
        )
        listOf(
            "val compactLlmFields = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT",
            "val compactReasoningRow = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT",
            "val compactA2aHeader = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT",
        ).forEach { marker ->
            assertTrue("Hub settings section must keep $marker", sectionBody.contains(marker))
        }
        listOf(
            "LlmBaseUrlField(",
            "LlmModelField(",
            "LlmApiKeyField(",
            "LlmSaveApiButton(",
            "LlmTestConnectionButton(",
            "A2aHostStatusLine(",
            "A2aHostActionButtons(",
        ).forEach { marker ->
            assertTrue("Hub settings section must keep $marker", sectionBody.contains(marker))
        }

        val reasoningIf = ifElseBlocks(sectionBody, "if (compactReasoningRow)")
        assertTrue(reasoningIf.first.contains("Column("))
        assertTrue(reasoningIf.first.contains("SpatialSegmentedControl("))
        assertTrue(reasoningIf.first.contains("\"思考强度\""))
        assertTrue(reasoningIf.second.contains("Row("))
        assertTrue(reasoningIf.second.contains("SpatialSegmentedControl("))
        assertTrue(reasoningIf.second.contains("\"Reasoning Effort\""))

        val a2aIf = ifElseBlocks(sectionBody, "if (compactA2aHeader)")
        assertTrue(a2aIf.first.contains("Column("))
        assertTrue(a2aIf.first.contains("A2aHostStatusLine("))
        assertTrue(a2aIf.first.contains("A2aHostActionButtons("))
        assertTrue(a2aIf.second.contains("Row("))
        assertTrue(a2aIf.second.contains("Modifier.weight(1f)"))
        assertTrue(a2aIf.second.contains("A2aHostActionButtons("))

        val apiKeyIf = ifElseBlocks(sectionBody, "if (compactLlmFields)", sectionBody.lastIndexOf("if (compactLlmFields)"))
        assertTrue(apiKeyIf.first.contains("Column("))
        assertTrue(apiKeyIf.first.contains("LlmApiKeyField("))
        assertTrue(apiKeyIf.first.contains("LlmSaveApiButton("))
        assertTrue(apiKeyIf.second.contains("Row("))
        assertTrue(apiKeyIf.second.contains("Modifier.weight(1f)"))

        val statusLineBody = functionBody(hubSource, "fun A2aHostStatusLine(")
        assertTrue(statusLineBody.contains("Modifier.weight(1f)"))
        assertTrue(statusLineBody.contains("maxLines = maxLines"))
        assertTrue(statusLineBody.contains("overflow = TextOverflow.Ellipsis"))
        val actionButtonsBody = functionBody(hubSource, "fun A2aHostActionButtons(")
        listOf("发现远端 Agent", "Discover Peers", "重启节点", "Restart Node").forEach { label ->
            assertTrue("A2A header buttons must keep label $label", actionButtonsBody.contains(label))
        }
        assertFalse(
            "Hub settings must not wrap scrollable controls in another horizontal scroller",
            codeOnly(hubSource).contains("horizontalScroll("),
        )
    }

    @Test
    fun everyHubTextWithMaxLinesEllipsizes() {
        assertTrue(
            "AgentVoiceAndHubUi.kt must import TextOverflow",
            hubSource.contains("import androidx.compose.ui.text.style.TextOverflow"),
        )
        assertAllMaxLinesTextCallsEllipsize(hubSource, "AgentVoiceAndHubUi.kt", minimumSites = 8)
        assertTrue(
            "AgentVoiceAndHubUi.kt must keep at least five single-line ellipsized Text calls",
            textCalls(hubSource).count { (_, call) -> codeOnly(call).contains("maxLines = 1") } >= 5,
        )
    }

    @Test
    fun sourceScannerDetectsMissingEllipsisAndNestedBraces() {
        val missing = "Text(\n    text = label,\n    maxLines = 1,\n)"
        assertEquals(1, textCalls(missing).count { (_, call) -> codeOnly(call).contains("maxLines = 1") })
        assertEquals(
            1,
            textCalls(missing).count { (_, call) ->
                codeOnly(call).contains("maxLines = 1") &&
                    !codeOnly(call).contains("overflow = TextOverflow.Ellipsis")
            },
        )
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
            textCalls("A2aHostStatusLine(maxLines = 1)").size,
        )
        val synthetic = "fun demo() {\n    // } comment\n    if (x) { Text(\"}\") }\n}"
        assertEquals(synthetic, functionBody(synthetic, "fun demo("))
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

    /** Returns the `{...}` body of the `if (marker) { ... } else { ... }` statement. */
    private fun ifElseBlocks(source: String, marker: String, fromIndex: Int = 0): Pair<String, String> {
        val markerIndex = source.indexOf(marker, fromIndex)
        assertTrue("Missing marker $marker", markerIndex >= 0)
        val openIf = nextCodeChar(source, markerIndex + marker.length, '{')
        assertTrue("Missing if body for $marker", openIf > markerIndex)
        val closeIf = scanBalanced(source, openIf + 1, '{', '}') - 1
        assertTrue("Unbalanced if body for $marker", closeIf > openIf && source[closeIf] == '}')
        val elseIndex = source.indexOf("else", closeIf + 1)
        assertTrue("Missing else branch for $marker", elseIndex > closeIf)
        val openElse = nextCodeChar(source, elseIndex + 4, '{')
        assertTrue("Missing else body for $marker", openElse > elseIndex)
        val closeElse = scanBalanced(source, openElse + 1, '{', '}') - 1
        assertTrue("Unbalanced else body for $marker", closeElse > openElse && source[closeElse] == '}')
        return source.substring(openIf + 1, closeIf) to source.substring(openElse + 1, closeElse)
    }
}
