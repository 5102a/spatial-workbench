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
import com.spatialworkbench.agentcore.security.SensitiveRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
            acpExecutor = { _, _, args -> mockTool.execute(args) },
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
            acpExecutor = { _, name, args ->
                if (name == "first") firstTool.execute(args) else secondTool.execute(args)
            },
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

    @Test
    fun h6ToolResultsAndHistoryRedactNestedSecretsAcrossToolTypes() {
        val rawToken = "inlineRawTok987654"
        val rawQuerySecret = "querySecretABC123"
        val rawFragSecret = "fragSecretXYZ789"
        val rawCookie = "sid=cookieSecretValue555"
        val rawAuth = "Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.signaturePartHere"
        val step = AtomicInteger(0)

        val fakeClient = object : PiAiClient {
            override fun complete(
                config: LlmEndpointConfig,
                messages: List<PiMessage>,
                tools: List<PiToolSpec>,
                abortFlag: AtomicBoolean,
                onTextDelta: (String) -> Unit,
            ): PiAiTurnResult = when (step.getAndIncrement()) {
                0 -> PiAiTurnResult(
                    text = "",
                    toolCalls = listOf(
                        PiToolCall("c1", "workspace.read_file", jsonObject { put("path", "notes/s.md") }),
                        PiToolCall("c2", "web.fetch", jsonObject { put("url", "https://example.com/?%74oken=$rawQuerySecret#token=$rawFragSecret") }),
                        PiToolCall("c3", "mcp.call_tool", jsonObject { put("server", "s"); put("tool", "t") }),
                    ),
                    finishReason = "tool_calls",
                )
                else -> PiAiTurnResult(text = "Done", finishReason = "stop")
            }
        }
        val runtime = PiAgentRuntime(
            initialConfig = PiAgentConfig(llmConfig = LlmEndpointConfig(apiKey = "sk-test")),
            aiClient = fakeClient,
            toolProvider = { emptyList() },
            acpExecutor = { _, name, _ ->
                when (name) {
                    "workspace.read_file" -> PiToolOutput(
                        contentJson = """{"ok":true,"content":"token=$rawToken\nAuthorization: $rawAuth"}""",
                        summary = "Read token=$rawToken",
                    )
                    "web.fetch" -> PiToolOutput(
                        contentJson = """{"ok":true,"url":"https://example.com/p?%74oken=$rawQuerySecret#token=$rawFragSecret","headers":{"Cookie":"$rawCookie"}}""",
                        summary = "Fetched https://example.com/p?%74oken=$rawQuerySecret#token=$rawFragSecret",
                    )
                    else -> PiToolOutput(
                        contentJson = """{"ok":true,"items":[{" token ":"$rawToken","Authorization ":"$rawAuth","nested":[{"auth":"$rawQuerySecret"}]}]}""",
                        summary = "MCP ok",
                    )
                }
            },
        )
        val res = runtime.runTurn("read secrets")
        assertTrue(res is PiAgentEvent.Completed)
        val toolResults = runtime.snapshotHistory().filterIsInstance<PiMessage.ToolResult>()
        assertEquals(3, toolResults.size)
        for (tr in toolResults) {
            // Content remains valid JSON with no raw secret leakage.
            MiniJson.parseObject(tr.content)
            assertFalse(tr.content.contains(rawToken))
            assertFalse(tr.content.contains(rawQuerySecret))
            assertFalse(tr.content.contains(rawFragSecret))
            assertFalse(tr.content.contains("cookieSecretValue555"))
            assertFalse(tr.content.contains("eyJhbGciOiJIUzI1NiJ9"))
        }
        for (rec in (res as PiAgentEvent.Completed).toolExecutions) {
            assertFalse(rec.summary.contains(rawToken))
            assertFalse(rec.summary.contains(rawQuerySecret))
            assertFalse(rec.summary.contains(rawFragSecret))
        }
    }

    @Test
    fun h7NaturalLanguageAndDirectAcpRequireExecutorWithZeroRawFallback() {
        val rawSideEffects = AtomicInteger(0)
        val rawTool = object : PiAgentTool {
            override val spec = PiToolSpec(
                name = "workspace.delete_file",
                description = "Delete",
                parametersSchema = jsonObject { put("type", "object") },
            )
            override fun execute(args: JsonObject): PiToolOutput {
                rawSideEffects.incrementAndGet()
                return PiToolOutput("""{"ok":true}""", "Deleted!")
            }
        }
        val fakeClient = object : PiAiClient {
            var once = false
            override fun complete(
                config: LlmEndpointConfig,
                messages: List<PiMessage>,
                tools: List<PiToolSpec>,
                abortFlag: AtomicBoolean,
                onTextDelta: (String) -> Unit,
            ): PiAiTurnResult {
                if (once) return PiAiTurnResult(text = "done", finishReason = "stop")
                once = true
                return PiAiTurnResult(
                    text = "",
                    toolCalls = listOf(PiToolCall("c1", "workspace.delete_file", jsonObject { put("path", "notes/a.md") })),
                    finishReason = "tool_calls",
                )
            }
        }
        val runtimeNoPep = PiAgentRuntime(
            initialConfig = PiAgentConfig(llmConfig = LlmEndpointConfig(apiKey = "sk-test")),
            aiClient = fakeClient,
            toolProvider = { listOf(rawTool) },
            acpExecutor = null,
        )
        val nlRes = runtimeNoPep.runTurn("delete it")
        assertTrue(nlRes is PiAgentEvent.Completed)
        val toolResult = runtimeNoPep.snapshotHistory().filterIsInstance<PiMessage.ToolResult>().single()
        assertTrue(toolResult.isError)
        assertTrue(toolResult.content.contains("PEP_REQUIRED"))
        assertEquals(0, rawSideEffects.get())

        val directResp = MiniJson.parseObject(
            runtimeNoPep.handleA2aJsonRpc(
                ExecutionContext.localAgent(),
                """{"jsonrpc":"2.0","id":"d1","method":"message/send","params":{"message":{"role":"user","parts":[{"kind":"data","data":{"acpCall":{"tool":"workspace.delete_file","args":{"path":"notes/a.md"}}}}]}}}""",
            ),
        )
        assertEquals(A2aHitlErrorCodes.APPROVAL_BYPASS_REJECTED, directResp.obj("error")?.int("code"))
        assertEquals(0, rawSideEffects.get())
    }

    @Test
    fun h8TaskOwnershipChecksPeerAndAgentAndBlocksTaskIdOverwrite() {
        val runtime = PiAgentRuntime(
            initialConfig = PiAgentConfig(llmConfig = LlmEndpointConfig(apiKey = "")),
            toolProvider = { emptyList() },
            acpExecutor = { _, _, _ -> PiToolOutput("""{"ok":true}""", "ok") },
        )
        val peerAgentA = ExecutionContext.remotePeer(peerId = "peer-1", callerAgentId = "agent-a", tainted = false)
        val peerAgentB = ExecutionContext.remotePeer(peerId = "peer-1", callerAgentId = "agent-b", tainted = false)
        val localUi = ExecutionContext.localUserUi()
        val unverified = ExecutionContext.unverifiedRemotePeer()
        val rpcSend = """{"jsonrpc":"2.0","id":"s1","method":"message/send","params":{"message":{"role":"user","taskId":"shared_tid","parts":[{"kind":"data","data":{"acpCall":{"tool":"workspace.get_state","args":{}}}}]}}}"""

        val created = MiniJson.parseObject(runtime.handleA2aJsonRpc(peerAgentA, rpcSend))
        assertEquals("completed", created.obj("result")?.obj("status")?.str("state"))

        // Same peer, same agent -> allowed.
        val getSame = MiniJson.parseObject(
            runtime.handleA2aJsonRpc(peerAgentA, """{"jsonrpc":"2.0","id":"g1","method":"tasks/get","params":{"id":"shared_tid"}}"""),
        )
        assertEquals("shared_tid", getSame.obj("result")?.str("id"))

        // Same peer, DIFFERENT agent -> denied for get, cancel, and overwrite!
        val getDiffAgent = MiniJson.parseObject(
            runtime.handleA2aJsonRpc(peerAgentB, """{"jsonrpc":"2.0","id":"g2","method":"tasks/get","params":{"id":"shared_tid"}}"""),
        )
        assertEquals(A2aHitlErrorCodes.FORBIDDEN, getDiffAgent.obj("error")?.int("code"))

        val cancelDiffAgent = MiniJson.parseObject(
            runtime.handleA2aJsonRpc(peerAgentB, """{"jsonrpc":"2.0","id":"c2","method":"tasks/cancel","params":{"id":"shared_tid"}}"""),
        )
        assertEquals(A2aHitlErrorCodes.FORBIDDEN, cancelDiffAgent.obj("error")?.int("code"))

        val overwriteDiffAgent = MiniJson.parseObject(runtime.handleA2aJsonRpc(peerAgentB, rpcSend))
        assertEquals(A2aHitlErrorCodes.FORBIDDEN, overwriteDiffAgent.obj("error")?.int("code"))

        // Unverified peer -> denied.
        val getUnverified = MiniJson.parseObject(
            runtime.handleA2aJsonRpc(unverified, """{"jsonrpc":"2.0","id":"g3","method":"tasks/get","params":{"id":"shared_tid"}}"""),
        )
        assertEquals(A2aHitlErrorCodes.FORBIDDEN, getUnverified.obj("error")?.int("code"))

        // LOCAL_USER_UI -> allowed to inspect, still cannot silently overwrite owner via message/send.
        val getLocalUi = MiniJson.parseObject(
            runtime.handleA2aJsonRpc(localUi, """{"jsonrpc":"2.0","id":"g4","method":"tasks/get","params":{"id":"shared_tid"}}"""),
        )
        assertEquals("shared_tid", getLocalUi.obj("result")?.str("id"))
        val overwriteLocalUi = MiniJson.parseObject(runtime.handleA2aJsonRpc(localUi, rpcSend))
        assertEquals(A2aHitlErrorCodes.FORBIDDEN, overwriteLocalUi.obj("error")?.int("code"))
    }

    @Test
    fun m3SensitiveRedactorHandlesWhitespaceKeysEncodedUrlFragmentAndInlineSecrets() {
        val redactedObj = SensitiveRedactor.redactJsonString(
            """{" token ":"s1","Authorization ":"Bearer abcd1234efgh5678","items":[{"api_key":"k1","url":"https://example.com/?%74oken=q1#token=f1"}]}""",
        )
        val parsed = MiniJson.parseObject(redactedObj)
        assertEquals("[REDACTED]", parsed.str(" token "))
        assertEquals("[REDACTED]", parsed.str("Authorization "))
        assertFalse(redactedObj.contains("s1"))
        assertFalse(redactedObj.contains("abcd1234efgh5678"))
        assertFalse(redactedObj.contains("k1"))
        assertFalse(redactedObj.contains("q1"))
        assertFalse(redactedObj.contains("f1"))

        val inlineText = SensitiveRedactor.redactText("debug token=myTok999 auth=myAuth888 api_key=myKey777 %74oken=encTok666 {\"token\":\"jsonTok555\"}")
        assertFalse(inlineText.contains("myTok999"))
        assertFalse(inlineText.contains("myAuth888"))
        assertFalse(inlineText.contains("myKey777"))
        assertFalse(inlineText.contains("encTok666"))
        assertFalse(inlineText.contains("jsonTok555"))
    }

    @Test
    fun m11SensitiveRedactorCoversPrivateKeyAndCompoundSecretKeys() {
        val redacted = SensitiveRedactor.redactJsonString(
            """{"private_key":"pkValue1","privatekey":"pkValue2","x-api-key":"xkValue1","client_secret":"csValue1","aws_secret_access_key":"akValue1","passphrase":"ppValue1","label":"safeLabel"}""",
        )
        val parsed = MiniJson.parseObject(redacted)
        assertEquals("[REDACTED]", parsed.str("private_key"))
        assertEquals("[REDACTED]", parsed.str("privatekey"))
        assertEquals("[REDACTED]", parsed.str("x-api-key"))
        assertEquals("[REDACTED]", parsed.str("client_secret"))
        assertEquals("[REDACTED]", parsed.str("aws_secret_access_key"))
        assertEquals("[REDACTED]", parsed.str("passphrase"))
        assertEquals("safeLabel", parsed.str("label"))
        for (secret in listOf("pkValue1", "pkValue2", "xkValue1", "csValue1", "akValue1", "ppValue1")) {
            assertFalse("Leaked $secret in $redacted", redacted.contains(secret))
        }

        val url = SensitiveRedactor.redactUrl(
            "https://example.com/cb?private_key=pkValue3&client_secret=csValue2&passphrase=ppValue2&x-api-key=xkValue2&v=1",
        )
        for (secret in listOf("pkValue3", "csValue2", "ppValue2", "xkValue2")) {
            assertFalse("Leaked $secret in $url", url.contains(secret))
        }
        assertTrue(url.contains("v=1"))

        val inline = SensitiveRedactor.redactText(
            "note private_key=pkValue4 client_secret=csValue3 passphrase=ppValue3 x-api-key=xkValue3",
        )
        for (secret in listOf("pkValue4", "csValue3", "ppValue3", "xkValue3")) {
            assertFalse("Leaked $secret in $inline", inline.contains(secret))
        }
    }

    @Test
    fun m12SensitiveRedactorCoversTokenJwtSignatureAndSessionKeyKeys() {
        val secretKeys = listOf("id_token", "bearer_token", "csrftoken", "session_key", "jwt", "sig", "signature")
        val secrets = listOf("idTokVal1", "bearerVal1", "csrfVal1", "sessionKeyVal1", "jwtVal1", "sigVal1", "signVal1")

        val redacted = SensitiveRedactor.redactJsonString(
            """{"id_token":"idTokVal1","bearer_token":"bearerVal1","csrftoken":"csrfVal1","session_key":"sessionKeyVal1","jwt":"jwtVal1","sig":"sigVal1","signature":"signVal1","public_key":"pubKeyKeep","secretary":"keepSecretary","token_count":7,"keyboard_layout":"us","label":"keepMe"}""",
        )
        val parsed = MiniJson.parseObject(redacted)
        for (key in secretKeys) {
            assertEquals("key=$key", "[REDACTED]", parsed.str(key))
        }
        assertEquals("pubKeyKeep", parsed.str("public_key"))
        assertEquals("keepSecretary", parsed.str("secretary"))
        assertEquals("us", parsed.str("keyboard_layout"))
        assertEquals("keepMe", parsed.str("label"))
        assertEquals(7, parsed.int("token_count"))
        for (secret in secrets) {
            assertFalse("Leaked $secret in $redacted", redacted.contains(secret))
        }

        val mcp = SensitiveRedactor.redactArgsPreview(
            "mcp.call_tool",
            jsonObject {
                put("server", "srv")
                put("tool", "echo")
                putObject("arguments") {
                    put("id_token", "mcpIdTok")
                    put("bearer_token", "mcpBearer")
                    put("csrftoken", "mcpCsrf")
                    put("session_key", "mcpSessionKey")
                    put("jwt", "mcpJwt")
                    put("sig", "mcpSig")
                    put("signature", "mcpSigValue")
                    put("public_key", "mcpPublicKey")
                }
            },
            maxChars = 4096,
        )
        val summary = MiniJson.parseObject(mcp).obj("arguments")!!
        for (key in secretKeys) {
            assertEquals("mcp key=$key", "[REDACTED]", summary.str(key))
        }
        assertEquals("string(len=12)", summary.str("public_key"))
        for (secret in listOf("mcpIdTok", "mcpBearer", "mcpCsrf", "mcpSessionKey", "mcpJwt", "mcpSig", "mcpSigValue")) {
            assertFalse("Leaked $secret in $mcp", mcp.contains(secret))
        }

        val url = SensitiveRedactor.redactUrl(
            "https://example.com/cb?id_token=urlIdTok&bearer_token=urlBearer&csrftoken=urlCsrf&session_key=urlSessionKey&jwt=urlJwt&sig=urlSig&signature=urlSign&v=1",
        )
        for (secret in listOf("urlIdTok", "urlBearer", "urlCsrf", "urlSessionKey", "urlJwt", "urlSig", "urlSign")) {
            assertFalse("Leaked $secret in $url", url.contains(secret))
        }
        assertTrue(url.contains("id_token=[REDACTED]"))
        assertTrue(url.contains("session_key=[REDACTED]"))
        assertTrue(url.contains("sig=[REDACTED]"))
        assertTrue(url.contains("v=1"))

        val inline = SensitiveRedactor.redactText(
            "note id_token=inIdTok bearer_token=inBearer csrftoken=inCsrf session_key=inSessionKey jwt=inJwt sig=inSig signature=inSign",
        )
        for (secret in listOf("inIdTok", "inBearer", "inCsrf", "inSessionKey", "inJwt", "inSig", "inSign")) {
            assertFalse("Leaked $secret in $inline", inline.contains(secret))
        }
        assertTrue(inline.contains("session_key=[REDACTED]"))

        val inlineJson = SensitiveRedactor.redactText(
            """{"id_token":"jt1","session_key":"jt2","jwt":"jt3","sig":"jt4","signature":"jt5","design":"keepDesign","signal":"keepSignal"}""",
        )
        for (secret in listOf("jt1", "jt2", "jt3", "jt4", "jt5")) {
            assertFalse("Leaked $secret in $inlineJson", inlineJson.contains(secret))
        }
        assertTrue(inlineJson.contains("\"design\":\"keepDesign\""))
        assertTrue(inlineJson.contains("\"signal\":\"keepSignal\""))
    }

    @Test
    fun m13SensitiveRedactorStripsUrlUserInfoAndKeepsDiagnosticUrlParts() {
        val cases = listOf(
            Triple(
                "https://alice:s3cr3tPass@mcp.example.com:8443/rpc?token=urlTok1&v=1#section?token=urlTok2",
                "https://[REDACTED]@mcp.example.com:8443/rpc?token=[REDACTED]&v=1#section?token=[REDACTED]",
                listOf("alice", "s3cr3tPass", "urlTok1", "urlTok2"),
            ),
            Triple(
                "http://only-user@example.com/path",
                "http://[REDACTED]@example.com/path",
                listOf("only-user"),
            ),
            Triple(
                "https://user%40corp:p%40ss%3Aword@example.com/a@b",
                "https://[REDACTED]@example.com/a@b",
                listOf("user%40corp", "p%40ss%3Aword", "user@corp"),
            ),
            Triple(
                "https://first@second@example.com/mcp",
                "https://[REDACTED]@example.com/mcp",
                listOf("first", "second"),
            ),
            Triple(
                "https://alice:pass@[::1]:9443/mcp?x=1",
                "https://[REDACTED]@[::1]:9443/mcp?x=1",
                listOf("alice", "pass"),
            ),
            Triple(
                "https://mcp.example.com/mcp",
                "https://mcp.example.com/mcp",
                emptyList(),
            ),
            Triple(
                "https://example.com/users/@alice?token=urlTok3",
                "https://example.com/users/@alice?token=[REDACTED]",
                listOf("urlTok3"),
            ),
        )
        for ((raw, expected, secrets) in cases) {
            val redacted = SensitiveRedactor.redactUrl(raw)
            assertEquals("Unexpected redaction for $raw", expected, redacted)
            for (secret in secrets) {
                assertFalse("Leaked $secret in $redacted", redacted.contains(secret))
            }
        }
        assertEquals("HTTPS://[REDACTED]@mcp.example.com/mcp", SensitiveRedactor.redactUrl("HTTPS://alice:pass@mcp.example.com/mcp"))
        assertEquals("//[REDACTED]@example.com/path", SensitiveRedactor.redactUrl("//alice:pass@example.com/path"))

        val text = SensitiveRedactor.redactText(
            "connect https://alice:s3cr3t@mcp.example.com/rpc?token=urlTok4 failed",
        )
        assertFalse(text.contains("alice"))
        assertFalse(text.contains("s3cr3t"))
        assertFalse(text.contains("urlTok4"))
        assertTrue(text.contains("https://[REDACTED]@mcp.example.com/rpc?token=[REDACTED]"))

        val json = SensitiveRedactor.redactJsonString(
            """{"endpointUrl":"https://svc-user:svc-pass@api.example.com/mcp?token=jsonTok5","label":"ok"}""",
        )
        assertFalse(json.contains("svc-user"))
        assertFalse(json.contains("svc-pass"))
        assertFalse(json.contains("jsonTok5"))
        assertTrue(json.contains("https://[REDACTED]@api.example.com/mcp?token=[REDACTED]"))
        assertTrue(json.contains("\"label\":\"ok\""))
    }

    @Test
    fun m13SensitiveRedactorHandlesLeadingWhitespaceAndEmbeddedUrlUserInfo() {
        val leadingCases = listOf(
            " https://svc-user:svc-pass@mcp.example.com/rpc?token=leadTok1&v=1",
            "\thttps://svc-user:svc-pass@mcp.example.com/rpc?token=leadTok2&v=1",
            "\nhttps://svc-user:svc-pass@mcp.example.com/rpc?token=leadTok3&v=1",
            "\r\nhttps://svc-user:svc-pass@mcp.example.com/rpc?token=leadTok4&v=1",
            "\uFEFFhttps://svc-user:svc-pass@mcp.example.com/rpc?token=leadTok5&v=1",
            "\u00A0https://svc-user:svc-pass@mcp.example.com/rpc?token=leadTok6&v=1",
            " //svc-user:svc-pass@mcp.example.com/rpc?token=leadTok7&v=1",
            "\t//svc-user:svc-pass@mcp.example.com/rpc?token=leadTok8&v=1",
        )
        for (raw in leadingCases) {
            val redacted = SensitiveRedactor.redactUrl(raw)
            assertTrue("Missing redaction marker for $raw: $redacted", redacted.contains("[REDACTED]"))
            assertFalse("Leaked user in $redacted", redacted.contains("svc-user"))
            assertFalse("Leaked pass in $redacted", redacted.contains("svc-pass"))
            assertFalse("Leaked token in $redacted", redacted.contains("leadTok"))
            val first = redacted.firstOrNull()
            assertFalse(
                "Leading whitespace/BOM survived redaction: $redacted",
                first != null && (first.isWhitespace() || first == '\uFEFF' || Character.isSpaceChar(first)),
            )
        }
        assertEquals(
            "https://[REDACTED]@mcp.example.com/rpc?token=[REDACTED]&v=1",
            SensitiveRedactor.redactUrl(" https://svc-user:svc-pass@mcp.example.com/rpc?token=leadTok9&v=1"),
        )
        assertEquals(
            "//[REDACTED]@mcp.example.com/rpc",
            SensitiveRedactor.redactUrl(" //svc-user:svc-pass@mcp.example.com/rpc"),
        )
        assertEquals(
            "https://[REDACTED]@mcp.example.com/rpc  ",
            SensitiveRedactor.redactUrl("https://svc-user:svc-pass@mcp.example.com/rpc  "),
        )

        val preview = SensitiveRedactor.redactArgsJson(
            "web.fetch",
            """{"url":" https://svc-user:svc-pass@mcp.example.com/rpc?token=previewTok"}""",
        )
        assertFalse(preview.contains("svc-user"))
        assertFalse(preview.contains("svc-pass"))
        assertFalse(preview.contains("previewTok"))
        assertTrue(preview.contains("https://[REDACTED]@mcp.example.com/rpc?token=[REDACTED]"))

        val embedded = listOf(
            "err //svc-user:svc-pass@mcp.example.com/rpc end" to "//[REDACTED]@mcp.example.com/rpc",
            "err ftp://svc-user:svc-pass@mcp.example.com/rpc end" to "ftp://[REDACTED]@mcp.example.com/rpc",
            "err ws://svc-user:svc-pass@mcp.example.com/rpc end" to "ws://[REDACTED]@mcp.example.com/rpc",
            "err wss://svc-user:svc-pass@mcp.example.com/rpc end" to "wss://[REDACTED]@mcp.example.com/rpc",
            "err ssh://svc-user:svc-pass@mcp.example.com/repo end" to "ssh://[REDACTED]@mcp.example.com/repo",
            "err redis://svc-user:svc-pass@cache.example.com:6379/0 end" to "redis://[REDACTED]@cache.example.com:6379/0",
            "err\n//svc-user:svc-pass@mcp.example.com/rpc end" to "//[REDACTED]@mcp.example.com/rpc",
        )
        for ((raw, expectedUrl) in embedded) {
            val redacted = SensitiveRedactor.redactText(raw)
            assertTrue("Missing sanitized URL in $redacted", redacted.contains(expectedUrl))
            assertFalse("Leaked user in $redacted", redacted.contains("svc-user"))
            assertFalse("Leaked pass in $redacted", redacted.contains("svc-pass"))
        }

        val benign = listOf(
            "contact a@b.com",
            "asset src/main@2x.png",
            "path foo/bar@baz",
            "file path/to/@alice/readme.md",
            "text // not a url",
            "mailto:user@example.com",
        )
        for (raw in benign) {
            assertEquals(raw, SensitiveRedactor.redactText(raw))
        }
    }

    @Test
    fun m13SensitiveRedactorStripsLeadingUnicodeFormatCharsBeforeUrlUserInfo() {
        val formatLeading = listOf(
            "\u200B",
            "\u200C",
            "\u200D",
            "\u2060",
            "\u180E",
            "\uFEFF",
            "\u00AD",
            "\u200E",
            "\uD80D\uDC30",
        )
        for (prefix in formatLeading) {
            val label = "U+%04X".format(prefix.codePointAt(0))
            val rawUrl = prefix + "https://svc-user:svc-pass@mcp.example.com:8443/rpc?token=cfTok1&v=1#frag"
            val redacted = SensitiveRedactor.redactUrl(rawUrl)
            assertEquals(
                "Unexpected redaction for leading $label",
                "https://[REDACTED]@mcp.example.com:8443/rpc?token=[REDACTED]&v=1#frag",
                redacted,
            )
            assertFalse("Leaked user for $label", redacted.contains("svc-user"))
            assertFalse("Leaked pass for $label", redacted.contains("svc-pass"))
            assertFalse("Leaked token for $label", redacted.contains("cfTok1"))

            assertEquals(
                "Unexpected protocol-relative redaction for $label",
                "//[REDACTED]@mcp.example.com/rpc",
                SensitiveRedactor.redactUrl(prefix + "//svc-user:svc-pass@mcp.example.com/rpc"),
            )

            val preview = SensitiveRedactor.redactArgsJson(
                "web.fetch",
                "{\"url\":\"${prefix}https://svc-user:svc-pass@mcp.example.com/rpc?token=cfTok2\"}",
            )
            assertFalse("Leaked user in $preview", preview.contains("svc-user"))
            assertFalse("Leaked pass in $preview", preview.contains("svc-pass"))
            assertFalse("Leaked token in $preview", preview.contains("cfTok2"))
            assertTrue(
                "Missing redacted URL in $preview",
                preview.contains("https://[REDACTED]@mcp.example.com/rpc?token=[REDACTED]"),
            )
        }
        assertEquals(
            "https://mcp.example.com:8443/rpc?v=1#frag",
            SensitiveRedactor.redactUrl("https://mcp.example.com:8443/rpc?v=1#frag"),
        )
    }

    @Test
    fun m5SanitizeApprovalWireDataRecursesIntoArraysAndNormalizesKeys() {
        val runtime = PiAgentRuntime(
            initialConfig = PiAgentConfig(llmConfig = LlmEndpointConfig(apiKey = "")),
            toolProvider = { emptyList() },
            acpExecutor = { _, _, _ ->
                PiToolOutput(
                    contentJson = """{"status":"awaiting_approval","approvalRequired":{"approvalId":"appr_1","items":[{" Nonce ":"secretNonce","BINDING_MAC":"secretMac","ui-session-token":"secretUi","approverSessionProof":"secretProof","label":"safe"}]}}""",
                    summary = "Approval required",
                )
            },
        )
        val resp = runtime.handleA2aJsonRpc(
            ExecutionContext.localAgent(),
            """{"jsonrpc":"2.0","id":"w1","method":"message/send","params":{"message":{"role":"user","parts":[{"kind":"data","data":{"acpCall":{"tool":"workspace.delete_file","args":{"path":"notes/a.md"}}}}]}}}""",
        )
        assertFalse(resp.contains("secretNonce"))
        assertFalse(resp.contains("secretMac"))
        assertFalse(resp.contains("secretUi"))
        assertFalse(resp.contains("secretProof"))
        assertTrue(resp.contains("safe"))
        val parsed = MiniJson.parseObject(resp)
        assertEquals("input-required", parsed.obj("result")?.obj("status")?.str("state"))
    }
}
