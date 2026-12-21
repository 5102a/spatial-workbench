package com.spatialworkbench.agentworkbench.content

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM source contract pinning the approval outcome announcement wiring in
 * `AgentVoiceAndHubUi.kt`.
 *
 * The pure predicate has its own behavior tests, but a regression in the host wiring (for
 * example replacing the predicate guard with a bare `kind != REJECTED` comparison) would
 * otherwise stay green. This test strips comments and string/char literals, structurally locates
 * the local `publishNotice` function inside `rememberSpatialApprovalHost`, and requires the
 * `announceApprovalOutcome` call to sit inside an `if` whose condition delegates to
 * `shouldAnnounceApprovalOutcome(kind)`.
 */
class ApprovalAnnouncementWiringSourceTest {

    @Test
    fun publishNoticeInApprovalHostGatesAnnouncementBehindPredicate() {
        val source = readSource("AgentVoiceAndHubUi.kt")
        val code = codeOnly(source)
        val hostBody = functionBody(code, "fun rememberSpatialApprovalHost(")
        val declaration = Regex("""\bfun\s+publishNotice\s*\(""")
        assertEquals(
            "publishNotice must stay a single local function inside rememberSpatialApprovalHost",
            1,
            declaration.findAll(hostBody).count(),
        )
        assertEquals(
            "AgentVoiceAndHubUi.kt must keep a single publishNotice wiring point",
            1,
            declaration.findAll(code).count(),
        )
        val publishBody = functionBody(hostBody, "fun publishNotice(")
        val error = announcementWiringError(publishBody)
        assertNull(
            "publishNotice must gate announceApprovalOutcome behind shouldAnnounceApprovalOutcome(kind): $error",
            error,
        )
    }

