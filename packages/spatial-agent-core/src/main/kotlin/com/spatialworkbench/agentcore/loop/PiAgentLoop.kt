package com.spatialworkbench.agentcore.loop

import com.spatialworkbench.agentcore.ai.HttpPiAiClient
import com.spatialworkbench.agentcore.ai.LlmEndpointConfig
import com.spatialworkbench.agentcore.ai.PiAiClient
import com.spatialworkbench.agentcore.ai.PiMessage
import com.spatialworkbench.agentcore.ai.PiToolSpec
import com.spatialworkbench.agentcore.json.JsonArray
import com.spatialworkbench.agentcore.json.JsonNull
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.JsonValue
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.security.A2aHitlErrorCodes
import com.spatialworkbench.agentcore.security.AcpToolNameNormalizer
import com.spatialworkbench.agentcore.security.CallerKind
import com.spatialworkbench.agentcore.security.ExecutionContext
import com.spatialworkbench.agentcore.security.SensitiveRedactor
import java.util.UUID
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Result returned by an invoked [PiAgentTool].
 */
data class PiToolOutput(
    val contentJson: String,
    val summary: String,
    val isError: Boolean = false,
)

interface PiAgentTool {
    val spec: PiToolSpec
    fun execute(args: JsonObject): PiToolOutput
}

data class PiToolExecutionRecord(
    val callId: String,
    val toolName: String,
    val argsJson: String,
    val summary: String,
    val isError: Boolean,
    val durationMs: Long,
)

sealed interface PiAgentEvent {
    data class TurnStart(val turnIndex: Int) : PiAgentEvent
    data class TextDelta(val delta: String) : PiAgentEvent
    data class ToolExecutionStart(
        val callId: String,
        val toolName: String,
        val argsJson: String,
    ) : PiAgentEvent
    data class ToolExecutionEnd(val record: PiToolExecutionRecord) : PiAgentEvent
    data class SteerInjected(val text: String) : PiAgentEvent
    data class TurnEnd(val turnIndex: Int) : PiAgentEvent
    data class Completed(
        val finalText: String,
        val toolExecutions: List<PiToolExecutionRecord>,
    ) : PiAgentEvent
    data class Aborted(val partialText: String) : PiAgentEvent
    data class Error(val message: String) : PiAgentEvent
}

data class PiAgentConfig(
    val agentId: String = "xinglan",
    val agentName: String = "星澜 · Nova",
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val maxTurns: Int = 8,
    val maxContextMessages: Int = 32,
    val llmConfig: LlmEndpointConfig = LlmEndpointConfig(),
    val a2aBaselineVersion: String = A2A_BASELINE,
) {
    companion object {
        const val A2A_BASELINE: String = "0.3.0"
        const val DEFAULT_SYSTEM_PROMPT =
            "你是「星澜（Nova）」，运行在 Pico Space Pro 空间工作台中的专业语音智能助手。" +
                "语气自然、清晰、干练、平和，像真人播音助手自然交流，不要装可爱、不要堆砌语气词。" +
                "你自动跟随用户的中文或英文交流，拥有以下安全沙箱内的完整能力工具：" +
                "1）空间操控 ACP（布局、主屏、翼屏与弧度、界面主题、全景环境、MR 透视、交互模式、PC 串流、巨幕影院、撤销）；" +
                "2）实时联网搜索与网页正文读取（web.search / web.fetch），遇到最新资讯、天气、技术资料或需要查证的事实主动搜索和核验；" +
                "3）安全沙箱工作区文件读写（workspace.list_files / workspace.read_file / workspace.write_file / workspace.delete_file），可在应用专属工作区内保存/读取/更新笔记、摘要、待办和自定义技能文档；" +
                "4）本地子智能体并行调研（agent.spawn_subagent），复杂对比或调研任务可拆分并行处理；" +
                "5）AetherDesk A2A 跨设备智能体协作（a2a.discover_agents / a2a.send_task / a2a.get_or_cancel_task），发现并派发任务给电脑端的 Codex、Claude、AGY 等远端智能体；" +
                "6）MCP 工具与 Skill 技能体系（mcp.list_servers / mcp.call_tool / skills.list / skills.load）。" +
                "原则：先执行对应工具再简明汇报结果，绝不编造未执行的工具返回值。"
    }
}

