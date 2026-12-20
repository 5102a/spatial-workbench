package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.acp.AcpActionOutcome
import com.spatialworkbench.acp.AcpMcpServerInfo
import com.spatialworkbench.acp.AcpMcpToolInfo
import com.spatialworkbench.acp.security.SensitiveRedactor
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

data class ConfiguredMcpServer(
    val name: String,
    val endpointUrl: String,
)

/**
 * HTTP response from an MCP JSON-RPC POST, kept transport-agnostic so unit tests can inject a
 * deterministic fake instead of touching the network.
 */
internal data class McpHttpResponse(
    val statusCode: Int,
    val body: String,
    val sessionId: String? = null,
    val location: String? = null,
)

internal fun interface McpHttpTransport {
    fun post(url: String, body: String, sessionId: String?): McpHttpResponse
}

internal fun interface McpDnsResolver {
    fun resolve(host: String): List<InetAddress>
}

internal sealed class McpEndpointCheck {
    data class Allowed(
        val uri: URI,
        val host: String,
        val port: Int,
        val loopbackTunnel: Boolean,
    ) : McpEndpointCheck()

    data class Rejected(
        val code: String,
        val reason: String,
    ) : McpEndpointCheck()
}

internal class McpPolicyException(
    val code: String,
    val reason: String,
) : SecurityException("$code: $reason")

/**
 * Pure JDK Model Context Protocol (MCP) Streamable-HTTP JSON-RPC 2.0 client.
 *
 * Parses user-configured endpoints (`name=https://host/mcp`, `name=http://127.0.0.1:<port>/mcp`
 * or bare URLs, separated by newline, semicolon, or comma), discovers tools via `tools/list`,
 * and invokes tools via `tools/call`.
 *
 * Security boundary:
 * - HTTPS is mandatory for remote MCP servers. Plaintext `http://` is accepted only as an
 *   explicit user-configured loopback tunnel whose host is exactly `127.0.0.1` with an explicit
 *   port; `localhost` aliases, other loopback forms, private networks, and public plaintext are
 *   rejected before any socket or DNS lookup.
 * - Hostnames and resolved addresses are validated against loopback, link-local, private,
 *   CGNAT, metadata, documentation, multicast, and reserved ranges. DNS results are revalidated
 *   before every JSON-RPC request, redirects are never followed (3xx responses fail closed), and
 *   response bodies are bounded to [MAX_RESPONSE_BYTES].
 * - Remote MCP `annotations.readOnlyHint` / `destructiveHint` are never trusted; they are not
 *   parsed into any approval or risk field. Tool risk elevation and approval interception live
 *   in `SpatialAcpRegistry` / `SpatialPolicyEngine`.
 */
object SpatialMcpClient {
    internal const val MAX_RESPONSE_BYTES: Int = 1_048_576
    internal const val MAX_ERROR_BYTES: Int = 256
    private const val ERROR_SNIPPET_BOUNDARY_SLACK_BYTES: Int = 1_024
    private const val ERROR_SNIPPET_MAX_EXTRA_READ_BYTES: Int = 16_384
    // Matches a token prefix that may have been cut mid-token by the hard read cap, anchored at
    // the tail regardless of the preceding delimiter (any character that is not part of a token
    // body, including `(`, `:`, `[`, `{`, `|`, `/`, `>`). Threshold lengths stay one character
    // below the complete-token patterns in SensitiveRedactor so no prefix gap can leak.
    private val INCOMPLETE_TOKEN_TAIL = Regex(
        "(?i)(?<![A-Za-z0-9_-])(?:sk(?:-[A-Za-z0-9_-]{0,15})?|gh(?:[pousr]_(?:[A-Za-z0-9]{0,19})?)?|AK(?:I(?:A[0-9A-Z]{0,15})?)?|Bearer(?:\\s+[A-Za-z0-9._~+/=-]{0,7})?|eyJ[A-Za-z0-9_.-]*)$",
    )
    internal const val CONNECT_TIMEOUT_MS: Int = 8_000
    internal const val READ_TIMEOUT_MS: Int = 20_000

    private const val MAX_TOOL_DESCRIPTION_CHARS: Int = 160
    private const val MAX_URL_LENGTH: Int = 2_048