    @Test
    fun wiringScannerRejectsBareKindComparisonAndAcceptsFormattingVariants() {
        assertNull(wiringError("""
            fun publishNotice(kind: ApprovalSheetNoticeKind) {
                noticeKind = kind
                if (shouldAnnounceApprovalOutcome(kind)) {
                    SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                }
            }
        """.trimIndent()))

        assertNull(
            "Guard must tolerate whitespace, named arguments, reordered arguments and nested comments",
            wiringError("""
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    /* outer /* } shouldAnnounceApprovalOutcome(kind) decoy */ comment */
                    if (
                        /* keep */ ((
                            shouldAnnounceApprovalOutcome(
                                kind = kind,
                            )
                        ))
                    ) {
                        SpatialAgentCoordinator
                            .announceApprovalOutcome(
                                language = latestLanguage,
                                kind = kind,
                            )
                    }
                }
            """.trimIndent()),
        )

        assertNull(
            "Brace-less single-statement guard must also be accepted",
            wiringError("""
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (shouldAnnounceApprovalOutcome(kind))
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                }
            """.trimIndent()),
        )

        val rejectedFixtures = listOf(
            "bare qualified comparison" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (kind != ApprovalSheetNoticeKind.REJECTED) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "bare unqualified comparison" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (kind != REJECTED) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "commented predicate decoy" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (/* shouldAnnounceApprovalOutcome(kind) */ kind != ApprovalSheetNoticeKind.REJECTED) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "nested block-comment predicate decoy" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (/* outer /* shouldAnnounceApprovalOutcome(kind) */ inner */ kind != ApprovalSheetNoticeKind.REJECTED) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "line-comment predicate decoy" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    // if (shouldAnnounceApprovalOutcome(kind)) {
                    if (kind != ApprovalSheetNoticeKind.REJECTED) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "compound bare comparison" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (kind != ApprovalSheetNoticeKind.REJECTED && shouldAnnounceApprovalOutcome(kind)) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "negated predicate" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (!shouldAnnounceApprovalOutcome(kind)) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "predicate on another value" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (shouldAnnounceApprovalOutcome(other)) {
                        SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
            "unconditional announcement" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    noticeKind = kind
                    SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                }
            """.trimIndent(),
            "assertion outside guarded body" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (shouldAnnounceApprovalOutcome(kind)) {
                        noticeKind = kind
                    }
                    SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                }
            """.trimIndent(),
            "missing announce call" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (shouldAnnounceApprovalOutcome(kind)) {
                        noticeKind = kind
                    }
                    // SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
                }
            """.trimIndent(),
            "wrong announce receiver" to """
                fun publishNotice(kind: ApprovalSheetNoticeKind) {
                    if (shouldAnnounceApprovalOutcome(kind)) {
                        otherCoordinator.announceApprovalOutcome(kind, latestLanguage)
                    }
                }
            """.trimIndent(),
        )
        rejectedFixtures.forEach { (label, fixture) ->
            val error = wiringError(fixture)
            assertNotNull("Rejected wiring fixture must fail validation: $label", error)
        }
        val bareError = wiringError(rejectedFixtures.first().second)
        assertNotNull(bareError)
        assertTrue(
            "Bare comparison diagnostic should name the predicate guard: $bareError",
            bareError!!.contains("shouldAnnounceApprovalOutcome"),
        )
    }

    private data class IfStatement(val condition: String, val bodyStart: Int, val bodyEnd: Int)

    private fun wiringError(snippet: String): String? {
        val code = codeOnly(snippet)
        val body = functionBody(code, "fun publishNotice(")
        return announcementWiringError(body)
    }

    private fun announcementWiringError(body: String): String? {
        val announceCalls = Regex("""\bannounceApprovalOutcome\s*\(""").findAll(body).toList()
        if (announceCalls.size != 1) {
            return "expected exactly one announceApprovalOutcome(...) call in publishNotice, found ${announceCalls.size}"
        }
        val qualifiedCalls = Regex("""\bSpatialAgentCoordinator\s*\.\s*announceApprovalOutcome\s*\(""")
            .findAll(body)
            .toList()
        if (qualifiedCalls.size != 1) {
            return "publishNotice must call SpatialAgentCoordinator.announceApprovalOutcome(...)"
        }
        val call = qualifiedCalls.single()
        val openParen = call.range.last
        val afterCall = scanBalanced(body, openParen + 1, '(', ')')
        if (afterCall <= openParen + 1 || body.getOrNull(afterCall - 1) != ')') {
            return "unbalanced announceApprovalOutcome call in publishNotice"
        }
        val args = splitTopLevelArguments(body.substring(openParen + 1, afterCall - 1))
            .map { it.filterNot(Char::isWhitespace) }
            .dropLastWhile { it.isEmpty() }
        val hasKind = args.any { it == "kind" || it == "kind=kind" }
        val hasLanguage = args.any { it == "latestLanguage" || it == "language=latestLanguage" }
        if (args.size != 2 || !hasKind || !hasLanguage) {
            return "announceApprovalOutcome must receive kind and latestLanguage, found ${args.joinToString()}"
        }

        val callOffset = call.range.first
        val enclosingIf = ifStatements(body)
            .filter { callOffset in it.bodyStart until it.bodyEnd }
            .minByOrNull { it.bodyEnd - it.bodyStart }
        if (enclosingIf == null) {
            return "announceApprovalOutcome must be guarded by an if using shouldAnnounceApprovalOutcome(kind)"
        }
        val condition = normalizeCondition(enclosingIf.condition)
        if (!GUARD_CONDITION.matches(condition)) {
            return "announcement guard must call shouldAnnounceApprovalOutcome(kind), found '${condition}'"
        }
        return null
    }

    private fun ifStatements(code: String): List<IfStatement> {
        val statements = mutableListOf<IfStatement>()
        val pattern = Regex("""\bif\s*\(""")
        var searchFrom = 0
        while (searchFrom < code.length) {
            val match = pattern.find(code, searchFrom) ?: break
            val openParen = match.range.last
            val afterCondition = scanBalanced(code, openParen + 1, '(', ')')
            if (afterCondition <= openParen + 1 || code.getOrNull(afterCondition - 1) != ')') break
            val condition = code.substring(openParen + 1, afterCondition - 1)
            var cursor = afterCondition
            while (cursor < code.length && code[cursor].isWhitespace()) cursor++
            if (cursor >= code.length) break
            val bodyStart: Int
            val bodyEnd: Int
            if (code[cursor] == '{') {
                bodyStart = cursor + 1
                val afterBrace = scanBalanced(code, cursor + 1, '{', '}')
                if (afterBrace <= cursor + 1 || code.getOrNull(afterBrace - 1) != '}') break
                bodyEnd = afterBrace - 1
            } else {
                bodyStart = cursor
                bodyEnd = statementEnd(code, cursor)
            }
            statements += IfStatement(condition, bodyStart, bodyEnd)
            searchFrom = match.range.last + 1
        }
        return statements
    }

    private fun statementEnd(code: String, start: Int): Int {
        var parens = 0
        var brackets = 0
        var braces = 0
        var i = start
        while (i < code.length) {
            when (code[i]) {
                '(' -> parens++
                ')' -> if (parens > 0) parens--
                '[' -> brackets++
                ']' -> if (brackets > 0) brackets--
                '{' -> braces++
                '}' -> {
                    if (braces == 0) return i
                    braces--
                }
                '\n', ';' -> if (parens == 0 && brackets == 0 && braces == 0) return i
            }
            i++
        }
        return code.length
    }

    private fun normalizeCondition(raw: String): String {
        var condition = raw.filterNot(Char::isWhitespace)
        while (hasSingleOuterParens(condition)) {
            condition = condition.substring(1, condition.length - 1)
        }
        return condition
    }

    private fun hasSingleOuterParens(text: String): Boolean {
        if (!text.startsWith("(") || !text.endsWith(")")) return false
        var depth = 0
        for (i in text.indices) {
            when (text[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i == text.lastIndex
                }
            }
        }
        return false
    }

    private fun splitTopLevelArguments(arguments: String): List<String> {
        if (arguments.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var parens = 0
        var brackets = 0
        var braces = 0
        for (c in arguments) {
            when (c) {
                '(' -> {
                    parens++
                    current.append(c)
                }
                ')' -> {
                    if (parens > 0) parens--
                    current.append(c)
                }
                '[' -> {
                    brackets++
                    current.append(c)
                }
                ']' -> {
                    if (brackets > 0) brackets--
                    current.append(c)
                }
                '{' -> {
                    braces++
                    current.append(c)
                }
                '}' -> {
                    if (braces > 0) braces--
                    current.append(c)
                }
                ',' -> if (parens == 0 && brackets == 0 && braces == 0) {
                    result += current.toString()
                    current.clear()
                } else {
                    current.append(c)
                }
                else -> current.append(c)
            }
        }
        if (current.isNotBlank() || result.isNotEmpty()) result += current.toString()
        return result
    }

    private fun functionBody(code: String, declaration: String): String {
        val start = code.indexOf(declaration)
        assertTrue("Missing declaration $declaration", start >= 0)
        val openParen = start + declaration.length - 1
        assertTrue("Declaration $declaration must end with '('", code.getOrNull(openParen) == '(')
        val afterParams = scanBalanced(code, openParen + 1, '(', ')')
        assertTrue("Unbalanced parameters for $declaration", afterParams > openParen + 1)
        val openBrace = code.indexOf('{', afterParams)
        assertTrue("Missing body for $declaration", openBrace > start)
        val closeBrace = scanBalanced(code, openBrace + 1, '{', '}') - 1
        assertTrue(
            "Unbalanced body for $declaration",
            closeBrace > openBrace && code.getOrNull(closeBrace) == '}',
        )
        return code.substring(start, closeBrace + 1)
    }

    /** Scans a comment/literal-free source from just after an opening delimiter to just after its pair. */
    private fun scanBalanced(code: String, startAfterOpen: Int, open: Char, close: Char): Int {
        var depth = 1
        var i = startAfterOpen
        while (i < code.length) {
            val c = code[i]
            if (c == open) {
                depth++
            } else if (c == close) {
                depth--
                if (depth == 0) return i + 1
            }
            i++
        }
        return code.length
    }

    /** Blanks comments and string/char literals while keeping offsets and newlines intact. */
    private fun codeOnly(source: String): String {
        val result = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val skipped = skipLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                for (j in i until skipped) {
                    result.append(if (source[j] == '\n') '\n' else ' ')
                }
                i = skipped
            } else {
                result.append(source[i])
                i++
            }
        }
        return result.toString()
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
            source.startsWith("\"\"\"", start) -> skipRawString(source, start)
            source[start] == '"' -> skipQuoted(source, start, '"')
            source[start] == '\'' -> skipQuoted(source, start, '\'')
            else -> null
        }
    }

    private fun skipQuoted(source: String, quoteIndex: Int, quote: Char): Int {
        var i = quoteIndex + 1
        while (i < source.length) {
            val c = source[i]
            when {
                c == '\\' && i + 1 < source.length -> i += 2
                c == quote -> return i + 1
                c == '\n' -> return i
                quote == '"' && c == '$' && i + 1 < source.length && source[i + 1] == '{' ->
                    i = scanBalancedSource(source, i + 2, '{', '}')
                else -> i++
            }
        }
        return source.length
    }

    private fun skipRawString(source: String, quoteIndex: Int): Int {
        var i = quoteIndex + 3
        while (i < source.length) {
            when {
                source[i] == '$' && i + 1 < source.length && source[i + 1] == '{' ->
                    i = scanBalancedSource(source, i + 2, '{', '}')
                source.startsWith("\"\"\"", i) -> return i + 3
                else -> i++
            }
        }
        return source.length
    }

    /** Balanced delimiter scan over raw source that still skips nested literals and comments. */
    private fun scanBalancedSource(source: String, startAfterOpen: Int, open: Char, close: Char): Int {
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

    private companion object {
        val GUARD_CONDITION = Regex("""^shouldAnnounceApprovalOutcome\((?:kind|kind=kind),?\)$""")
    }
}