/**
 * Minimalist Pi-Core (`pi-agent-core`) native Kotlin agent loop:
 * - Multi-turn LLM + tool-calling execution with valid tool-call/result history invariants
 * - Fine-grained reactive lifecycle events
 * - Mid-run `steer()` redirection (ideal for voice interruption) & active-socket `abort()`
 * - Context window pruning (`transformContext`) that never wipes an in-progress turn
 * - Isolated inbound A2A JSON-RPC 2.0 entrypoint (`handleA2aJsonRpc`) with scoped task cancellation
 */
class PiAgentRuntime(
    initialConfig: PiAgentConfig = PiAgentConfig(),
    private val aiClient: PiAiClient = HttpPiAiClient(),
    private val toolProvider: () -> List<PiAgentTool>,
    private val acpExecutor: ((ExecutionContext, String, JsonObject) -> PiToolOutput)? = null,
    private val visibleToolsProvider: ((ExecutionContext) -> List<PiAgentTool>)? = null,
    private val onTaskCanceled: ((String) -> Unit)? = null,
    private val taintSourceTools: Set<String> = DEFAULT_TAINT_SOURCE_TOOLS,
) {
    private data class RecordedA2aTask(
        val ownerPeerId: String,
        val ownerAgentId: String,
        val ownerUnverified: Boolean,
        val taskObj: JsonObject,
    )

    @Volatile
    private var config: PiAgentConfig = initialConfig

    private val historyLock = Any()
    private val history = ArrayList<PiMessage>()
    private val steerQueue = ConcurrentLinkedQueue<String>()
    private val abortFlag = AtomicBoolean(false)
    private val runningFlag = AtomicBoolean(false)

    private val tasksLock = Any()
    private val recordedTasks = LinkedHashMap<String, RecordedA2aTask>()
    private val activeA2aAbortFlags = ConcurrentHashMap<String, AtomicBoolean>()

    fun currentConfig(): PiAgentConfig = config

    fun updateConfig(transform: (PiAgentConfig) -> PiAgentConfig): PiAgentConfig {
        val next = transform(config)
        config = next
        return next
    }

    fun isRunning(): Boolean = runningFlag.get()

    fun snapshotHistory(): List<PiMessage> = synchronized(historyLock) { history.toList() }

    fun clearHistory() {
        synchronized(historyLock) { history.clear() }
    }

    /**
     * Pi-style mid-run steering: injects a corrective user instruction picked up before the
     * next LLM turn inside an active local voice/text loop.
     */
    fun steer(instruction: String) {
        val trimmed = instruction.trim()
        if (trimmed.isNotEmpty()) {
            steerQueue.add(trimmed)
        }
    }

    fun abort() {
        abortFlag.set(true)
        aiClient.abortRequest(abortFlag)
    }

    /**
     * Execute one full local agentic conversation turn synchronously (call on IO/worker thread).
     */
    fun runTurn(
        userInput: String,
        ctx: ExecutionContext = ExecutionContext.localAgent(callerAgentId = config.agentId),
        onEvent: (PiAgentEvent) -> Unit = {},
    ): PiAgentEvent {
        val prompt = userInput.trim()
        if (prompt.isEmpty()) {
            val err = PiAgentEvent.Error("Empty prompt")
            onEvent(err)
            return err
        }
        if (!runningFlag.compareAndSet(false, true)) {
            steer(prompt)
            val steered = PiAgentEvent.SteerInjected(prompt)
            onEvent(steered)
            return steered
        }

        abortFlag.set(false)
        steerQueue.clear()
        val activeConfig = config

        synchronized(historyLock) {
            pruneHistoryBeforeNewTurnLocked(activeConfig.maxContextMessages)
            history.add(PiMessage.User(prompt))
        }

        try {
            return executeLoopOnHistory(
                activeConfig = activeConfig,
                targetHistory = history,
                useHistoryLock = true,
                runAbortFlag = abortFlag,
                allowSteering = true,
                initialCtx = ctx,
                onEvent = onEvent,
            )
        } finally {
            runningFlag.set(false)
        }
    }

    /**
     * Convenience overload preserving 2-arg call shape `runTurn(prompt) { event -> ... }`.
     */
    fun runTurn(
        userInput: String,
        onEvent: (PiAgentEvent) -> Unit,
    ): PiAgentEvent = runTurn(
        userInput = userInput,
        ctx = ExecutionContext.localAgent(callerAgentId = config.agentId),
        onEvent = onEvent,
    )

    /**
     * Fail-closed legacy entrypoint for callers that have not yet wired verified peer metadata.
     * Always treats the caller as [ExecutionContext.unverifiedRemotePeer] (read-only T0 only).
     */
    fun handleA2aJsonRpc(
        rawJsonRpc: String,
        onEvent: (PiAgentEvent) -> Unit = {},
    ): String = handleA2aJsonRpc(
        ctx = ExecutionContext.unverifiedRemotePeer(),
        rawJsonRpc = rawJsonRpc,
        onEvent = onEvent,
    )

    /**
     * Handle an inbound A2A JSON-RPC 2.0 request (`message/send`, `message/stream`, `tasks/get`,
     * `tasks/cancel`) received from AetherDesk A2A Hub under a server-constructed [ctx].
     *
     * Security guarantees:
     * - Direct `data.acpCall` NEVER bypasses the PEP (`acpExecutor`); fails closed if unset.
     * - Every recorded task is bound to `ownerPeerId` / `ownerAgentId`; cross-owner `tasks/get`
     *   and `tasks/cancel` are rejected with `-32003`.
     * - `tasks/cancel` notifies [onTaskCanceled] so linked pending/approved HITL requests are canceled.
     * - `awaiting_approval` envelopes map to A2A task state `"input-required"` with secrets stripped.
     */
    fun handleA2aJsonRpc(
        ctx: ExecutionContext,
        rawJsonRpc: String,
        onEvent: (PiAgentEvent) -> Unit = {},
    ): String {
        val req = runCatching { MiniJson.parseObject(rawJsonRpc) }.getOrElse { err ->
            return jsonRpcError(JsonNull, -32700, "Invalid JSON-RPC 2.0 payload: ${err.message}")
        }
        val reqId = req["id"] ?: JsonNull
        val method = req.str("method").orEmpty()
        val params = req.obj("params") ?: JsonObject()

        return when (method) {
            "tasks/get" -> {
                val tid = params.str("id") ?: params.str("taskId").orEmpty()
                val found = synchronized(tasksLock) { recordedTasks[tid] }
                    ?: return jsonRpcError(reqId, -32002, "Task '$tid' not found")
                if (!isAuthorizedForTask(ctx, found)) {
                    return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Access denied for task '$tid'")
                }
                jsonRpcOk(reqId, found.taskObj)
            }
            "tasks/cancel" -> {
                val tid = params.str("id") ?: params.str("taskId").orEmpty()
                val existing = synchronized(tasksLock) { recordedTasks[tid] }
                    ?: return jsonRpcError(reqId, -32002, "Task '$tid' not found")
                if (!isAuthorizedForTask(ctx, existing)) {
                    return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Access denied for task '$tid'")
                }
                // Cancel linked HITL requests first. If the security audit sink is unavailable,
                // cancelForTask throws and we must keep the task active instead of fabricating success.
                try {
                    onTaskCanceled?.invoke(tid)
                } catch (err: Throwable) {
                    val safeErr = SensitiveRedactor.redactText(
                        err.message ?: "AUDIT_WRITE_FAILED",
                        256,
                    )
                    return jsonRpcError(
                        reqId,
                        A2aHitlErrorCodes.AUDIT_SINK_UNAVAILABLE,
                        safeErr.ifBlank { "AUDIT_WRITE_FAILED" },
                        jsonObject {
                            put("status", "error")
                            put("error", "AUDIT_WRITE_FAILED")
                            put("taskId", tid)
                        },
                    )
                }
                // Only abort this specific A2A task (never kill an active local voice run or sibling A2A task).
                activeA2aAbortFlags[tid]?.let { taskAbort ->
                    taskAbort.set(true)
                    aiClient.abortRequest(taskAbort)
                }
                val canceled = buildA2aTaskObject(
                    taskId = tid,
                    contextId = existing.taskObj.str("contextId").orEmpty(),
                    state = "canceled",
                    agentText = "Task canceled by caller",
                )
                val storedCancel = storeTask(
                    taskId = tid,
                    ownerPeerId = existing.ownerPeerId,
                    ownerAgentId = existing.ownerAgentId,
                    ownerUnverified = existing.ownerUnverified,
                    taskObj = canceled,
                )
                if (!storedCancel) {
                    return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Task '$tid' owner changed")
                }
                jsonRpcOk(reqId, canceled)
            }
            "message/send", "message/stream" -> {
                val message = params.obj("message")
                    ?: return jsonRpcError(reqId, -32602, "Missing params.message")
                val parts = message.arr("parts")?.items
                    ?: return jsonRpcError(reqId, -32602, "Missing params.message.parts")
                val taskId = message.str("taskId")
                    ?: params.str("taskId")
                    ?: "task_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val contextId = message.str("contextId")
                    ?: params.str("contextId")
                    ?: "ctx_${taskId.takeLast(8)}"

                // Prevent callers from overwriting another peer's existing task by reusing its taskId.
                val colliding = synchronized(tasksLock) { recordedTasks[taskId] }
                if (colliding != null && !isAuthorizedForTask(ctx, colliding)) {
                    return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Task ID '$taskId' belongs to another caller")
                }
                val taskCtx = ctx.copy(taskId = taskId, contextId = contextId)

                // Fast path: direct structured ACP call (`kind: "data"`, `data.acpCall`).
                // MUST ALWAYS flow through `acpExecutor` (the PEP); never call tool.execute() directly.
                val directAcpCall = extractDirectAcpCall(parts)
                if (directAcpCall != null) {
                    val (rawToolName, toolArgs) = directAcpCall
                    val canonicalTool = AcpToolNameNormalizer.normalize(rawToolName)
                        ?: return jsonRpcError(
                            reqId,
                            A2aHitlErrorCodes.APPROVAL_BYPASS_REJECTED,
                            "Invalid ACP tool name",
                        )
                    val executor = acpExecutor
                        ?: return jsonRpcError(
                            reqId,
                            A2aHitlErrorCodes.APPROVAL_BYPASS_REJECTED,
                            "ACP_EXECUTOR_NOT_CONFIGURED",
                        )
                    val storedWorking = storeTask(
                        taskId = taskId,
                        ownerPeerId = taskCtx.callerPeerId,
                        ownerAgentId = taskCtx.callerAgentId,
                        ownerUnverified = taskCtx.isUnverifiedPeer,
                        taskObj = buildA2aTaskObject(taskId, contextId, "working", "Executing ACP $canonicalTool..."),
                    )
                    if (!storedWorking) {
                        return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Task ID '$taskId' belongs to another caller")
                    }
                    val output = runCatching { executor(taskCtx, canonicalTool, toolArgs) }.getOrElse { err ->
                        val safeErr = SensitiveRedactor.redactText(err.message ?: err.javaClass.simpleName, 256)
                        PiToolOutput(
                            contentJson = jsonObject {
                                put("ok", false)
                                put("status", "error")
                                put("error", safeErr)
                            }.stringify(),
                            summary = "ACP tool '$canonicalTool' failed: $safeErr",
                            isError = true,
                        )
                    }
                    val safeOutputContent = SensitiveRedactor.redactJsonString(output.contentJson)
                    val parsedData = runCatching { MiniJson.parse(safeOutputContent) }.getOrNull()
                    val parsedObj = parsedData as? JsonObject
                    val statusField = parsedObj?.str("status").orEmpty()
                    val safeData = parsedData?.let { sanitizeApprovalWireValue(it) }

                    if (statusField == "awaiting_approval") {
                        val awaitingTask = buildA2aTaskObject(
                            taskId = taskId,
                            contextId = contextId,
                            state = "input-required",
                            agentText = SensitiveRedactor.redactText(output.summary),
                            dataJson = safeData,
                        )
                        val storedAwaiting = storeTask(
                            taskId,
                            taskCtx.callerPeerId,
                            taskCtx.callerAgentId,
                            taskCtx.isUnverifiedPeer,
                            awaitingTask,
                        )
                        if (!storedAwaiting) {
                            return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Task ID '$taskId' belongs to another caller")
                        }
                        return jsonRpcOk(reqId, awaitingTask)
                    }

                    val taskState = if (output.isError) "failed" else "completed"
                    val taskObj = buildA2aTaskObject(
                        taskId = taskId,
                        contextId = contextId,
                        state = taskState,
                        agentText = SensitiveRedactor.redactText(output.summary),
                        dataJson = safeData,
                    )
                    val storedFinal = storeTask(
                        taskId,
                        taskCtx.callerPeerId,
                        taskCtx.callerAgentId,
                        taskCtx.isUnverifiedPeer,
                        taskObj,
                    )
                    if (!storedFinal) {
                        return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Task ID '$taskId' belongs to another caller")
                    }
                    if (output.isError) {
                        val errCode = parsedObj?.str("error")
                        val rpcCode = A2aHitlErrorCodes.forPolicyOrApprovalError(errCode)
                        return jsonRpcError(
                            id = reqId,
                            code = rpcCode,
                            message = SensitiveRedactor.redactText(errCode ?: output.summary, 256),
                            data = taskObj,
                        )
                    }
                    return jsonRpcOk(reqId, taskObj)
                }

                // Natural-language path: isolated ephemeral context (never collides with local voice run).
                val textPrompt = parts.mapNotNull { part ->
                    val obj = part as? JsonObject ?: return@mapNotNull null
                    val kind = obj.str("kind") ?: obj.str("type")
                    if (kind == "text") obj.str("text") else null
                }.joinToString("\n").trim()

                if (textPrompt.isEmpty()) {
                    return jsonRpcError(reqId, -32602, "No text or acpCall part in message")
                }

                val storedNatural = storeTask(
                    taskId = taskId,
                    ownerPeerId = taskCtx.callerPeerId,
                    ownerAgentId = taskCtx.callerAgentId,
                    ownerUnverified = taskCtx.isUnverifiedPeer,
                    taskObj = buildA2aTaskObject(taskId, contextId, "working", "Processing remote A2A task..."),
                )
                if (!storedNatural) {
                    return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Task ID '$taskId' belongs to another caller")
                }
                val taskAbortFlag = AtomicBoolean(false)
                activeA2aAbortFlags[taskId] = taskAbortFlag
                val pendingApprovalsOut = ArrayList<JsonObject>()
                val finalEvent = try {
                    val isolatedHistory = ArrayList<PiMessage>().apply {
                        add(PiMessage.User(textPrompt))
                    }
                    executeLoopOnHistory(
                        activeConfig = config,
                        targetHistory = isolatedHistory,
                        useHistoryLock = false,
                        runAbortFlag = taskAbortFlag,
                        allowSteering = false,
                        initialCtx = taskCtx,
                        onApprovalRequired = { pendingApprovalsOut += it },
                        onEvent = onEvent,
                    )
                } finally {
                    activeA2aAbortFlags.remove(taskId, taskAbortFlag)
                }

                val (state, reply, dataJson) = when {
                    pendingApprovalsOut.isNotEmpty() -> {
                        val approvalPayload = jsonObject {
                            put("status", "awaiting_approval")
                            put("error", "APPROVAL_REQUIRED")
                            put("approvalRequired", sanitizeApprovalWireData(pendingApprovalsOut.first()))
                        }
                        Triple("input-required", "Approval required on host UI", approvalPayload as JsonValue)
                    }
                    finalEvent is PiAgentEvent.Completed -> Triple("completed", finalEvent.finalText, null)
                    finalEvent is PiAgentEvent.Aborted -> Triple("canceled", finalEvent.partialText.ifBlank { "Aborted" }, null)
                    finalEvent is PiAgentEvent.Error -> Triple("failed", finalEvent.message, null)
                    else -> Triple("completed", "Done", null)
                }
                val taskObj = buildA2aTaskObject(
                    taskId = taskId,
                    contextId = contextId,
                    state = state,
                    agentText = SensitiveRedactor.redactText(reply, 2_000),
                    dataJson = dataJson,
                )
                val storedNaturalFinal = storeTask(
                    taskId,
                    taskCtx.callerPeerId,
                    taskCtx.callerAgentId,
                    taskCtx.isUnverifiedPeer,
                    taskObj,
                )
                if (!storedNaturalFinal) {
                    return jsonRpcError(reqId, A2aHitlErrorCodes.FORBIDDEN, "Task ID '$taskId' belongs to another caller")
                }
                jsonRpcOk(reqId, taskObj)
            }
            else -> jsonRpcError(reqId, -32601, "Unsupported A2A method '$method'")
        }
    }

    private fun executeLoopOnHistory(
        activeConfig: PiAgentConfig,
        targetHistory: MutableList<PiMessage>,
        useHistoryLock: Boolean,
        runAbortFlag: AtomicBoolean,
        allowSteering: Boolean,
        initialCtx: ExecutionContext,
        onApprovalRequired: (JsonObject) -> Unit = {},
        onEvent: (PiAgentEvent) -> Unit,
    ): PiAgentEvent {
        fun <T> withHist(block: (MutableList<PiMessage>) -> T): T =
            if (useHistoryLock) synchronized(historyLock) { block(targetHistory) } else block(targetHistory)

        val allTools = when {
            acpExecutor == null -> emptyList()
            visibleToolsProvider != null -> visibleToolsProvider.invoke(initialCtx)
            else -> toolProvider()
        }
        val toolSpecs = allTools.map { it.spec }
        val executions = ArrayList<PiToolExecutionRecord>()
        var lastText = ""
        var sessionTainted = initialCtx.tainted

        try {
            val maxTurns = activeConfig.maxTurns.coerceIn(1, 20)
            for (turn in 1..maxTurns) {
                if (runAbortFlag.get()) {
                    val aborted = PiAgentEvent.Aborted(lastText)
                    onEvent(aborted)
                    return aborted
                }

                if (allowSteering) {
                    while (true) {
                        val steerText = steerQueue.poll() ?: break
                        withHist { it.add(PiMessage.User("[Steer] $steerText")) }
                        onEvent(PiAgentEvent.SteerInjected(steerText))
                    }
                }

                onEvent(PiAgentEvent.TurnStart(turn))
                var turnStreamText = ""
                val promptMessages = buildContextMessages(activeConfig, withHist { it.toList() })
                val turnResult = aiClient.complete(
                    config = activeConfig.llmConfig,
                    messages = promptMessages,
                    tools = toolSpecs,
                    abortFlag = runAbortFlag,
                    onTextDelta = { delta ->
                        turnStreamText += delta
                        lastText = turnStreamText
                        onEvent(PiAgentEvent.TextDelta(delta))
                    },
                )

                if (runAbortFlag.get() || turnResult.finishReason == "aborted") {
                    val aborted = PiAgentEvent.Aborted(turnResult.text.ifEmpty { lastText })
                    onEvent(aborted)
                    return aborted
                }

                val assistantText = turnResult.text
                if (assistantText.isNotEmpty()) {
                    lastText = assistantText
                }
                withHist {
                    it.add(
                        PiMessage.Assistant(
                            content = assistantText,
                            toolCalls = turnResult.toolCalls,
                        ),
                    )
                }

                if (turnResult.toolCalls.isEmpty()) {
                    onEvent(PiAgentEvent.TurnEnd(turn))
                    val completed = PiAgentEvent.Completed(
                        finalText = assistantText.ifBlank { lastText },
                        toolExecutions = executions.toList(),
                    )
                    onEvent(completed)
                    return completed
                }

                var abortedMidTools = false
                for (call in turnResult.toolCalls) {
                    if (runAbortFlag.get()) {
                        // Preserve valid history: every Assistant toolCall MUST have a paired ToolResult.
                        withHist {
                            it.add(
                                PiMessage.ToolResult(
                                    toolCallId = call.id,
                                    toolName = call.name,
                                    content = jsonObject {
                                        put("ok", false)
                                        put("error", "ABORTED_BY_USER")
                                    }.stringify(),
                                    isError = true,
                                ),
                            )
                        }
                        abortedMidTools = true
                        continue
                    }

                    val rawArgsJson = call.arguments.stringify()
                    val redactedArgsJson = SensitiveRedactor.redactArgsJson(call.name, rawArgsJson)
                    onEvent(PiAgentEvent.ToolExecutionStart(call.id, call.name, redactedArgsJson))
                    val startedMs = System.currentTimeMillis()
                    val canonicalCallName = AcpToolNameNormalizer.normalize(call.name) ?: call.name
                    val currentCtx = initialCtx.copy(tainted = sessionTainted)
                    val output = if (call.parseError != null) {
                        PiToolOutput(
                            contentJson = jsonObject {
                                put("ok", false)
                                put("error", call.parseError)
                            }.stringify(),
                            summary = call.parseError,
                            isError = true,
                        )
                    } else {
                        val exec = acpExecutor
                        if (exec == null) {
                            PiToolOutput(
                                contentJson = jsonObject {
                                    put("ok", false)
                                    put("error", "PEP_REQUIRED")
                                    put("reason", "CALLER_CONTEXT_MISSING")
                                }.stringify(),
                                summary = "PEP_REQUIRED: caller context-bound ACP executor is unavailable",
                                isError = true,
                            )
                        } else {
                            runCatching {
                                exec.invoke(currentCtx, canonicalCallName, call.arguments)
                            }.getOrElse { err ->
                                val safeErr = SensitiveRedactor.redactText(
                                    err.message ?: err.javaClass.simpleName,
                                    256,
                                )
                                PiToolOutput(
                                    contentJson = jsonObject {
                                        put("ok", false)
                                        put("error", safeErr)
                                    }.stringify(),
                                    summary = "Tool failed: $safeErr",
                                    isError = true,
                                )
                            }
                        }
                    }
                    if (!output.isError && canonicalCallName in taintSourceTools) {
                        sessionTainted = true
                    }
                    val safeContentJson = SensitiveRedactor.redactJsonString(output.contentJson)
                    val parsedOut = runCatching { MiniJson.parseObject(safeContentJson) }.getOrNull()
                    if (parsedOut?.str("status") == "awaiting_approval") {
                        parsedOut.obj("approvalRequired")?.let { onApprovalRequired(it) }
                    }
                    val elapsed = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                    val record = PiToolExecutionRecord(
                        callId = call.id,
                        toolName = call.name,
                        argsJson = redactedArgsJson,
                        summary = SensitiveRedactor.redactText(output.summary),
                        isError = output.isError,
                        durationMs = elapsed,
                    )
                    executions += record
                    withHist {
                        it.add(
                            PiMessage.ToolResult(
                                toolCallId = call.id,
                                toolName = call.name,
                                content = safeContentJson,
                                isError = output.isError,
                            ),
                        )
                    }
                    onEvent(PiAgentEvent.ToolExecutionEnd(record))
                }

                if (abortedMidTools) {
                    val aborted = PiAgentEvent.Aborted(lastText)
                    onEvent(aborted)
                    return aborted
                }

                onEvent(PiAgentEvent.TurnEnd(turn))
            }

            val completed = PiAgentEvent.Completed(
                finalText = lastText.ifBlank {
                    executions.lastOrNull()?.summary ?: "Completed requested operations."
                },
                toolExecutions = executions.toList(),
            )
            onEvent(completed)
            return completed
        } catch (err: Throwable) {
            val msg = SensitiveRedactor.redactText(err.message ?: err.javaClass.simpleName, 512)
            val ev = PiAgentEvent.Error(msg)
            onEvent(ev)
            return ev
        }
    }

    private fun extractDirectAcpCall(parts: List<JsonValue>): Pair<String, JsonObject>? {
        for (part in parts) {
            val obj = part as? JsonObject ?: continue
            val kind = obj.str("kind") ?: obj.str("type")
            if (kind != "data") continue
            val data = obj.obj("data") ?: continue
            val acpCall = data.obj("acpCall") ?: continue
            val tool = acpCall.str("tool")?.takeIf { it.isNotBlank() } ?: continue
            val args = acpCall.obj("args") ?: JsonObject()
            return tool to args
        }
        return null
    }

    private fun buildContextMessages(
        activeConfig: PiAgentConfig,
        snapshot: List<PiMessage>,
    ): List<PiMessage> {
        val out = ArrayList<PiMessage>(snapshot.size + 1)
        if (activeConfig.systemPrompt.isNotBlank()) {
            out += PiMessage.System(activeConfig.systemPrompt)
        }
        out.addAll(snapshot)
        return out
    }

    private fun pruneHistoryBeforeNewTurnLocked(maxMessages: Int) {
        val limit = maxMessages.coerceAtLeast(4)
        while (history.size >= limit) {
            val nextUserIdx = (1 until history.size).firstOrNull { history[it] is PiMessage.User }
            if (nextUserIdx == null) {
                // Only one logical turn exists; keep at least a clean slate before new User message.
                history.clear()
                return
            }
            repeat(nextUserIdx) { history.removeAt(0) }
        }
    }

    private fun isAuthorizedForTask(ctx: ExecutionContext, record: RecordedA2aTask): Boolean {
        if (ctx.callerKind == CallerKind.LOCAL_USER_UI) return true
        if (ctx.isUnverifiedPeer || record.ownerUnverified) return false
        val peer = normalizeOwnerId(ctx.callerPeerId)
        val agent = normalizeOwnerId(ctx.callerAgentId)
        val ownerPeer = normalizeOwnerId(record.ownerPeerId)
        val ownerAgent = normalizeOwnerId(record.ownerAgentId)
        return peer.isNotEmpty() && agent.isNotEmpty() && ownerPeer.isNotEmpty() &&
            ownerAgent.isNotEmpty() && peer == ownerPeer && agent == ownerAgent
    }

    private fun sanitizeApprovalWireData(obj: JsonObject): JsonObject {
        return sanitizeApprovalWireValue(obj) as JsonObject
    }

    private fun sanitizeApprovalWireValue(value: JsonValue): JsonValue = when (value) {
        is JsonObject -> {
            val cleaned = LinkedHashMap<String, JsonValue>()
            for ((k, v) in value.fields) {
                val normalized = SensitiveRedactor.canonicalKey(k)
                if (normalized in APPROVAL_WIRE_FORBIDDEN_KEYS) continue
                cleaned[k] = sanitizeApprovalWireValue(v)
            }
            JsonObject(cleaned)
        }
        is JsonArray -> JsonArray(value.items.map { sanitizeApprovalWireValue(it) })
        else -> value
    }

    private fun storeTask(
        taskId: String,
        ownerPeerId: String,
        ownerAgentId: String,
        ownerUnverified: Boolean,
        taskObj: JsonObject,
    ): Boolean {
        val normalizedPeer = normalizeOwnerId(ownerPeerId)
        val normalizedAgent = normalizeOwnerId(ownerAgentId)
        synchronized(tasksLock) {
            val existing = recordedTasks[taskId]
            if (existing != null &&
                (existing.ownerUnverified != ownerUnverified ||
                    normalizeOwnerId(existing.ownerPeerId) != normalizedPeer ||
                    normalizeOwnerId(existing.ownerAgentId) != normalizedAgent)
            ) {
                return false
            }
            if (!recordedTasks.containsKey(taskId) && recordedTasks.size >= 64) {
                val oldest = recordedTasks.keys.firstOrNull()
                if (oldest != null) recordedTasks.remove(oldest)
            }
            recordedTasks[taskId] = RecordedA2aTask(
                ownerPeerId = normalizedPeer,
                ownerAgentId = normalizedAgent,
                ownerUnverified = ownerUnverified,
                taskObj = taskObj,
            )
            return true
        }
    }

    private fun buildA2aTaskObject(
        taskId: String,
        contextId: String,
        state: String,
        agentText: String,
        dataJson: JsonValue? = null,
    ): JsonObject = jsonObject {
        put("id", taskId)
        put("contextId", contextId)
        putObject("status") {
            put("state", state)
            put("timestamp", (System.currentTimeMillis() / 1000L).toString())
            putObject("message") {
                put("role", "agent")
                val parts = ArrayList<JsonValue>()
                parts += jsonObject {
                    put("kind", "text")
                    put("text", SensitiveRedactor.redactText(agentText, 2_000))
                }
                if (dataJson != null) {
                    val safeData = SensitiveRedactor.redactJsonValue(
                        sanitizeApprovalWireValue(dataJson),
                    )
                    parts += jsonObject {
                        put("kind", "data")
                        put("data", safeData)
                    }
                }
                put("parts", JsonArray(parts))
            }
        }
    }

    private fun jsonRpcOk(id: JsonValue, result: JsonValue): String = jsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", SensitiveRedactor.redactJsonValue(result))
    }.stringify()

    private fun jsonRpcError(
        id: JsonValue,
        code: Int,
        message: String,
        data: JsonValue? = null,
    ): String = jsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putObject("error") {
            put("code", code)
            put("message", SensitiveRedactor.redactText(message, 512))
            if (data != null) put("data", SensitiveRedactor.redactJsonValue(data))
        }
    }.stringify()

    private fun normalizeOwnerId(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)

    companion object {
        val DEFAULT_TAINT_SOURCE_TOOLS: Set<String> = setOf(
            "web.search",
            "web.fetch",
            "mcp.call_tool",
            "skills.load",
            "a2a.send_task",
            "workspace.read_file",
        )

        private val APPROVAL_WIRE_FORBIDDEN_KEYS: Set<String> = setOf(
            "nonce",
            "bindingmac",
            "approversessionproof",
            "uisessiontoken",
        ).map { SensitiveRedactor.canonicalKey(it) }.toSet()
    }
}