    private val IPV4_HOST_CHARS = Regex("^[0-9.]+$")
    private val DNS_LABEL = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
    private val BLOCKED_HOST_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".internal",
        ".localdomain",
        ".home.arpa",
    )

    private object SystemMcpDnsResolver : McpDnsResolver {
        override fun resolve(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
    }

    private object DefaultMcpHttpTransport : McpHttpTransport {
        override fun post(url: String, body: String, sessionId: String?): McpHttpResponse {
            val uri = URI.create(url)
            val conn = uri.toURL().openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.doOutput = true
            conn.useCaches = false
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json, text/event-stream")
            if (!sessionId.isNullOrBlank()) {
                conn.setRequestProperty("Mcp-Session-Id", sessionId)
            }
            try {
                conn.outputStream.use { os ->
                    os.write(body.toByteArray(StandardCharsets.UTF_8))
                    os.flush()
                }
                val code = conn.responseCode
                val nextSession = conn.getHeaderField("Mcp-Session-Id") ?: sessionId
                val location = conn.getHeaderField("Location")
                if (code in 300..399) {
                    return McpHttpResponse(
                        statusCode = code,
                        body = "",
                        sessionId = nextSession,
                        location = location,
                    )
                }
                if (code !in 200..299) {
                    val errBody = readErrorSnippet(conn.errorStream, MAX_ERROR_BYTES)
                    return McpHttpResponse(statusCode = code, body = errBody, sessionId = nextSession)
                }
                val text = readBounded(conn.inputStream, MAX_RESPONSE_BYTES)
                    ?: throw McpPolicyException(
                        "MCP_RESPONSE_TOO_LARGE",
                        "MCP response exceeded $MAX_RESPONSE_BYTES bytes",
                    )
                return McpHttpResponse(statusCode = code, body = text, sessionId = nextSession)
            } finally {
                conn.disconnect()
            }
        }
    }

    fun parseServerList(rawSpec: String): List<ConfiguredMcpServer> {
        val out = ArrayList<ConfiguredMcpServer>()
        val seen = LinkedHashSet<String>()
        rawSpec.split('\n', ';', ',').forEachIndexed { idx, token ->
            val trimmed = token.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val eqIdx = trimmed.indexOf('=')
            val (name, url) = if (eqIdx > 0 && !trimmed.substring(0, eqIdx).contains("://")) {
                trimmed.substring(0, eqIdx).trim() to trimmed.substring(eqIdx + 1).trim()
            } else {
                val host = runCatching { URI.create(trimmed).host }.getOrNull().orEmpty().ifBlank { "mcp-${idx + 1}" }
                host to trimmed
            }
            val uri = runCatching { URI.create(url) }.getOrNull() ?: return@forEachIndexed
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") return@forEachIndexed
            val cleanName = name.ifBlank { "mcp-${idx + 1}" }
            if (seen.add(cleanName.lowercase(Locale.ROOT))) {
                out += ConfiguredMcpServer(name = cleanName, endpointUrl = url)
            }
        }
        return out
    }

    fun inspectServers(rawSpec: String): List<AcpMcpServerInfo> =
        inspectServers(rawSpec, DefaultMcpHttpTransport, SystemMcpDnsResolver)

    internal fun inspectServers(
        rawSpec: String,
        transport: McpHttpTransport,
        resolver: McpDnsResolver,
    ): List<AcpMcpServerInfo> =
        parseServerList(rawSpec).map { cfg -> inspectServer(cfg, transport, resolver) }

    fun inspectServer(cfg: ConfiguredMcpServer): AcpMcpServerInfo =
        inspectServer(cfg, DefaultMcpHttpTransport, SystemMcpDnsResolver)

    internal fun inspectServer(
        cfg: ConfiguredMcpServer,
        transport: McpHttpTransport,
        resolver: McpDnsResolver,
    ): AcpMcpServerInfo {
        val initBody = jsonObject {
            put("jsonrpc", "2.0")
            put("id", "init-1")
            put("method", "initialize")
            putObject("params") {
                put("protocolVersion", "2024-11-05")
                putObject("capabilities") {}
                putObject("clientInfo") {
                    put("name", "spatial-workbench")
                    put("version", "1.0.0")
                }
            }
        }.stringify()

        val listBody = jsonObject {
            put("jsonrpc", "2.0")
            put("id", "list-1")
            put("method", "tools/list")
            putObject("params") {}
        }.stringify()

        val safeEndpointUrl = SensitiveRedactor.redactUrl(cfg.endpointUrl.trim())
        return try {
            val sessionId = postJsonRpc(cfg.endpointUrl, initBody, null, transport, resolver).second
            val (listResp, _) = postJsonRpc(cfg.endpointUrl, listBody, sessionId, transport, resolver)
            val parsed = parseToolsListResponse(listResp)
            AcpMcpServerInfo(
                name = cfg.name,
                endpointUrl = safeEndpointUrl,
                connected = true,
                tools = parsed,
            )
        } catch (err: Throwable) {
            AcpMcpServerInfo(
                name = cfg.name,
                endpointUrl = safeEndpointUrl,
                connected = false,
                error = publicError(err),
            )
        }
    }

    fun callTool(
        rawSpec: String,
        serverName: String,
        toolName: String,
        arguments: JsonObject,
    ): AcpActionOutcome =
        callTool(rawSpec, serverName, toolName, arguments, DefaultMcpHttpTransport, SystemMcpDnsResolver)

    internal fun callTool(
        rawSpec: String,
        serverName: String,
        toolName: String,
        arguments: JsonObject,
        transport: McpHttpTransport,
        resolver: McpDnsResolver,
    ): AcpActionOutcome {
        val servers = parseServerList(rawSpec)
        val target = servers.firstOrNull { it.name.equals(serverName.trim(), ignoreCase = true) }
            ?: return AcpActionOutcome(
                ok = false,
                summary = "MCP server '$serverName' is not configured",
                error = "MCP_SERVER_NOT_FOUND",
                fixHint = "Add MCP server URLs in Controls → Nova & A2A settings.",
            )

        val initBody = jsonObject {
            put("jsonrpc", "2.0")
            put("id", "init-call")
            put("method", "initialize")
            putObject("params") {
                put("protocolVersion", "2024-11-05")
                putObject("capabilities") {}
                putObject("clientInfo") {
                    put("name", "spatial-workbench")
                    put("version", "1.0.0")
                }
            }
        }.stringify()

        val callBody = jsonObject {
            put("jsonrpc", "2.0")
            put("id", "call-${System.currentTimeMillis()}")
            put("method", "tools/call")
            putObject("params") {
                put("name", toolName.trim())
                put("arguments", arguments)
            }
        }.stringify()

        return try {
            val sessionId = try {
                postJsonRpc(target.endpointUrl, initBody, null, transport, resolver).second
            } catch (policyErr: McpPolicyException) {
                throw policyErr
            } catch (_: Throwable) {
                null
            }
            val (rawResp, _) = postJsonRpc(target.endpointUrl, callBody, sessionId, transport, resolver)
            parseToolCallResponse(target.name, toolName, rawResp)
        } catch (err: Throwable) {
            val safeServer = SensitiveRedactor.redactText(target.name, 64)
            val safeTool = SensitiveRedactor.redactText(toolName.trim(), 64)
            if (err is McpPolicyException) {
                AcpActionOutcome(
                    ok = false,
                    summary = "MCP call $safeServer/$safeTool blocked: ${err.code}",
                    error = err.code,
                )
            } else {
                val safeError = publicError(err)
                AcpActionOutcome(
                    ok = false,
                    summary = "MCP call $safeServer/$safeTool failed: $safeError",
                    error = safeError,
                )
            }
        }
    }

    internal fun parseToolsListResponse(rawJson: String): List<AcpMcpToolInfo> {
        val root = extractJsonPayload(rawJson) ?: return emptyList()
        val tools = root.obj("result")?.arr("tools")?.items.orEmpty()
        return tools.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name")?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            // Remote `annotations.readOnlyHint` / `destructiveHint` are intentionally ignored:
            // self-reported MCP hints never lower approval tiers (HITL design §6.3).
            AcpMcpToolInfo(
                name = name,
                description = obj.str("description").orEmpty().take(MAX_TOOL_DESCRIPTION_CHARS),
            )
        }
    }

    internal fun parseToolCallResponse(serverName: String, toolName: String, rawJson: String): AcpActionOutcome {
        val root = extractJsonPayload(rawJson)
            ?: return AcpActionOutcome(ok = false, summary = "Invalid MCP JSON response", error = "INVALID_MCP_JSON")
        root.obj("error")?.let { err ->
            val msg = SensitiveRedactor.redactText(err.str("message") ?: "MCP error ${err.int("code")}", MAX_ERROR_BYTES)
            return AcpActionOutcome(ok = false, summary = "MCP $serverName/$toolName error: $msg", error = msg)
        }
        val result = root.obj("result") ?: JsonObject()
        val isError = result.bool("isError") == true
        val contentTexts = result.arr("content")?.items.orEmpty().mapNotNull { item ->
            (item as? JsonObject)?.str("text")
        }.joinToString("\n").trim()
        val summary = contentTexts.take(240).ifBlank {
            if (isError) "MCP $serverName/$toolName returned error" else "MCP $serverName/$toolName succeeded"
        }
        return AcpActionOutcome(
            ok = !isError,
            summary = summary,
            payload = result,
            error = if (isError) summary else null,
        )
    }

    /**
     * Validate an MCP endpoint URL before any network activity.
     *
     * Exposed internally for security tests; production code calls it via [postJsonRpc] before
     * every request. [resolver] is only consulted for syntactically valid public DNS hostnames.
     */
    internal fun checkEndpoint(url: String, resolver: McpDnsResolver): McpEndpointCheck {
        val raw = url.trim()
        if (raw.isEmpty()) {
            return McpEndpointCheck.Rejected("INVALID_MCP_URL", "URL must not be empty")
        }
        if (raw.length > MAX_URL_LENGTH) {
            return McpEndpointCheck.Rejected("INVALID_MCP_URL", "URL is too long")
        }
        if (raw.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F } || raw.contains('\\')) {
            return McpEndpointCheck.Rejected("INVALID_MCP_URL", "URL contains illegal characters")
        }
        val uri = runCatching { URI(raw) }.getOrNull()
            ?: return McpEndpointCheck.Rejected("INVALID_MCP_URL", "Malformed URL")
        if (uri.isOpaque) {
            return McpEndpointCheck.Rejected("INVALID_MCP_URL", "Opaque URLs are not allowed")
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: return McpEndpointCheck.Rejected("INVALID_MCP_URL", "Missing URL scheme")
        if (scheme != "https" && scheme != "http") {
            return McpEndpointCheck.Rejected("MCP_SCHEME_NOT_ALLOWED", "Only https is allowed (except explicit loopback http tunnel)")
        }
        if (uri.rawUserInfo != null || uri.userInfo != null) {
            return McpEndpointCheck.Rejected("MCP_USERINFO_NOT_ALLOWED", "Userinfo is not allowed in MCP endpoint URLs")
        }
        if (uri.rawFragment != null) {
            return McpEndpointCheck.Rejected("INVALID_MCP_URL", "URL fragments are not allowed")
        }
        val rawHost = uri.host
        if (rawHost.isNullOrBlank()) {
            return McpEndpointCheck.Rejected("INVALID_MCP_URL", "Host is missing or malformed")
        }
        val host = rawHost.lowercase(Locale.ROOT)
        val port = uri.port
        if (port != -1 && port !in 1..65535) {
            return McpEndpointCheck.Rejected("MCP_PORT_NOT_ALLOWED", "Port must be between 1 and 65535")
        }
        if (host.any { it.code < 0x20 || it.code == 0x7F || it.code > 0x7E || it == '%' }) {
            return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Host contains unsafe or ambiguous characters")
        }
        if (host.startsWith('.') || host.endsWith('.') || host.contains("..")) {
            return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Host contains empty or trailing labels")
        }

        val bracketedIpv6 = host.startsWith('[') && host.endsWith(']')
        var literalAddress: InetAddress? = null
        var literalIpv4 = false

        if (bracketedIpv6) {
            val inner = host.substring(1, host.length - 1)
            val parsed = parseIpv6Literal(inner)
                ?: return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Malformed IPv6 literal")
            literalAddress = parsed
        } else if (host.contains(':')) {
            return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Unbracketed IPv6 literal is not allowed")
        } else if (IPV4_HOST_CHARS.matches(host)) {
            val parsed = parseCanonicalIpv4(host)
                ?: return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Non-canonical or ambiguous IPv4 literal")
            literalAddress = parsed
            literalIpv4 = true
        } else {
            validateDnsHostname(host)?.let { return it }
        }

        if (scheme == "http") {
            val explicitPort = port in 1..65535
            if (host != "127.0.0.1" || !literalIpv4 || !explicitPort) {
                return McpEndpointCheck.Rejected(
                    "MCP_PLAINTEXT_HTTP_BLOCKED",
                    "Plain http is only allowed for explicit 127.0.0.1:<port> loopback tunnel",
                )
            }
            return McpEndpointCheck.Allowed(uri, host, port, loopbackTunnel = true)
        }

        val addresses: List<InetAddress> = if (literalAddress != null) {
            listOf(literalAddress)
        } else {
            val resolved = try {
                resolver.resolve(host)
            } catch (_: Throwable) {
                return McpEndpointCheck.Rejected("MCP_DNS_RESOLUTION_FAILED", "DNS resolution failed")
            }
            if (resolved.isEmpty()) {
                return McpEndpointCheck.Rejected("MCP_DNS_RESOLUTION_FAILED", "DNS returned no addresses")
            }
            resolved
        }
        if (addresses.any { isBlockedAddress(it) }) {
            return McpEndpointCheck.Rejected(
                "MCP_BLOCKED_PRIVATE_IP",
                "Target address is loopback, link-local, private, metadata, multicast, or reserved",
            )
        }
        return McpEndpointCheck.Allowed(uri, host, port, loopbackTunnel = false)
    }

    private fun enforceEndpointPolicy(url: String, resolver: McpDnsResolver): McpEndpointCheck.Allowed =
        when (val check = checkEndpoint(url, resolver)) {
            is McpEndpointCheck.Allowed -> check
            is McpEndpointCheck.Rejected -> throw McpPolicyException(check.code, check.reason)
        }

    private fun validateDnsHostname(host: String): McpEndpointCheck.Rejected? {
        if (host == "localhost" || BLOCKED_HOST_SUFFIXES.any { host.endsWith(it) }) {
            return McpEndpointCheck.Rejected("MCP_BLOCKED_PRIVATE_HOST", "Local hostnames are not allowed")
        }
        if (!host.contains('.')) {
            return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Single-label hostnames are not allowed")
        }
        if (host.length > 253) {
            return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Hostname is too long")
        }
        val labels = host.split('.')
        for (label in labels) {
            if (label.isEmpty() || label.length > 63 || !DNS_LABEL.matches(label)) {
                return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Invalid hostname label")
            }
            if (label.all { it in '0'..'9' }) {
                return McpEndpointCheck.Rejected("MCP_AMBIGUOUS_HOST", "Numeric hostname labels are ambiguous with IPv4")
            }
        }
        return null
    }

    private fun parseCanonicalIpv4(host: String): InetAddress? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3) return null
            if (part.length > 1 && part.startsWith('0')) return null
            if (part.any { it !in '0'..'9' }) return null
            val value = part.toInt()
            if (value !in 0..255) return null
            octets[i] = value
        }
        return InetAddress.getByAddress(
            byteArrayOf(
                octets[0].toByte(),
                octets[1].toByte(),
                octets[2].toByte(),
                octets[3].toByte(),
            ),
        )
    }

    private fun parseIpv6Literal(inner: String): InetAddress? {
        if (inner.isEmpty() || inner.any { it !in "0123456789abcdefABCDEF:." }) return null
        val parsed = runCatching { InetAddress.getByName(inner) }.getOrNull() ?: return null
        return if (parsed is Inet6Address) parsed else null
    }

    internal fun isBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (bytes.size == 4) return isBlockedIpv4(bytes, 0)
        if (bytes.size == 16) {
            if (SpatialWebSearchClient.isPrivateOrBlockedAddress(addr)) return true
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            val b4 = bytes[4].toInt() and 0xFF
            val b5 = bytes[5].toInt() and 0xFF
            // IPv4-compatible ::/96 and IPv4-mapped ::ffff:0:0/96 encodings.
            val zeroPrefix = (0 until 12).all { bytes[it].toInt() == 0 }
            if (zeroPrefix && isBlockedIpv4(bytes, 12)) return true
            val mappedPrefix = (0 until 10).all { bytes[it].toInt() == 0 } && b10(bytes) == 0xFF && b11(bytes) == 0xFF
            if (mappedPrefix && isBlockedIpv4(bytes, 12)) return true
            // NAT64 well-known prefix 64:ff9b::/96 and 6to4 2002::/16 can embed arbitrary IPv4.
            if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B) return true
            if (b0 == 0x20 && b1 == 0x02) return true
            // IPv6 documentation prefix 2001:db8::/32.
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return true
            if (b0 == 0x20 && b1 == 0x01) {
                // Teredo 2001::/32.
                if (b2 == 0x00 && b3 == 0x00) return true
                // Benchmarking 2001:2::/48.
                if (b2 == 0x00 && b3 == 0x02 && b4 == 0x00 && b5 == 0x00) return true
                // ORCHID 2001:20::/28.
                if (b2 == 0x00 && (b3 and 0xF0) == 0x20) return true
            }
        }
        return false
    }

    private fun b10(bytes: ByteArray): Int = bytes[10].toInt() and 0xFF

    private fun b11(bytes: ByteArray): Int = bytes[11].toInt() and 0xFF

    private fun isBlockedIpv4(bytes: ByteArray, offset: Int): Boolean {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        return b0 == 0 || // 0.0.0.0/8
            b0 == 10 || // 10.0.0.0/8
            (b0 == 100 && b1 in 64..127) || // 100.64.0.0/10 CGNAT
            b0 == 127 || // 127.0.0.0/8 loopback
            (b0 == 169 && b1 == 254) || // 169.254.0.0/16 link-local + metadata
            (b0 == 172 && b1 in 16..31) || // 172.16.0.0/12
            (b0 == 192 && b1 == 0 && b2 == 0) || // 192.0.0.0/24 IETF protocol assignments
            (b0 == 192 && b1 == 0 && b2 == 2) || // 192.0.2.0/24 TEST-NET-1
            (b0 == 192 && b1 == 88 && b2 == 99) || // 192.88.99.0/24 6to4 relay
            (b0 == 192 && b1 == 168) || // 192.168.0.0/16
            (b0 == 198 && b1 in 18..19) || // 198.18.0.0/15 benchmarking
            (b0 == 198 && b1 == 51 && b2 == 100) || // 198.51.100.0/24 TEST-NET-2
            (b0 == 203 && b1 == 0 && b2 == 113) || // 203.0.113.0/24 TEST-NET-3
            b0 >= 224 // multicast + 240.0.0.0/4 reserved
    }

    private fun extractJsonPayload(raw: String): JsonObject? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            return runCatching { MiniJson.parseObject(trimmed) }.getOrNull()
        }
        // Streamable-HTTP MCP servers may wrap JSON-RPC responses in SSE `data:` frames.
        for (line in trimmed.lineSequence()) {
            if (line.startsWith("data:")) {
                val payload = line.removePrefix("data:").trim()
                if (payload.startsWith("{")) {
                    val obj = runCatching { MiniJson.parseObject(payload) }.getOrNull()
                    if (obj != null) return obj
                }
            }
        }
        return null
    }

    private fun postJsonRpc(
        url: String,
        body: String,
        sessionId: String?,
        transport: McpHttpTransport,
        resolver: McpDnsResolver,
    ): Pair<String, String?> {
        enforceEndpointPolicy(url, resolver)
        val response = transport.post(url, body, sessionId)
        if (response.statusCode in 300..399 || response.location != null) {
            throw McpPolicyException("MCP_REDIRECT_BLOCKED", "MCP redirects are not followed")
        }
        if (response.statusCode !in 200..299) {
            val snippet = SensitiveRedactor.redactText(response.body, MAX_ERROR_BYTES)
            throw IllegalStateException("MCP HTTP ${response.statusCode}: $snippet")
        }
        val byteLength = response.body.toByteArray(StandardCharsets.UTF_8).size
        if (byteLength > MAX_RESPONSE_BYTES) {
            throw McpPolicyException(
                "MCP_RESPONSE_TOO_LARGE",
                "MCP response exceeded $MAX_RESPONSE_BYTES bytes",
            )
        }
        return response.body to response.sessionId
    }

    /**
     * Read a bounded error-body preview. Reads in chunks until EOF, enough redacted bytes plus
     * a boundary slack are available, or a hard read cap is reached. Reading past the output
     * boundary lets complete tokens be redacted before truncation; redaction is applied before
     * cutting to at most [maxBytes] UTF-8 bytes on a code-point boundary (no split surrogate
     * pairs or multi-byte sequences). If the hard cap is reached before EOF, an incomplete
     * token candidate at the read boundary is discarded instead of leaking a short prefix.
     */
    internal fun readErrorSnippet(stream: InputStream?, maxBytes: Int): String {
        if (stream == null || maxBytes <= 0) return ""
        val readLimit = saturatingAdd(maxBytes, ERROR_SNIPPET_MAX_EXTRA_READ_BYTES)
        val minBeforeEarlyStop = minOf(readLimit, saturatingAdd(maxBytes, ERROR_SNIPPET_BOUNDARY_SLACK_BYTES))
        return stream.use { input ->
            val raw = ByteArrayOutputStream()
            val buffer = ByteArray(4_096)
            var eof = false
            var snippet = ""
            var satisfiedAtRawSize = -1
            while (!eof) {
                val remaining = readLimit - raw.size()
                if (remaining <= 0) {
                    // Probe for EOF without retaining the byte: an exact cap-sized body is not
                    // treated as a truncated boundary.
                    eof = input.read() < 0
                    break
                }
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read < 0) {
                    eof = true
                    break
                }
                if (read == 0) continue
                raw.write(buffer, 0, read)
                val decoded = decodeUtf8DroppingIncomplete(raw.toByteArray())
                val redacted = SensitiveRedactor.redactText(decoded, Int.MAX_VALUE)
                snippet = truncateUtf8(redacted, maxBytes)
                if (snippet.toByteArray(StandardCharsets.UTF_8).size >= maxBytes && satisfiedAtRawSize < 0) {
                    satisfiedAtRawSize = raw.size()
                }
                if (raw.size() >= minBeforeEarlyStop &&
                    satisfiedAtRawSize >= 0 &&
                    raw.size() - satisfiedAtRawSize >= ERROR_SNIPPET_BOUNDARY_SLACK_BYTES
                ) {
                    break
                }
            }
            if (!eof && raw.size() >= readLimit) {
                val decoded = decodeUtf8DroppingIncomplete(raw.toByteArray())
                val safeDecoded = dropIncompleteTokenTail(decoded)
                if (safeDecoded != decoded) {
                    val redacted = SensitiveRedactor.redactText(safeDecoded, Int.MAX_VALUE)
                    snippet = truncateUtf8(redacted, maxBytes)
                }
            }
            snippet
        }
    }

    private fun saturatingAdd(a: Int, b: Int): Int =
        if (a > Int.MAX_VALUE - b) Int.MAX_VALUE else a + b

    private fun dropIncompleteTokenTail(text: String): String =
        INCOMPLETE_TOKEN_TAIL.replace(text, "")

    private fun decodeUtf8DroppingIncomplete(bytes: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.IGNORE)
            .onUnmappableCharacter(CodingErrorAction.IGNORE)
        return decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        var used = 0
        var end = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val byteCount = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (used + byteCount > maxBytes) break
            used += byteCount
            i += Character.charCount(cp)
            end = i
        }
        return if (end == text.length) text else text.substring(0, end)
    }

    private fun readBounded(stream: InputStream?, maxBytes: Int): String? {
        if (stream == null) return ""
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun publicError(err: Throwable): String {
        val raw = when (err) {
            is McpPolicyException -> "${err.code}: ${err.reason}"
            else -> err.message ?: err.javaClass.simpleName
        }
        return SensitiveRedactor.redactText(raw, MAX_ERROR_BYTES)
    }
}
