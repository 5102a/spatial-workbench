package com.spatialworkbench.acp

import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState

/**
 * Side-effect classification for every ACP command exposed by Spatial Workbench.
 */
enum class AcpEffectClass(val wireId: String) {
    READ("read"),
    UI_WRITE("ui_write"),
    REMOTE_CONTROL("remote_control"),
}

data class AcpStreamStatusSnapshot(
    val paired: Boolean = false,
    val hostId: String = "",
    val hostName: String = "",
    val directAddr: String = "",
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val fps: Float = 0f,
    val rttMs: Float = 0f,
    val qualityPreset: String = "coding_sharp",
)

data class AcpRemoteAgentSummary(
    val peerId: String,
    val peerName: String,
    val agentId: String,
    val name: String,
    val description: String,
    val adapter: String,
    val available: Boolean,
    val skills: List<String> = emptyList(),
)

data class AcpA2aTaskResult(
    val ok: Boolean,
    val taskId: String = "",
    val state: String = "completed",
    val replyText: String = "",
    val error: String? = null,
)

data class AcpActionOutcome(
    val ok: Boolean,
    val summary: String,
    val payload: JsonObject = JsonObject(),
    val error: String? = null,
    val fixHint: String? = null,
)

data class AcpWebSearchItem(
    val title: String,
    val url: String,
    val snippet: String,
    val source: String = "web",
)

data class AcpWebFetchResult(
    val ok: Boolean,
    val url: String,
    val title: String = "",
    val content: String = "",
    val error: String? = null,
)

data class AcpWorkspaceFileEntry(
    val path: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val isDirectory: Boolean = false,
)

data class AcpSubagentTaskSpec(
    val role: String,
    val prompt: String,
)

data class AcpSubagentTaskReport(
    val role: String,
    val ok: Boolean,
    val replyText: String,
    val toolCount: Int = 0,
    val error: String? = null,
)

data class AcpMcpToolInfo(
    val name: String,
    val description: String,
)

data class AcpMcpServerInfo(
    val name: String,
    val endpointUrl: String,
    val connected: Boolean,
    val tools: List<AcpMcpToolInfo> = emptyList(),
    val error: String? = null,
)

data class AcpSkillSummary(
    val id: String,
    val name: String,
    val description: String,
    val source: String = "builtin",
)

data class AcpSkillDocument(
    val id: String,
    val name: String,
    val instructions: String,
    val source: String = "builtin",
)

/**
 * Host bridge implemented by `apps/agent-workbench` (or a pure-JVM fake in tests) so
 * [SpatialAcpRegistry] can execute UI, system, streaming, and AetherDesk A2A operations
 * without depending on Android SDK classes.
 */
interface SpatialAcpHost {
    fun getState(): WorkspaceState
    fun dispatch(action: WorkspaceAction): WorkspaceState
    fun restoreState(snapshot: WorkspaceState): WorkspaceState

    fun openOrCloseWindow(windowKey: String, open: Boolean): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Window manager unavailable", error = "Not bound")

    fun openPicoSystemEnvironmentPicker(): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "System environment picker unavailable", error = "Not bound")

    fun openPicoInteractionDialog(): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "System interaction dialog unavailable", error = "Not bound")

    fun getStreamStatus(): AcpStreamStatusSnapshot = AcpStreamStatusSnapshot()

    fun controlStream(command: String, qualityPreset: String? = null): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Stream bridge unavailable", error = "Not bound")

    fun sendStreamInput(
        action: String,
        x: Float? = null,
        y: Float? = null,
        button: String? = null,
        text: String? = null,
        shortcut: String? = null,
    ): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Stream input bridge unavailable", error = "Not bound")

    fun discoverRemoteAgents(skillFilter: String? = null): List<AcpRemoteAgentSummary> = emptyList()

    fun sendRemoteA2aTask(
        agentId: String,
        prompt: String,
        peerRef: String? = null,
    ): AcpA2aTaskResult = AcpA2aTaskResult(ok = false, error = "A2A Hub bridge unavailable")

    fun queryOrCancelRemoteA2aTask(
        taskId: String,
        agentId: String,
        cancel: Boolean,
        peerRef: String? = null,
    ): AcpA2aTaskResult = AcpA2aTaskResult(ok = false, error = "A2A Hub bridge unavailable")

    fun webSearch(
        query: String,
        maxResults: Int = 5,
        lang: String = "zh-CN",
    ): List<AcpWebSearchItem> = emptyList()

    fun webFetch(
        url: String,
        maxChars: Int = 5_000,
    ): AcpWebFetchResult = AcpWebFetchResult(ok = false, url = url, error = "WEB_FETCH_UNAVAILABLE")

    fun listWorkspaceFiles(subDir: String = ""): List<AcpWorkspaceFileEntry> = emptyList()

    fun readWorkspaceFile(
        relativePath: String,
        maxChars: Int = 12_000,
    ): AcpActionOutcome = AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "STORAGE_UNAVAILABLE")

    fun writeWorkspaceFile(
        relativePath: String,
        content: String,
        append: Boolean = false,
    ): AcpActionOutcome = AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "STORAGE_UNAVAILABLE")

    fun deleteWorkspaceFile(relativePath: String): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "STORAGE_UNAVAILABLE")

    fun runSubagents(tasks: List<AcpSubagentTaskSpec>): List<AcpSubagentTaskReport> =
        tasks.map { AcpSubagentTaskReport(role = it.role, ok = false, replyText = "", error = "Subagent runner unavailable") }

    fun listMcpServers(): List<AcpMcpServerInfo> = emptyList()

    fun callMcpTool(
        serverName: String,
        toolName: String,
        arguments: JsonObject,
    ): AcpActionOutcome = AcpActionOutcome(ok = false, summary = "MCP bridge unavailable", error = "MCP_UNAVAILABLE")

    fun listSkills(): List<AcpSkillSummary> = emptyList()

    fun loadSkill(skillId: String): AcpSkillDocument? = null
}

data class AcpExecutionEnvelope(
    val ok: Boolean,
    val tool: String,
    val effect: AcpEffectClass,
    val summary: String,
    val result: JsonObject = JsonObject(),
    val error: String? = null,
    val fixHint: String? = null,
) {
    fun toJson(): JsonObject = jsonObject {
        put("ok", ok)
        put("tool", tool)
        put("effect", effect.wireId)
        put("summary", summary)
        put("result", result)
        if (error != null) put("error", error)
        if (fixHint != null) put("fixHint", fixHint)
    }
}
