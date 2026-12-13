package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.acp.AcpActionOutcome
import com.spatialworkbench.acp.AcpMcpServerInfo
import com.spatialworkbench.acp.AcpMcpToolInfo
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets

data class ConfiguredMcpServer(
    val name: String,
    val endpointUrl: String,
)

/**
 * Pure JDK Model Context Protocol (MCP) Streamable-HTTP JSON-RPC 2.0 client.
 * Parses user-configured endpoints (`name=http://host:port/mcp` or bare URLs, separated by newline
 * or comma), discovers tools via `tools/list`, and invokes tools via `tools/call`.
 */
object SpatialMcpClient {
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
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return@forEachIndexed
            val cleanName = name.ifBlank { "mcp-${idx + 1}" }
            if (seen.add(cleanName.lowercase())) {
                out += ConfiguredMcpServer(name = cleanName, endpointUrl = url)
            }
        }
        return out
    }

    fun inspectServers(rawSpec: String): List<AcpMcpServerInfo> =
        parseServerList(rawSpec).map { cfg -> inspectServer(cfg) }

    fun inspectServer(cfg: ConfiguredMcpServer): AcpMcpServerInfo {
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

        return runCatching {
            val sessionId = postJsonRpc(cfg.endpointUrl, initBody, null).second
            val (listResp, _) = postJsonRpc(cfg.endpointUrl, listBody, sessionId)
            val parsed = parseToolsListResponse(listResp)
            AcpMcpServerInfo(
                name = cfg.name,
                endpointUrl = cfg.endpointUrl,
                connected = true,
                tools = parsed,
            )
        }.getOrElse { err ->
            AcpMcpServerInfo(
                name = cfg.name,
                endpointUrl = cfg.endpointUrl,
                connected = false,
                error = err.message ?: err.javaClass.simpleName,
            )
        }
    }

    fun callTool(
        rawSpec: String,
        serverName: String,
        toolName: String,
        arguments: JsonObject,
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

        return runCatching {
            val sessionId = runCatching { postJsonRpc(target.endpointUrl, initBody, null).second }.getOrNull()
            val (rawResp, _) = postJsonRpc(target.endpointUrl, callBody, sessionId)
            parseToolCallResponse(target.name, toolName, rawResp)
        }.getOrElse { err ->
            AcpActionOutcome(
                ok = false,
                summary = "MCP call ${target.name}/$toolName failed: ${err.message}",
                error = err.message ?: err.javaClass.simpleName,
            )
        }
    }

    internal fun parseToolsListResponse(rawJson: String): List<AcpMcpToolInfo> {
        val root = extractJsonPayload(rawJson) ?: return emptyList()
        val tools = root.obj("result")?.arr("tools")?.items.orEmpty()
        return tools.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name")?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            AcpMcpToolInfo(
                name = name,
                description = obj.str("description").orEmpty().take(160),
            )
        }
    }

    internal fun parseToolCallResponse(serverName: String, toolName: String, rawJson: String): AcpActionOutcome {
        val root = extractJsonPayload(rawJson)
            ?: return AcpActionOutcome(ok = false, summary = "Invalid MCP JSON response", error = "INVALID_MCP_JSON")
        root.obj("error")?.let { err ->
            val msg = err.str("message") ?: "MCP error ${err.int("code")}"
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
    ): Pair<String, String?> {
        val uri = URI.create(url)
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { "Unsupported MCP URL scheme" }
        val conn = uri.toURL().openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 8_000
        conn.readTimeout = 20_000
        conn.doOutput = true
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
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }?.take(200).orEmpty()
                throw IllegalStateException("MCP HTTP $code: $err")
            }
            val text = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            return text to nextSession
        } finally {
            conn.disconnect()
        }
    }
}
