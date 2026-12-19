package com.spatialworkbench.agentcore

import com.spatialworkbench.agentcore.ai.LlmEndpointConfig
import com.spatialworkbench.agentcore.ai.LlmProviderKind
import com.spatialworkbench.agentcore.ai.LlmReasoningEffort
import com.spatialworkbench.agentcore.ai.PiAiClient
import com.spatialworkbench.agentcore.ai.PiAiProtocolCodec
import com.spatialworkbench.agentcore.ai.PiAiTurnResult
import com.spatialworkbench.agentcore.ai.PiMessage
import com.spatialworkbench.agentcore.ai.PiToolCall
import com.spatialworkbench.agentcore.ai.PiToolSpec
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.JsonParseException
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.loop.PiAgentConfig
import com.spatialworkbench.agentcore.loop.PiAgentEvent
import com.spatialworkbench.agentcore.loop.PiAgentRuntime
import com.spatialworkbench.agentcore.loop.PiAgentTool
import com.spatialworkbench.agentcore.loop.PiToolOutput
import com.spatialworkbench.agentcore.loop.SpokenSpeechRewriter
import com.spatialworkbench.agentcore.security.A2aHitlErrorCodes
import com.spatialworkbench.agentcore.security.ExecutionContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class PiAgentCoreTest {
    @Test
    fun miniJsonRoundtripAndErrorCase() {
        val obj = jsonObject {
            put("tool", "layout.apply_topology")
            put("curveDeg", 24)
            put("enabled", true)
            putStringArray("tags", listOf("spatial", "中文\"引号\""))
        }
        val parsed = MiniJson.parseObject(obj.stringify())
        assertEquals("layout.apply_topology", parsed.str("tool"))
        assertEquals(24, parsed.int("curveDeg"))
        assertEquals(true, parsed.bool("enabled"))
        assertEquals(listOf("spatial", "中文\"引号\""), parsed.stringList("tags"))

        var threw = false
        try {
            MiniJson.parse("{invalid")
        } catch (_: JsonParseException) {
            threw = true
        }
        assertTrue("Invalid JSON must throw JsonParseException", threw)
    }

    @Test
    fun providerCodecsBuildAndParseOpenAiAnthropicGemini() {
        val tools = listOf(
            PiToolSpec(
                name = "theme.set_ui_skin",
                description = "Switch UI skin",
                parametersSchema = jsonObject {
                    put("type", "object")
                    putObject("properties") {
                        putObject("skin") { put("type", "string") }
                    }
                },
            ),
        )
        val msgs = listOf(
            PiMessage.System("Be concise."),
            PiMessage.User("Switch to midnight cinema."),
        )
        val openAiCfg = LlmEndpointConfig(
            provider = LlmProviderKind.OPENAI_COMPATIBLE,
            baseUrl = "https://api.example.com/v1",
            apiKey = "sk-test",
            model = "gpt-4o-mini",
        )
        val openAiReq = PiAiProtocolCodec.buildOpenAiRequest(openAiCfg, msgs, tools)
        assertEquals("gpt-4o-mini", openAiReq.str("model"))
        assertEquals(1, openAiReq.arr("tools")?.size)

        val openAiParsed = PiAiProtocolCodec.parseOpenAiResponse(
            """{"choices":[{"finish_reason":"tool_calls","message":{"content":"","tool_calls":[{"id":"c1","type":"function","function":{"name":"theme.set_ui_skin","arguments":"{\"skin\":\"MIDNIGHT_CINEMA\"}"}}]}}]}""",
        )
        assertEquals(1, openAiParsed.toolCalls.size)
        assertEquals("MIDNIGHT_CINEMA", openAiParsed.toolCalls[0].arguments.str("skin"))

        val anthParsed = PiAiProtocolCodec.parseAnthropicResponse(
            """{"stop_reason":"tool_use","content":[{"type":"text","text":"Applying"},{"type":"tool_use","id":"tu1","name":"theme.set_ui_skin","input":{"skin":"ALPINE_GLASS"}}]}""",
        )
        assertEquals("Applying", anthParsed.text)
        assertEquals("ALPINE_GLASS", anthParsed.toolCalls[0].arguments.str("skin"))

        val gemParsed = PiAiProtocolCodec.parseGeminiResponse(
            """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"functionCall":{"name":"theme.set_ui_skin","args":{"skin":"CYBER_OPS"}}}]}}]}""",
        )
        assertEquals("CYBER_OPS", gemParsed.toolCalls[0].arguments.str("skin"))
    }

    @Test
    fun piAgentLoopExecutesToolCallAndSupportsMidRunSteering() {
        val executed = ArrayList<String>()
        var callCount = 0
        lateinit var runtime: PiAgentRuntime

        val fakeClient = object : PiAiClient {
            override fun complete(
                config: LlmEndpointConfig,
                messages: List<PiMessage>,
                tools: List<PiToolSpec>,
                abortFlag: AtomicBoolean,
                onTextDelta: (String) -> Unit,
            ): PiAiTurnResult {
                callCount++
                return if (callCount == 1) {
                    PiAiTurnResult(
                        text = "",
                        toolCalls = listOf(
                            PiToolCall(
                                id = "call_1",
                                name = "layout.switch",
                                arguments = jsonObject { put("mode", "STREAM_WORKSTATION") },
                            ),
                        ),
                        finishReason = "tool_calls",
                    )
                } else {
                    val sawSteer = messages.any { it is PiMessage.User && it.content.contains("also hide right wing") }
                    val reply = if (sawSteer) "Switched and hid right wing." else "Switched."
                    onTextDelta(reply)
                    PiAiTurnResult(text = reply, finishReason = "stop")
                }
            }
        }

        val mockTool = object : PiAgentTool {
            override val spec = PiToolSpec(
                name = "layout.switch",
                description = "Switch layout",
                parametersSchema = jsonObject { put("type", "object") },
            )

            override fun execute(args: JsonObject): PiToolOutput {
                val mode = args.str("mode").orEmpty()
                executed += mode
                // Simulate voice user interrupting mid-tool-execution via Pi steer().
                runtime.steer("also hide right wing")
                return PiToolOutput(
                    contentJson = jsonObject {
                        put("ok", true)
                        put("mode", mode)
                    }.stringify(),
                    summary = "Switched to $mode",
                )
            }
        }

        runtime = PiAgentRuntime(
            initialConfig = PiAgentConfig(
                llmConfig = LlmEndpointConfig(apiKey = "sk-test"),
            ),
            aiClient = fakeClient,
            toolProvider = { listOf(mockTool) },
        )

        val events = ArrayList<PiAgentEvent>()
        val result = runtime.runTurn("Switch to stream workstation") { events += it }

        assertTrue(result is PiAgentEvent.Completed)
        val completed = result as PiAgentEvent.Completed
        assertEquals("Switched and hid right wing.", completed.finalText)
        assertEquals(listOf("STREAM_WORKSTATION"), executed)
        assertTrue(events.any { it is PiAgentEvent.SteerInjected })
        assertEquals(1, completed.toolExecutions.size)
        assertFalse(completed.toolExecutions[0].isError)
    }

    @Test
    fun a2aJsonRpcSupportsDirectAcpCallWithoutLlmRoundtrip() {
        var appliedSkin = ""
        val tool = object : PiAgentTool {
            override val spec = PiToolSpec(
                name = "theme.set_ui_skin",
                description = "Set skin",
                parametersSchema = jsonObject { put("type", "object") },
            )

            override fun execute(args: JsonObject): PiToolOutput {
                appliedSkin = args.str("skin").orEmpty()
                return PiToolOutput(
                    contentJson = jsonObject {
                        put("ok", true)
                        put("skin", appliedSkin)
                    }.stringify(),
                    summary = "Applied $appliedSkin",
                )
            }
        }

        val runtimeWithoutExecutor = PiAgentRuntime(
            initialConfig = PiAgentConfig(llmConfig = LlmEndpointConfig(apiKey = "")),
            toolProvider = { listOf(tool) },
        )

        val rpc = """{"jsonrpc":"2.0","id":"rpc-1","method":"message/send","params":{"message":{"role":"user","parts":[{"kind":"data","data":{"acpCall":{"tool":"theme.set_ui_skin","args":{"skin":"WARM_ATELIER"}}}}]}}}"""
        // Without a PEP acpExecutor wired, direct data.acpCall must fail closed with zero side effects.
        val blockedResp = MiniJson.parseObject(runtimeWithoutExecutor.handleA2aJsonRpc(rpc))
        assertEquals(A2aHitlErrorCodes.APPROVAL_BYPASS_REJECTED, blockedResp.obj("error")?.int("code"))
        assertEquals("", appliedSkin)

        val runtime = PiAgentRuntime(
            initialConfig = PiAgentConfig(llmConfig = LlmEndpointConfig(apiKey = "")),
            toolProvider = { listOf(tool) },
            acpExecutor = { _, name, args ->
                assertEquals("theme.set_ui_skin", name)
                tool.execute(args)
            },
        )
        val localCtx = ExecutionContext.localAgent()
        val resp = MiniJson.parseObject(runtime.handleA2aJsonRpc(localCtx, rpc))
        assertEquals("WARM_ATELIER", appliedSkin)
        assertEquals("completed", resp.obj("result")?.obj("status")?.str("state"))

        val taskId = resp.obj("result")?.str("id").orEmpty()
        val getResp = MiniJson.parseObject(
            runtime.handleA2aJsonRpc(
                localCtx,
                """{"jsonrpc":"2.0","id":"rpc-2","method":"tasks/get","params":{"id":"$taskId"}}""",
            ),
        )
        assertEquals(taskId, getResp.obj("result")?.str("id"))

        val otherPeerResp = MiniJson.parseObject(
            runtime.handleA2aJsonRpc(
                ExecutionContext.remotePeer("peer-attacker"),
                """{"jsonrpc":"2.0","id":"rpc-3","method":"tasks/get","params":{"id":"$taskId"}}""",
            ),
        )
        assertEquals(A2aHitlErrorCodes.FORBIDDEN, otherPeerResp.obj("error")?.int("code"))

        val errResp = MiniJson.parseObject(runtime.handleA2aJsonRpc("{bad"))
        assertEquals(-32700, errResp.obj("error")?.int("code"))
    }

    @Test
    fun codecsEncodeDottedToolNamesCoalesceUserTurnsAndHandleSseKeepAlives() {
        val tools = listOf(
            PiToolSpec("workspace.get_state", "Get state", jsonObject { put("type", "object") }),
            PiToolSpec("theme.set_ui_skin", "Set skin", jsonObject { put("type", "object") }),
        )
        val wireMap = PiAiProtocolCodec.buildWireToCanonicalMap(tools)
        val wirePattern = Regex("^[a-zA-Z0-9_-]{1,64}$")
        wireMap.keys.forEach { wire -> assertTrue("Wire name '$wire' must match OpenAI/Anthropic regex", wirePattern.matches(wire)) }

        val history = listOf(
            PiMessage.System("Sys"),
            PiMessage.User("Do two things"),
            PiMessage.Assistant(
                content = "",
                toolCalls = listOf(
                    PiToolCall("c1", "workspace.get_state", JsonObject()),
                    PiToolCall("c2", "theme.set_ui_skin", jsonObject { put("skin", "CYBER_HUD") }),
                ),
            ),
            PiMessage.ToolResult("c1", "workspace.get_state", """{"ok":true}"""),
            PiMessage.ToolResult("c2", "theme.set_ui_skin", """{"ok":true}"""),
            PiMessage.User("[Steer] also mute"),
        )
        val anth = PiAiProtocolCodec.buildAnthropicRequest(
            LlmEndpointConfig(provider = LlmProviderKind.ANTHROPIC, apiKey = "k"),
            history,
            tools,
        )
        val anthMsgs = anth.arr("messages")!!.items.map { it as JsonObject }
        // Must be user -> assistant -> single coalesced user (3 blocks: 2 tool_result + 1 text)
        assertEquals(3, anthMsgs.size)
        assertEquals("user", anthMsgs[2].str("role"))
        assertEquals(3, anthMsgs[2].arr("content")?.size)

        val gem = PiAiProtocolCodec.buildGeminiRequest(
            LlmEndpointConfig(provider = LlmProviderKind.GEMINI, apiKey = "k"),
            history,
            tools,
        )
        val gemContents = gem.arr("contents")!!.items.map { it as JsonObject }
        assertEquals(3, gemContents.size)
        assertEquals("user", gemContents[2].str("role"))
        assertEquals(3, gemContents[2].arr("parts")?.size)

        // OpenAI SSE: empty `data:` keep-alive MUST NOT break before tool_calls!
        val sseLines = ArrayDeque(
            listOf(
                ": keepalive",
                "data:",
                "",
                """data: {"choices":[{"delta":{"content":"Hi "}}]}""",
                "",
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"tc1","function":{"name":"theme__set_ui_skin","arguments":"{\"skin\":"}}]}}]}""",
                "",
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"CYBER_HUD\"}"}}]},"finish_reason":"tool_calls"}]}""",
                "",
                "data: [DONE]",
            ),
        )
        val streamed = StringBuilder()
        val sseResult = PiAiProtocolCodec.parseOpenAiSseLines(
            readLine = { if (sseLines.isEmpty()) null else sseLines.removeFirst() },
            abortFlag = AtomicBoolean(false),
            wireToCanonical = wireMap,
            onTextDelta = { streamed.append(it) },
        )
        assertEquals("Hi ", streamed.toString())
        assertEquals(1, sseResult.toolCalls.size)
        assertEquals("theme.set_ui_skin", sseResult.toolCalls[0].name)
        assertEquals("CYBER_HUD", sseResult.toolCalls[0].arguments.str("skin"))

        // Deeply nested JSON rejected cleanly instead of StackOverflowError.
        val deep = "[".repeat(80) + "]".repeat(80)
        var depthRejected = false
        try {
            MiniJson.parse(deep)
        } catch (_: JsonParseException) {
            depthRejected = true
        }
        assertTrue(depthRejected)
    }

    @Test
    fun midToolAbortPreservesToolResultPairingInHistory() {
        lateinit var runtime: PiAgentRuntime
        val fakeClient = object : PiAiClient {
            override fun complete(
                config: LlmEndpointConfig,
                messages: List<PiMessage>,
                tools: List<PiToolSpec>,
                abortFlag: AtomicBoolean,
                onTextDelta: (String) -> Unit,
            ): PiAiTurnResult = PiAiTurnResult(
                text = "",
                toolCalls = listOf(
                    PiToolCall("c1", "first", JsonObject()),
                    PiToolCall("c2", "second", JsonObject()),
                ),
                finishReason = "tool_calls",
            )
        }
        val firstTool = object : PiAgentTool {
            override val spec = PiToolSpec("first", "first", jsonObject { put("type", "object") })
            override fun execute(args: JsonObject): PiToolOutput {
                runtime.abort()
                return PiToolOutput("""{"ok":true}""", "first ran")
            }
        }
        val secondTool = object : PiAgentTool {
            override val spec = PiToolSpec("second", "second", jsonObject { put("type", "object") })
            override fun execute(args: JsonObject): PiToolOutput = PiToolOutput("""{"ok":true}""", "second ran")
        }
        runtime = PiAgentRuntime(
            initialConfig = PiAgentConfig(llmConfig = LlmEndpointConfig(apiKey = "sk-test")),
            aiClient = fakeClient,
            toolProvider = { listOf(firstTool, secondTool) },
        )
        val res = runtime.runTurn("run both")
        assertTrue(res is PiAgentEvent.Aborted)
        val toolResults = runtime.snapshotHistory().filterIsInstance<PiMessage.ToolResult>()
        assertEquals(2, toolResults.size)
        assertEquals("c2", toolResults[1].toolCallId)
        assertTrue(toolResults[1].isError)
    }

    @Test
    fun reasoningEffortSerializesAcrossProvidersAndFiltersSseReasoningDeltas() {
        val msgs = listOf(PiMessage.User("帮我切到深色主题"))
        val tools = listOf(
            PiToolSpec("theme.set_ui_skin", "Set skin", jsonObject { put("type", "object") }),
        )
        val wireMap = PiAiProtocolCodec.buildWireToCanonicalMap(tools)

        // OpenAI-compatible: reasoning_effort present for MEDIUM, omitted for OFF
        val openAiMed = PiAiProtocolCodec.buildOpenAiRequest(
            LlmEndpointConfig(
                provider = LlmProviderKind.OPENAI_COMPATIBLE,
                model = "deepseek-v4.1-flash",
                reasoningEffort = LlmReasoningEffort.MEDIUM,
            ),
            msgs,
            tools,
        )
        assertEquals("medium", openAiMed.str("reasoning_effort"))

        val openAiOff = PiAiProtocolCodec.buildOpenAiRequest(
            LlmEndpointConfig(
                provider = LlmProviderKind.OPENAI_COMPATIBLE,
                model = "deepseek-v4.1-flash",
                reasoningEffort = LlmReasoningEffort.OFF,
            ),
            msgs,
            tools,
        )
        assertEquals(null, openAiOff.str("reasoning_effort"))

        // Anthropic: adaptive thinking + output_config.effort for MEDIUM, temperature omitted
        val anthMed = PiAiProtocolCodec.buildAnthropicRequest(
            LlmEndpointConfig(
                provider = LlmProviderKind.ANTHROPIC,
                model = "deepseek-v4.1-flash",
                reasoningEffort = LlmReasoningEffort.MEDIUM,
            ),
            msgs,
            tools,
        )
        assertEquals("adaptive", anthMed.obj("thinking")?.str("type"))
        assertEquals("medium", anthMed.obj("output_config")?.str("effort"))
        assertEquals(null, anthMed["temperature"])

        val anthOff = PiAiProtocolCodec.buildAnthropicRequest(
            LlmEndpointConfig(
                provider = LlmProviderKind.ANTHROPIC,
                model = "claude-sonnet-4-20250514",
                reasoningEffort = LlmReasoningEffort.OFF,
            ),
            msgs,
            tools,
        )
        assertEquals(null, anthOff.obj("thinking"))
        assertTrue(anthOff["temperature"] != null)

        // Gemini 2.5 uses thinkingBudget; Gemini 3 uses thinkingLevel; thought parts are excluded from text!
        val gem25High = PiAiProtocolCodec.buildGeminiRequest(
            LlmEndpointConfig(
                provider = LlmProviderKind.GEMINI,
                model = "gemini-2.5-flash",
                reasoningEffort = LlmReasoningEffort.HIGH,
            ),
            msgs,
            tools,
        )
        assertEquals(8192, gem25High.obj("generationConfig")?.obj("thinkingConfig")?.int("thinkingBudget"))

        val gem3Med = PiAiProtocolCodec.buildGeminiRequest(
            LlmEndpointConfig(
                provider = LlmProviderKind.GEMINI,
                model = "gemini-3.0-flash",
                reasoningEffort = LlmReasoningEffort.MEDIUM,
            ),
            msgs,
            tools,
        )
        assertEquals("MEDIUM", gem3Med.obj("generationConfig")?.obj("thinkingConfig")?.str("thinkingLevel"))

        val gemThoughtParsed = PiAiProtocolCodec.parseGeminiResponse(
            """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"Internal scratchpad"},{"text":"好嘞，已经切换啦"}]}}]}""",
        )
        assertEquals("好嘞，已经切换啦", gemThoughtParsed.text)

        // Default config keeps reasoningEffort OFF so non-reasoning models (gpt-4o-mini) never 400.
        assertEquals(LlmReasoningEffort.OFF, LlmEndpointConfig().reasoningEffort)
        assertFalse(LlmEndpointConfig(baseUrl = "http://localhost.evil.com/v1").isLocalBaseUrl())
        assertTrue(LlmEndpointConfig(baseUrl = "http://127.0.0.1:18080/v1").isLocalBaseUrl())

        // DeepSeek V4.1 Flash SSE stream: reasoning deltas must NEVER leak into spoken text!
        val sseLines = ArrayDeque(
            listOf(
                """data: {"choices":[{"index":0,"delta":{"reasoning":"Internal thinking","reasoning_content":"Internal thinking"}}]}""",
                "",
                """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_ds1","function":{"name":"theme__set_ui_skin","arguments":"{\"skin\":"}}]}}]}""",
                "",
                """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"name":null,"arguments":"\"MIDNIGHT_CINEMA\"}"}}]}}]}""",
                "",
                """data: {"choices":[{"index":0,"finish_reason":"tool_calls","delta":{}}]}""",
                "",
                "data: [DONE]",
                ": astergate-usage {\"total_tokens\":351}",
            ),
        )
        val emitted = StringBuilder()
        val parsed = PiAiProtocolCodec.parseOpenAiSseLines(
            readLine = { if (sseLines.isEmpty()) null else sseLines.removeFirst() },
            abortFlag = AtomicBoolean(false),
            wireToCanonical = wireMap,
            onTextDelta = { emitted.append(it) },
        )
        assertEquals("", emitted.toString())
        assertEquals("", parsed.text)
        assertEquals(1, parsed.toolCalls.size)
        assertEquals("theme.set_ui_skin", parsed.toolCalls[0].name)
        assertEquals("MIDNIGHT_CINEMA", parsed.toolCalls[0].arguments.str("skin"))
    }

    @Test
    fun spokenSpeechRewriterForcesReasoningOffAndBypassesShortReplies() {
        var seenEffort: LlmReasoningEffort? = null
        var calls = 0
        val fakeClient = object : PiAiClient {
            override fun complete(
                config: LlmEndpointConfig,
                messages: List<PiMessage>,
                tools: List<PiToolSpec>,
                abortFlag: AtomicBoolean,
                onTextDelta: (String) -> Unit,
            ): PiAiTurnResult {
                calls++
                seenEffort = config.reasoningEffort
                return PiAiTurnResult(text = "查到啦，DeepSeek 最新版速度很快，支持多步工具调用哦。")
            }
        }
        val rewriter = SpokenSpeechRewriter(fakeClient)
        val mediumCfg = LlmEndpointConfig(
            baseUrl = "http://127.0.0.1:18080/v1",
            apiKey = "sk-test",
            model = "deepseek-v4.1-flash",
            reasoningEffort = LlmReasoningEffort.MEDIUM,
        )

        // Short crisp reply bypasses LLM completely (0 extra calls)
        val shortOut = rewriter.rewriteForSpeech("好嘞，已经切到巨幕影院啦。", mediumCfg, isZh = true)
        assertEquals("好嘞，已经切到巨幕影院啦。", shortOut)
        assertEquals(0, calls)

        // Structured markdown reply invokes fast rewriter with reasoningEffort forced to OFF
        val longMarkdown = "## 搜索结果\n1. **DeepSeek V4.1** (https://example.com) 支持高速工具调用\n2. `STREAM_WORKSTATION` 已就绪"
        val spoken = rewriter.rewriteForSpeech(longMarkdown, mediumCfg, isZh = true)
        assertEquals(1, calls)
        assertEquals(LlmReasoningEffort.OFF, seenEffort)
        assertEquals("查到啦，DeepSeek 最新版速度很快，支持多步工具调用哦。", spoken)

        val cleanedTable = rewriter.fallbackSanitize("| 技能 | 用途 |\n|---|---|\n| spatial | 控屏 |")
        assertTrue(!cleanedTable.contains("|"))
        assertTrue(!cleanedTable.contains("---"))
        assertTrue(cleanedTable.contains("技能"))
    }
}
