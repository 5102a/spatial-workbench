package com.spatialworkbench.agentworkbench.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.input.RemoteInputProtocol
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * HTTP/JSON client bridging PICO Spatial Workbench to the local Windows/Linux/macOS
 * Companion Host (P2 live desktop stream + unified input injection) and Live Agent Bus (P3).
 */
object CompanionBridgeClient {
    data class HealthResult(
        val connected: Boolean,
        val hostSummary: String,
        val rttMs: Long?,
        val error: String? = null,
    )

    data class InputDispatchResult(
        val delivered: Boolean,
        val rttMs: Long,
        val ackSummary: String,
    )

    data class AgentBusSnapshot(
        val agents: List<AgentSession>,
        val lastLog: String?,
    )

    suspend fun pingHealth(baseUrl: String): HealthResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        runCatching {
            val conn = openConnection("${baseUrl.trimEnd('/')}/health", "GET", timeoutMs = 2500)
            try {
                val code = conn.responseCode
                val body = readBody(conn)
                val rtt = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                if (code !in 200..299) {
                    HealthResult(false, "HTTP $code", rtt, "HTTP $code")
                } else {
                    val json = JSONObject(body)
                    val host = json.optString("host", "PC Host")
                    val mode = json.optString("inputMode", "dry-run")
                    HealthResult(true, "$host ($mode)", rtt)
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { exc ->
            HealthResult(false, "Offline", null, exc.message ?: "Connection failed")
        }
    }

    suspend fun fetchLiveFrame(baseUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openConnection("${baseUrl.trimEnd('/')}/frame.jpg", "GET", timeoutMs = 2500)
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    suspend fun sendInputEvent(
        baseUrl: String,
        event: RemoteInputEvent,
        endpoint: InputTargetEndpoint,
    ): InputDispatchResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        runCatching {
            val payload = RemoteInputProtocol.toJson(event, endpoint)
            val conn = openConnection("${baseUrl.trimEnd('/')}/input", "POST", timeoutMs = 2500)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val body = readBody(conn)
                val rtt = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                if (code in 200..299) {
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    InputDispatchResult(true, rtt, json?.optString("ack", "ok") ?: "ok")
                } else {
                    InputDispatchResult(false, rtt, "HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { exc ->
            InputDispatchResult(false, (System.currentTimeMillis() - start).coerceAtLeast(1L), exc.message ?: "error")
        }
    }

    suspend fun fetchAgents(baseUrl: String): AgentBusSnapshot? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openConnection("${baseUrl.trimEnd('/')}/api/agents", "GET", timeoutMs = 2500)
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                parseAgentsJson(readBody(conn))
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    suspend fun approveAgent(baseUrl: String, agentId: String): AgentBusSnapshot? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openConnection("${baseUrl.trimEnd('/')}/api/agents/approve", "POST", timeoutMs = 4000)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val body = JSONObject().put("agentId", agentId).toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return@runCatching null
                parseAgentsJson(readBody(conn))
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    suspend fun sendAgentCommand(
        baseUrl: String,
        agentId: String,
        command: String,
    ): AgentBusSnapshot? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openConnection("${baseUrl.trimEnd('/')}/api/agents/command", "POST", timeoutMs = 4000)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val body = JSONObject()
                    .put("agentId", agentId)
                    .put("command", command)
                    .toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return@runCatching null
                parseAgentsJson(readBody(conn))
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun parseAgentsJson(raw: String): AgentBusSnapshot {
        val root = JSONObject(raw)
        val arr = root.optJSONArray("agents")
        val list = mutableListOf<AgentSession>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val statusName = obj.optString("status", "IDLE")
                val status = AgentSessionStatus.entries.firstOrNull { it.name == statusName }
                    ?: AgentSessionStatus.IDLE
                list.add(
                    AgentSession(
                        id = obj.getString("id"),
                        name = obj.optString("name", obj.getString("id")),
                        role = obj.optString("role", "Agent"),
                        status = status,
                        summary = obj.optString("summary", ""),
                    ),
                )
            }
        }
        val lastLog = root.optString("lastLog", "").ifBlank { null }
        return AgentBusSnapshot(list, lastLog)
    }

    private fun openConnection(urlStr: String, method: String, timeoutMs: Int): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }
}
