package com.spatialworkbench.acp

import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.workspace.StreamControlMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialAcpTest {
    private class FakeAcpHost : SpatialAcpHost {
        var currentState: WorkspaceState = WorkspaceState.initial()
        val remoteTasks = ArrayList<Pair<String, String>>()
        val remoteInputs = ArrayList<String>()
        var lastQualityPreset: String? = null

        override fun getState(): WorkspaceState = currentState
        override fun dispatch(action: WorkspaceAction): WorkspaceState {
            currentState = WorkspaceReducer.reduce(currentState, action)
            return currentState
        }

        override fun restoreState(snapshot: WorkspaceState): WorkspaceState {
            currentState = snapshot
            return currentState
        }

        override fun sendStreamInput(
            action: String,
            x: Float?,
            y: Float?,
            button: String?,
            text: String?,
            shortcut: String?,
        ): AcpActionOutcome {
            remoteInputs += "$action:${shortcut ?: text ?: "$x,$y"}"
            return AcpActionOutcome(ok = true, summary = "Injected $action")
        }

        override fun controlStream(command: String, qualityPreset: String?): AcpActionOutcome {
            lastQualityPreset = qualityPreset
            return AcpActionOutcome(ok = true, summary = "Controlled $command")
        }

        override fun discoverRemoteAgents(skillFilter: String?): List<AcpRemoteAgentSummary> =
            listOf(
                AcpRemoteAgentSummary(
                    peerId = "peer-pc",
                    peerName = "DEV-WORKSTATION",
                    agentId = "codex",
                    name = "Codex CLI",
                    description = "Coding agent",
                    adapter = "codex-cli",
                    available = true,
                    skills = listOf("coding", "review"),
                ),
            )

        override fun sendRemoteA2aTask(agentId: String, prompt: String, peerRef: String?): AcpA2aTaskResult {
            remoteTasks += agentId to prompt
            return AcpA2aTaskResult(ok = true, taskId = "task_remote_1", state = "completed", replyText = "All tests green")
        }

        override fun webSearch(query: String, maxResults: Int, lang: String): List<AcpWebSearchItem> =
            listOf(AcpWebSearchItem("DeepSeek V4.1", "https://example.com/ds", "Fast model snippet", "bing"))

        override fun runSubagents(tasks: List<AcpSubagentTaskSpec>): List<AcpSubagentTaskReport> =
            tasks.map { AcpSubagentTaskReport(role = it.role, ok = true, replyText = "Done: ${it.prompt}", toolCount = 1) }

        override fun listMcpServers(): List<AcpMcpServerInfo> =
            listOf(AcpMcpServerInfo("local-mcp", "http://127.0.0.1:8931/mcp", true, listOf(AcpMcpToolInfo("notes.list", "List notes"))))

        override fun callMcpTool(serverName: String, toolName: String, arguments: com.spatialworkbench.agentcore.json.JsonObject): AcpActionOutcome =
            AcpActionOutcome(ok = true, summary = "Called $serverName/$toolName", payload = jsonObject { put("items", 2) })

        override fun listSkills(): List<AcpSkillSummary> =
            listOf(AcpSkillSummary("web-research-brief", "Web Research Brief", "Synthesize search results"))

        override fun loadSkill(skillId: String): AcpSkillDocument? =
            if (skillId == "web-research-brief") AcpSkillDocument(skillId, "Web Research Brief", "1. Search\n2. Summarize") else null
    }

    @Test
    fun acpRegistryControlsWorkspaceAndSupportsUndo() {
        val host = FakeAcpHost()
        val registry = SpatialAcpRegistry(host)

        assertTrue(registry.listToolSpecs().size >= 18)

        val layoutRes = registry.execute(
            "layout.apply_topology",
            jsonObject { put("topology", "STREAM_WORKSTATION") },
        )
        assertTrue(layoutRes.ok)
        assertEquals(WorkspaceWindowTopology.STREAM_WORKSTATION, host.currentState.activeWindowTopology)
        assertEquals(CenterDeckModule.PC_STREAM_FULL, host.currentState.centerDeckModule)

        val wingRes = registry.execute(
            "layout.configure_wing",
            jsonObject {
                put("side", "RIGHT")
                put("visible", false)
                put("module", "TELEMETRY_SUMMARY")
                put("curveDegrees", 28)
            },
        )
        assertTrue(wingRes.ok)
        assertFalse(host.currentState.rightWingVisible)
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, host.currentState.rightWingModule)
        assertEquals(28f, host.currentState.effectiveWingCurveDegrees, 0.01f)

        val undoRes = registry.execute("workspace.undo")
        assertTrue(undoRes.ok)
        assertTrue(host.currentState.rightWingVisible)

        val themeRes = registry.execute(
            "theme.set_ui_skin",
            jsonObject { put("skin", "CYBER_HUD") },
        )
        assertTrue(themeRes.ok)
        assertEquals(SpatialUiThemeId.CYBER_HUD, host.currentState.effectiveUiTheme)

        val inputRes = registry.execute(
            "input.configure",
            jsonObject {
                put("controlMode", "hand_laser_precision")
                put("eyeGazeCursor", false)
            },
        )
        assertTrue(inputRes.ok)
        assertEquals(StreamControlMode.HAND_LASER_PRECISION, host.currentState.streamControlMode)
        assertFalse(host.currentState.eyeGazeCursorEnabled)
    }

    @Test
    fun acpRegistryEnforcesRemotePolicyAndHandlesErrorsCleanly() {
        val host = FakeAcpHost()
        var remoteAllowed = false
        val registry = SpatialAcpRegistry(host, allowRemoteControl = { remoteAllowed })

        val denied = registry.execute(
            "a2a.send_task",
            jsonObject {
                put("agentId", "codex")
                put("prompt", "run tests")
            },
        )
        assertFalse(denied.ok)
        assertEquals("REMOTE_CONTROL_DISABLED", denied.error)

        remoteAllowed = true
        val discovered = registry.execute("a2a.discover_agents")
        assertTrue(discovered.ok)
        assertEquals(1, discovered.result.int("count"))

        val sent = registry.execute(
            "a2a.send_task",
            jsonObject {
                put("agentId", "codex")
                put("prompt", "run tests")
            },
        )
        assertTrue(sent.ok)
        assertEquals("task_remote_1", sent.result.str("taskId"))
        assertEquals(listOf("codex" to "run tests"), host.remoteTasks)

        val badTool = registry.execute("does.not.exist")
        assertFalse(badTool.ok)
        assertTrue(badTool.fixHint!!.contains("acp.catalog"))

        // stream.control(command="status") must succeed even when allowRemoteControl=false.
        remoteAllowed = false
        val statusRes = registry.execute("stream.control", jsonObject { put("command", "status") })
        assertTrue(statusRes.ok)
        assertEquals("smooth", statusRes.result.str("qualityPreset"))

        val deniedQuality = registry.execute(
            "stream.control",
            jsonObject {
                put("command", "set_quality")
                put("qualityPreset", "coding_sharp")
            },
        )
        assertFalse(deniedQuality.ok)
        assertEquals("REMOTE_CONTROL_DISABLED", deniedQuality.error)

        remoteAllowed = true
        val codingSharp = registry.execute(
            "stream.control",
            jsonObject {
                put("command", "set_quality")
                put("qualityPreset", "coding_sharp")
            },
        )
        assertTrue(codingSharp.ok)
        assertEquals("sharp", host.lastQualityPreset)

        val bandwidthSaver = registry.execute(
            "stream.control",
            jsonObject {
                put("command", "set_quality")
                put("qualityPreset", "bandwidth_saver")
            },
        )
        assertTrue(bandwidthSaver.ok)
        assertEquals("bandwidth_saver", host.lastQualityPreset)

        val medium = registry.execute(
            "stream.control",
            jsonObject {
                put("command", "set_quality")
                put("qualityPreset", "medium")
            },
        )
        assertTrue(medium.ok)
        assertEquals("smooth", host.lastQualityPreset)

        // Underscore wire name alias (`workspace__get_state`) resolves cleanly.
        val aliasRes = registry.execute("workspace__get_state")
        assertTrue(aliasRes.ok)

        // Invalid/empty environment.switch must fail and NOT pollute undo stack.
        val emptyEnv = registry.execute("environment.switch", jsonObject { put("target", "") })
        assertFalse(emptyEnv.ok)
        val noUndo = registry.execute("workspace.undo")
        assertFalse(noUndo.ok)
    }

    @Test
    fun acpRegistrySupportsWebSearchSubagentsMcpAndSkills() {
        val host = FakeAcpHost()
        var remoteAllowed = false
        val registry = SpatialAcpRegistry(host, allowRemoteControl = { remoteAllowed })

        assertTrue(registry.listToolSpecs().size >= 26)

        val search = registry.execute("web.search", jsonObject { put("query", "DeepSeek V4.1") })
        assertTrue(search.ok)
        assertEquals(1, search.result.int("count"))

        val sub = registry.execute(
            "agent.spawn_subagent",
            jsonObject {
                put("role", "Researcher")
                put("prompt", "Compare VR headsets")
            },
        )
        assertTrue(sub.ok)
        assertEquals(1, sub.result.int("count"))

        val mcpList = registry.execute("mcp.list_servers")
        assertTrue(mcpList.ok)
        assertEquals(1, mcpList.result.int("count"))

        val mcpDenied = registry.execute("mcp.call_tool", jsonObject { put("server", "local-mcp"); put("tool", "notes.list") })
        assertFalse(mcpDenied.ok)
        assertEquals("REMOTE_CONTROL_DISABLED", mcpDenied.error)

        remoteAllowed = true
        val mcpOk = registry.execute("mcp.call_tool", jsonObject { put("server", "local-mcp"); put("tool", "notes.list") })
        assertTrue(mcpOk.ok)

        val skList = registry.execute("skills.list")
        assertTrue(skList.ok)
        assertEquals(1, skList.result.int("count"))

        val skDoc = registry.execute("skills.load", jsonObject { put("skillId", "web-research-brief") })
        assertTrue(skDoc.ok)
        assertTrue(skDoc.result.str("instructions")!!.contains("Search"))
    }
}
