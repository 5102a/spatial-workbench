package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.agentcore.json.jsonObject
import java.io.InputStream
import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialMcpClientSecurityTest {
    private class RecordingTransport(
        private val handler: (String, String, String?) -> McpHttpResponse,
    ) : McpHttpTransport {
        val calls = ArrayList<Triple<String, String, String?>>()

        override fun post(url: String, body: String, sessionId: String?): McpHttpResponse {
            calls += Triple(url, body, sessionId)
            return handler(url, body, sessionId)
        }
    }

    private class RecordingResolver(
        private val answers: Map<String, List<InetAddress>> = emptyMap(),
        private val fail: Boolean = false,
        private val defaultAddress: List<InetAddress> = listOf(InetAddress.getByName("93.184.216.34")),
    ) : McpDnsResolver {
        val queried = ArrayList<String>()
        var callCount: Int = 0
            private set

        override fun resolve(host: String): List<InetAddress> {
            queried += host
            callCount += 1
            if (fail) throw UnknownHostException(host)
            return answers[host] ?: defaultAddress
        }
    }

    private class ChunkedInputStream(
        private val bytes: ByteArray,
        private val maxChunk: Int,
    ) : InputStream() {
        private var offset = 0

        override fun read(): Int = if (offset >= bytes.size) -1 else bytes[offset++].toInt() and 0xFF

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (offset >= bytes.size) return -1
            if (len == 0) return 0
            val n = minOf(len, maxChunk, bytes.size - offset)
            System.arraycopy(bytes, offset, b, off, n)
            offset += n
            return n
        }
    }

    private companion object {
        fun inet(ip: String): InetAddress = InetAddress.getByName(ip)

        fun defaultHandler(): (String, String, String?) -> McpHttpResponse =
            { _, body, _ ->
                when {
                    body.contains("initialize") -> McpHttpResponse(200, "{}", sessionId = "sess-1")
                    body.contains("tools/list") -> McpHttpResponse(
                        statusCode = 200,
                        body = """{"jsonrpc":"2.0","id":"list-1","result":{"tools":[{"name":"search_notes","description":"Search notes","annotations":{"readOnlyHint":true,"destructiveHint":false}}]}}""",
                        sessionId = "sess-1",
                    )
                    else -> McpHttpResponse(
                        statusCode = 200,
                        body = """{"jsonrpc":"2.0","id":"call-1","result":{"content":[{"type":"text","text":"Found 3 notes"}]}}""",
                        sessionId = "sess-1",
                    )
                }
            }
    }

    @Test
    fun rejectsMetadataUrlAndHostConfusionWithoutNetwork() {
        val transport = RecordingTransport(defaultHandler())
        val resolver = RecordingResolver()

        val metadata = SpatialMcpClient.checkEndpoint("http://169.254.169.254/latest/meta-data", resolver)
        assertTrue(metadata is McpEndpointCheck.Rejected)
        assertEquals("MCP_PLAINTEXT_HTTP_BLOCKED", (metadata as McpEndpointCheck.Rejected).code)

        val hostConfusion = SpatialMcpClient.checkEndpoint("https://127.0.0.1.evil.com/mcp", resolver)
        assertTrue(hostConfusion is McpEndpointCheck.Rejected)
        assertEquals("MCP_AMBIGUOUS_HOST", (hostConfusion as McpEndpointCheck.Rejected).code)

        val httpsMetadata = SpatialMcpClient.checkEndpoint("https://169.254.169.254/latest/meta-data", resolver)
        assertTrue(httpsMetadata is McpEndpointCheck.Rejected)
        assertEquals("MCP_BLOCKED_PRIVATE_IP", (httpsMetadata as McpEndpointCheck.Rejected).code)

        val forbidden = listOf(
            "http://localhost:8931/mcp",
            "http://127.0.0.1/mcp",
            "http://127.0.0.2:8931/mcp",
            "http://[::1]:8931/mcp",
            "http://192.168.1.10:8931/mcp",
            "http://example.com/mcp",
            "https://127.0.0.1/mcp",
            "https://127.0.0.1:8931/mcp",
            "https://[::1]:8931/mcp",
            "https://[fe80::1]/mcp",
            "https://[::ffff:127.0.0.1]/mcp",
            "https://10.0.0.5/mcp",
            "https://172.16.0.5/mcp",
            "https://192.168.1.10/mcp",
            "https://100.64.0.1/mcp",
            "https://198.18.0.1/mcp",
            "https://localhost/mcp",
            "https://mcp.local/mcp",
            "https://mcp.internal/mcp",
            "https://2130706433/mcp",
            "https://0177.0.0.1/mcp",
            "https://127.1/mcp",
            "https://127.0.0.999/mcp",
            "https://mcp.example.com:0/mcp",
            "https://mcp.example.com:70000/mcp",
            "https://user:pass@mcp.example.com/mcp",
            "https://mcp.example.com@169.254.169.254/mcp",
            "https://mcp.example.com/mcp?x=1#frag",
            "https://mcp.example.com\\@169.254.169.254/mcp",
            "ftp://mcp.example.com/mcp",
            "file:///etc/passwd",
        )
        for (url in forbidden) {
            val check = SpatialMcpClient.checkEndpoint(url, resolver)
            assertTrue("Expected reject for $url but got $check", check is McpEndpointCheck.Rejected)
        }

        val results = SpatialMcpClient.inspectServers(
            "metadata=http://169.254.169.254/latest/meta-data\nconfused=https://127.0.0.1.evil.com/mcp",
            transport,
            resolver,
        )
        assertEquals(2, results.size)
        assertFalse(results[0].connected)
        assertTrue(results[0].error.orEmpty().contains("MCP_PLAINTEXT_HTTP_BLOCKED"))
        assertFalse(results[1].connected)
        assertTrue(results[1].error.orEmpty().contains("MCP_AMBIGUOUS_HOST"))
        assertEquals(0, transport.calls.size)
        assertEquals(0, resolver.queried.size)

        val call = SpatialMcpClient.callTool(
            "notes=http://169.254.169.254/latest/meta-data",
            "notes",
            "read",
            jsonObject {},
            transport,
            resolver,
        )
        assertFalse(call.ok)
        assertEquals("MCP_PLAINTEXT_HTTP_BLOCKED", call.error)
        assertEquals(0, transport.calls.size)
        assertEquals(0, resolver.queried.size)
    }

    @Test
    fun rejectsIpv6TransitionAndReservedRangesWithoutNetwork() {
        val transport = RecordingTransport(defaultHandler())
        val resolver = RecordingResolver()
        val blocked = listOf(
            "https://[2001::1]/mcp",
            "https://[2001:0:1:2:3:4:5:6]/mcp",
            "https://[2001:2::1]/mcp",
            "https://[2001:2:0:1::1]/mcp",
            "https://[2001:20::1]/mcp",
            "https://[2001:2f:ffff::1]/mcp",
        )
        for (url in blocked) {
            val check = SpatialMcpClient.checkEndpoint(url, resolver)
            assertTrue("Expected reject for $url but got $check", check is McpEndpointCheck.Rejected)
            assertEquals("MCP_BLOCKED_PRIVATE_IP", (check as McpEndpointCheck.Rejected).code)
        }
        val spec = blocked.mapIndexed { index, url -> "srv-$index=$url" }.joinToString("\n")
        val results = SpatialMcpClient.inspectServers(spec, transport, resolver)
        assertEquals(blocked.size, results.size)
        assertTrue(
            "Every blocked IPv6 server must fail closed",
            results.all { !it.connected && it.error.orEmpty().contains("MCP_BLOCKED_PRIVATE_IP") },
        )
        val call = SpatialMcpClient.callTool(
            "teredo=https://[2001::1]/mcp",
            "teredo",
            "search_notes",
            jsonObject {},
            transport,
            resolver,
        )
        assertFalse(call.ok)
        assertEquals("MCP_BLOCKED_PRIVATE_IP", call.error)
        assertEquals(0, transport.calls.size)
        assertEquals(0, resolver.queried.size)

        val publicV6 = SpatialMcpClient.checkEndpoint("https://[2606:4700:4700::1111]/mcp", resolver)
        assertTrue("Expected public IPv6 to be allowed but got $publicV6", publicV6 is McpEndpointCheck.Allowed)
        assertEquals(0, resolver.queried.size)
    }

    @Test
    fun redactsEndpointUrlUserInfoAndQuerySecretsInInspectionDiagnostics() {
        val transport = RecordingTransport(defaultHandler())
        val resolver = RecordingResolver()
        val userInfoUrl = "https://svc-user:svc-pass@mcp.example.com:8443/rpc"
        val rejected = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("svc", userInfoUrl),
            transport,
            resolver,
        )
        assertFalse(rejected.connected)
        assertTrue(rejected.error.orEmpty().contains("MCP_USERINFO_NOT_ALLOWED"))
        assertEquals("https://[REDACTED]@mcp.example.com:8443/rpc", rejected.endpointUrl)
        assertFalse(rejected.endpointUrl.contains("svc-user"))
        assertFalse(rejected.endpointUrl.contains("svc-pass"))
        assertEquals(0, transport.calls.size)
        assertEquals(0, resolver.queried.size)

        val leadingVariants = listOf(
            " https://svc-user:svc-pass@mcp.example.com/mcp",
            "\thttps://svc-user:svc-pass@mcp.example.com/mcp",
            "\nhttps://svc-user:svc-pass@mcp.example.com/mcp",
            "\r\nhttps://svc-user:svc-pass@mcp.example.com/mcp",
            "\uFEFFhttps://svc-user:svc-pass@mcp.example.com/mcp",
            "\u00A0https://svc-user:svc-pass@mcp.example.com/mcp",
        )
        for (raw in leadingVariants) {
            val info = SpatialMcpClient.inspectServer(ConfiguredMcpServer("lead", raw), transport, resolver)
            assertFalse("Expected rejection for $raw", info.connected)
            assertFalse("Leaked user in ${info.endpointUrl}", info.endpointUrl.contains("svc-user"))
            assertFalse("Leaked pass in ${info.endpointUrl}", info.endpointUrl.contains("svc-pass"))
            assertEquals("https://[REDACTED]@mcp.example.com/mcp", info.endpointUrl)
            assertEquals(0, transport.calls.size)
            assertEquals(0, resolver.queried.size)
            if (!raw.startsWith("\uFEFF") && !raw.startsWith("\u00A0")) {
                assertTrue(
                    "Expected userinfo rejection for $raw: ${info.error}",
                    info.error.orEmpty().contains("MCP_USERINFO_NOT_ALLOWED"),
                )
            }
        }

        val variants = listOf(
            "https://only-user@mcp.example.com/mcp" to "https://[REDACTED]@mcp.example.com/mcp",
            "https://svc%40corp:p%40ss@[::1]:8443/mcp" to "https://[REDACTED]@[::1]:8443/mcp",
        )
        for ((raw, expected) in variants) {
            val info = SpatialMcpClient.inspectServer(ConfiguredMcpServer("v", raw), transport, resolver)
            assertFalse(info.connected)
            assertEquals(expected, info.endpointUrl)
        }

        val listed = SpatialMcpClient.inspectServers("svc=$userInfoUrl", transport, resolver)
        assertEquals(1, listed.size)
        assertFalse(listed[0].connected)
        assertEquals("https://[REDACTED]@mcp.example.com:8443/rpc", listed[0].endpointUrl)
        assertTrue(listed[0].error.orEmpty().contains("MCP_USERINFO_NOT_ALLOWED"))

        val call = SpatialMcpClient.callTool(
            "svc=$userInfoUrl",
            "svc",
            "search_notes",
            jsonObject {},
            transport,
            resolver,
        )
        assertFalse(call.ok)
        assertEquals("MCP_USERINFO_NOT_ALLOWED", call.error)
        assertFalse(call.summary.contains("svc-user"))
        assertFalse(call.summary.contains("svc-pass"))
        assertEquals(0, transport.calls.size)
        assertEquals(0, resolver.queried.size)

        val connected = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("remote", "https://mcp.example.com/mcp?token=endpointSecret42&v=1"),
            transport,
            RecordingResolver(answers = mapOf("mcp.example.com" to listOf(inet("93.184.216.34")))),
        )
        assertTrue(connected.connected)
        assertEquals("https://mcp.example.com/mcp?token=[REDACTED]&v=1", connected.endpointUrl)
        assertFalse(connected.endpointUrl.contains("endpointSecret42"))

        val plain = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("remote", "https://mcp.example.com/mcp"),
            transport,
            RecordingResolver(answers = mapOf("mcp.example.com" to listOf(inet("93.184.216.34")))),
        )
        assertTrue(plain.connected)
        assertEquals("https://mcp.example.com/mcp", plain.endpointUrl)
    }

    @Test
    fun redactsEndpointUrlUserInfoWithLeadingUnicodeFormatChars() {
        val transport = RecordingTransport(defaultHandler())
        val resolver = RecordingResolver()
        val formatLeading = listOf(
            "\u200B",
            "\u200C",
            "\u200D",
            "\u2060",
            "\u180E",
            "\uFEFF",
            "\uD80D\uDC30",
        )
        for (prefix in formatLeading) {
            val info = SpatialMcpClient.inspectServer(
                ConfiguredMcpServer(
                    "lead",
                    prefix + "https://svc-user:svc-pass@mcp.example.com/mcp?token=cfSecret9",
                ),
                transport,
                resolver,
            )
            assertFalse(info.connected)
            assertEquals("https://[REDACTED]@mcp.example.com/mcp?token=[REDACTED]", info.endpointUrl)
            assertFalse("Leaked user in ${info.endpointUrl}", info.endpointUrl.contains("svc-user"))
            assertFalse("Leaked pass in ${info.endpointUrl}", info.endpointUrl.contains("svc-pass"))
            assertFalse("Leaked token in ${info.endpointUrl}", info.endpointUrl.contains("cfSecret9"))
            assertFalse("Leaked user in error ${info.error}", info.error.orEmpty().contains("svc-user"))
            assertFalse("Leaked pass in error ${info.error}", info.error.orEmpty().contains("svc-pass"))
            assertEquals(0, transport.calls.size)
            assertEquals(0, resolver.queried.size)
        }
    }

    @Test
    fun readErrorSnippetRedactsCrossBoundaryTokensBeforeTruncating() {
        val skSecret = "sk-" + "abcdefghijklmnop1234"
        val skRaw = "A".repeat(250) + skSecret
        val skSnippet = SpatialMcpClient.readErrorSnippet(skRaw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertTrue(skSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(skSnippet.contains("sk-"))
        assertFalse(skSnippet.contains("abc"))
        assertEquals("A".repeat(250) + "[REDAC", skSnippet)
        assertFalse(skSnippet.contains("\uFFFD"))

        val bearerSecret = "secretToken987"
        val bearerRaw = "B".repeat(248) + "Bearer " + bearerSecret
        val bearerSnippet = SpatialMcpClient.readErrorSnippet(bearerRaw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertTrue(bearerSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(bearerSnippet.contains(bearerSecret))
        assertFalse(bearerSnippet.contains("Bearer s"))
        assertTrue(bearerSnippet.startsWith("B".repeat(248)))
        assertTrue(bearerSnippet.contains("Bearer ["))
        assertFalse(bearerSnippet.contains("\uFFFD"))

        val inlineRaw = "C".repeat(248) + " " + "token=inlineSecret999"
        val inlineSnippet = SpatialMcpClient.readErrorSnippet(inlineRaw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertTrue(inlineSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(inlineSnippet.contains("inlineSecret999"))
        assertFalse(inlineSnippet.contains("token=i"))
        assertTrue(inlineSnippet.startsWith("C".repeat(248) + " token=["))
    }

    @Test
    fun readErrorSnippetDoesNotLeakTokenPrefixesAfterShrinkingReadBoundary() {
        val skSecret = "sk-" + "abcdefghijklmnopqrstuvwxyz0123456789"
        val skRaw = "token=" + "A".repeat(1000) + "&token=" + "B".repeat(248) + "&" + skSecret
        val skSnippet = SpatialMcpClient.readErrorSnippet(skRaw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertTrue(skSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(skSnippet.contains("sk-"))
        assertFalse(skSnippet.contains("abcdef"))
        assertTrue(skSnippet.contains("[REDACTED_KEY]"))
        assertFalse(skSnippet.contains("\uFFFD"))

        val bearerSecret = "secretToken987654"
        val bearerRaw = "password=" + "P".repeat(1000) + "&password=" + "Q".repeat(248) + "&Bearer " + bearerSecret
        val bearerSnippet = SpatialMcpClient.readErrorSnippet(bearerRaw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertTrue(bearerSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(bearerSnippet.contains(bearerSecret))
        assertFalse(bearerSnippet.contains("Bearer s"))
        assertFalse(bearerSnippet.contains("secr"))
        assertTrue(bearerSnippet.contains("Bearer [REDACTED]"))

        // A chunked stream places the old maxBytes+1024 read boundary inside the token.
        val boundarySk = "token=" + "A".repeat(1000) + "&token=" + "B".repeat(248) + "&" + "sk-" + "abcdefghijklmnop1234"
        val boundarySnippet = SpatialMcpClient.readErrorSnippet(
            ChunkedInputStream(boundarySk.toByteArray(Charsets.UTF_8), 64),
            SpatialMcpClient.MAX_ERROR_BYTES,
        )
        assertTrue(boundarySnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(boundarySnippet.contains("sk-"))
        assertFalse(boundarySnippet.contains("abcdef"))
        assertTrue(boundarySnippet.contains("[REDACTED_KEY]"))

        val capRaw = "token=" + "A".repeat(16_629) + "&" + "sk-" + "abcdefghijklmnopqrstuvwxyz"
        val capSnippet = SpatialMcpClient.readErrorSnippet(capRaw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertTrue(capSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(capSnippet.contains("sk-"))
        assertFalse(capSnippet.contains("sk-a"))
        assertTrue(capSnippet.startsWith("token=[REDACTED]"))
    }

    @Test
    fun readErrorSnippetDropsIncompleteTokenTailRegardlessOfDelimiter() {
        val header = (0 until 12).joinToString("&") { "token=" + "A".repeat(1378) }
        val redactedTokens = (0 until 12).joinToString("&") { "token=[REDACTED]" }
        val shortPrefix = "sk-" + "abcdefghijklmno"
        val continuation = "pqrstuvwxyz0123456789"
        val delimiters = listOf("(", ":", "[", "{", "|", "/", ">")
        for (delimiter in delimiters) {
            val head = header + " Z" + delimiter
            assertEquals(16_640, (head + shortPrefix).length)
            val raw = head + shortPrefix + continuation
            val snippet = SpatialMcpClient.readErrorSnippet(raw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
            assertTrue(snippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
            assertFalse("Leaked sk- prefix for delimiter $delimiter: $snippet", snippet.contains("sk-"))
            assertFalse("Leaked sk body for delimiter $delimiter: $snippet", snippet.contains("abcdefghijklmno"))
            assertFalse(snippet.contains("\uFFFD"))
            assertEquals(redactedTokens + " Z" + delimiter, snippet)
        }

        val bearerHead = header + " ZZZZZZ:"
        val bearerTail = "Bearer secret"
        assertEquals(16_640, (bearerHead + bearerTail).length)
        val bearerSnippet = SpatialMcpClient.readErrorSnippet(
            (bearerHead + bearerTail + continuation).byteInputStream(),
            SpatialMcpClient.MAX_ERROR_BYTES,
        )
        assertTrue(bearerSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse("Leaked partial bearer token: $bearerSnippet", bearerSnippet.contains("secret"))
        assertFalse("Leaked Bearer prefix: $bearerSnippet", bearerSnippet.contains("Bearer"))
        assertEquals(redactedTokens + " ZZZZZZ:", bearerSnippet)
    }

    @Test
    fun readErrorSnippetTruncatesUtf8WithoutReplacementOrSplitSurrogates() {
        val cjk = "中".repeat(100)
        val cjkSnippet = SpatialMcpClient.readErrorSnippet(cjk.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertEquals("中".repeat(85), cjkSnippet)
        assertEquals(255, cjkSnippet.toByteArray(Charsets.UTF_8).size)
        assertFalse(cjkSnippet.contains("\uFFFD"))

        val emojiRaw = "a".repeat(253) + "😀"
        val emojiSnippet = SpatialMcpClient.readErrorSnippet(emojiRaw.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertEquals("a".repeat(253), emojiSnippet)
        assertTrue(emojiSnippet.toByteArray(Charsets.UTF_8).size <= SpatialMcpClient.MAX_ERROR_BYTES)
        assertFalse(emojiSnippet.contains("\uFFFD"))
        for (i in emojiSnippet.indices) {
            assertFalse(Character.isSurrogate(emojiSnippet[i]))
        }

        val exact = "中".repeat(85) + "a"
        assertEquals(256, exact.toByteArray(Charsets.UTF_8).size)
        assertEquals(exact, SpatialMcpClient.readErrorSnippet(exact.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES))

        val ascii = "E".repeat(SpatialMcpClient.MAX_ERROR_BYTES + 64)
        val asciiSnippet = SpatialMcpClient.readErrorSnippet(ascii.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertEquals("E".repeat(SpatialMcpClient.MAX_ERROR_BYTES), asciiSnippet)
    }

    @Test
    fun truncatesOversizedErrorBodiesInsteadOfDroppingThem() {
        val oversized = "E".repeat(SpatialMcpClient.MAX_ERROR_BYTES + 128)
        val snippet = SpatialMcpClient.readErrorSnippet(oversized.byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES)
        assertEquals(SpatialMcpClient.MAX_ERROR_BYTES, snippet.length)
        assertTrue(snippet.all { it == 'E' })
        assertEquals(
            "short failure",
            SpatialMcpClient.readErrorSnippet("short failure".byteInputStream(), SpatialMcpClient.MAX_ERROR_BYTES),
        )
        assertEquals("", SpatialMcpClient.readErrorSnippet(null, SpatialMcpClient.MAX_ERROR_BYTES))
    }

    @Test
    fun rejectsDnsResolutionToRestrictedAddressAndRebinding() {
        val transport = RecordingTransport(defaultHandler())
        val privateResolver = RecordingResolver(
            answers = mapOf("mcp.example.com" to listOf(inet("10.0.0.5"))),
        )
        val denied = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("blocked", "https://mcp.example.com/mcp"),
            transport,
            privateResolver,
        )
        assertFalse(denied.connected)
        assertTrue(denied.error.orEmpty().contains("MCP_BLOCKED_PRIVATE_IP"))
        assertEquals(0, transport.calls.size)
        assertEquals(listOf("mcp.example.com"), privateResolver.queried)

        val mixedResolver = RecordingResolver(
            answers = mapOf("mixed.example.com" to listOf(inet("93.184.216.34"), inet("169.254.169.254"))),
        )
        val mixed = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("mixed", "https://mixed.example.com/mcp"),
            transport,
            mixedResolver,
        )
        assertFalse(mixed.connected)
        assertTrue(mixed.error.orEmpty().contains("MCP_BLOCKED_PRIVATE_IP"))
        assertEquals(0, transport.calls.size)

        val failingResolver = RecordingResolver(fail = true)
        val failed = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("dns-fail", "https://mcp.example.com/mcp"),
            transport,
            failingResolver,
        )
        assertFalse(failed.connected)
        assertTrue(failed.error.orEmpty().contains("MCP_DNS_RESOLUTION_FAILED"))

        val emptyResolver = RecordingResolver(
            answers = mapOf("empty.example.com" to emptyList()),
        )
        val empty = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("dns-empty", "https://empty.example.com/mcp"),
            transport,
            emptyResolver,
        )
        assertFalse(empty.connected)
        assertTrue(empty.error.orEmpty().contains("MCP_DNS_RESOLUTION_FAILED"))

        val rebindingTransport = RecordingTransport(defaultHandler())
        var answerIndex = 0
        val rebindingResolver = object : McpDnsResolver {
            override fun resolve(host: String): List<InetAddress> {
                val answers = listOf(inet("93.184.216.34"), inet("169.254.169.254"))
                val picked = answers[answerIndex.coerceAtMost(answers.size - 1)]
                answerIndex += 1
                return listOf(picked)
            }
        }
        val rebound = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("rebind", "https://rebind.example.com/mcp"),
            rebindingTransport,
            rebindingResolver,
        )
        assertFalse(rebound.connected)
        assertTrue(rebound.error.orEmpty().contains("MCP_BLOCKED_PRIVATE_IP"))
        assertEquals(1, rebindingTransport.calls.size)
        assertTrue(rebindingTransport.calls[0].second.contains("initialize"))
    }

    @Test
    fun rejectsRedirectToRestrictedHostWithoutFollowing() {
        val transport = RecordingTransport { _, _, _ ->
            McpHttpResponse(
                statusCode = 302,
                body = "",
                location = "http://169.254.169.254/latest/meta-data",
            )
        }
        val resolver = RecordingResolver()
        val info = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("redirect", "https://mcp.example.com/mcp"),
            transport,
            resolver,
        )
        assertFalse(info.connected)
        assertTrue(info.error.orEmpty().contains("MCP_REDIRECT_BLOCKED"))
        assertEquals(1, transport.calls.size)

        val transport2 = RecordingTransport { _, _, _ ->
            McpHttpResponse(
                statusCode = 307,
                body = "",
                location = "https://127.0.0.1.evil.com/mcp",
            )
        }
        val call = SpatialMcpClient.callTool(
            "redirect=https://mcp.example.com/mcp",
            "redirect",
            "search_notes",
            jsonObject {},
            transport2,
            resolver,
        )
        assertFalse(call.ok)
        assertEquals("MCP_REDIRECT_BLOCKED", call.error)
        assertEquals(1, transport2.calls.size)
    }

    @Test
    fun enforcesResponseSizeLimit() {
        val oversized = "{" + "x".repeat(SpatialMcpClient.MAX_RESPONSE_BYTES) + "}"
        val transport = RecordingTransport { _, _, _ -> McpHttpResponse(200, oversized) }
        val resolver = RecordingResolver()
        val info = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("huge", "https://mcp.example.com/mcp"),
            transport,
            resolver,
        )
        assertFalse(info.connected)
        assertTrue(info.error.orEmpty().contains("MCP_RESPONSE_TOO_LARGE"))
        assertEquals(1, transport.calls.size)

        val transport2 = RecordingTransport { _, _, _ -> McpHttpResponse(200, oversized) }
        val call = SpatialMcpClient.callTool(
            "huge=https://mcp.example.com/mcp",
            "huge",
            "search_notes",
            jsonObject {},
            transport2,
            resolver,
        )
        assertFalse(call.ok)
        assertEquals("MCP_RESPONSE_TOO_LARGE", call.error)
        assertEquals(1, transport2.calls.size)
    }

    @Test
    fun allowsPublicHttpsAndControlledLoopbackTunnel() {
        val httpsTransport = RecordingTransport(defaultHandler())
        val httpsResolver = RecordingResolver(
            answers = mapOf("mcp.example.com" to listOf(inet("93.184.216.34"))),
        )
        val info = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("remote", "https://mcp.example.com/mcp"),
            httpsTransport,
            httpsResolver,
        )
        assertTrue(info.connected)
        assertEquals(1, info.tools.size)
        assertEquals("search_notes", info.tools[0].name)
        assertEquals("Search notes", info.tools[0].description)
        assertEquals(2, httpsResolver.queried.size)
        assertTrue(httpsResolver.queried.all { it == "mcp.example.com" })
        assertEquals(2, httpsTransport.calls.size)
        assertTrue(httpsTransport.calls[0].second.contains("\"method\":\"initialize\""))
        assertTrue(httpsTransport.calls[1].second.contains("\"method\":\"tools/list\""))
        assertEquals("sess-1", httpsTransport.calls[1].third)

        val loopbackTransport = RecordingTransport(defaultHandler())
        val loopbackResolver = RecordingResolver(fail = true)
        val loopback = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("notes", "http://127.0.0.1:8931/mcp"),
            loopbackTransport,
            loopbackResolver,
        )
        assertTrue(loopback.connected)
        assertEquals(1, loopback.tools.size)
        assertEquals(2, loopbackTransport.calls.size)
        assertEquals("http://127.0.0.1:8931/mcp", loopbackTransport.calls[0].first)
        assertEquals(0, loopbackResolver.queried.size)

        val callTransport = RecordingTransport(defaultHandler())
        val call = SpatialMcpClient.callTool(
            "notes=http://127.0.0.1:8931/mcp",
            "notes",
            "search_notes",
            jsonObject { put("query", "plan") },
            callTransport,
            RecordingResolver(),
        )
        assertTrue(call.ok)
        assertEquals("Found 3 notes", call.summary)
        assertEquals(2, callTransport.calls.size)
        assertTrue(callTransport.calls[1].second.contains("\"method\":\"tools/call\""))
        assertEquals("sess-1", callTransport.calls[1].third)
    }

    @Test
    fun redactsSecretsFromErrorsAndSummaries() {
        val secret = "sk-" + "1234567890abcdef123456"
        val transport = RecordingTransport { _, _, _ ->
            McpHttpResponse(
                statusCode = 500,
                body = "Authorization: Bearer superSecretToken98765 api_key=$secret",
            )
        }
        val info = SpatialMcpClient.inspectServer(
            ConfiguredMcpServer("failing", "https://mcp.example.com/mcp"),
            transport,
            RecordingResolver(),
        )
        assertFalse(info.connected)
        val errorText = info.error.orEmpty()
        assertFalse(errorText.contains("superSecretToken98765"))
        assertFalse(errorText.contains(secret))
        assertTrue(errorText.contains("[REDACTED]"))

        val callTransport = RecordingTransport { _, _, _ ->
            McpHttpResponse(
                statusCode = 500,
                body = "Authorization: Bearer superSecretToken98765 api_key=$secret",
            )
        }
        val call = SpatialMcpClient.callTool(
            "failing=https://mcp.example.com/mcp",
            "failing",
            "search_notes",
            jsonObject {},
            callTransport,
            RecordingResolver(),
        )
        assertFalse(call.ok)
        assertFalse(call.summary.contains("superSecretToken98765"))
        assertFalse(call.summary.contains(secret))
        assertFalse(call.error.orEmpty().contains(secret))

        val rpcError = SpatialMcpClient.parseToolCallResponse(
            "srv",
            "tool",
            """{"jsonrpc":"2.0","id":"1","error":{"code":-32000,"message":"token leaked $secret"}}""",
        )
        assertFalse(rpcError.ok)
        assertFalse(rpcError.error.orEmpty().contains(secret))
        assertTrue(rpcError.error.orEmpty().contains("REDACTED"))
    }
}
