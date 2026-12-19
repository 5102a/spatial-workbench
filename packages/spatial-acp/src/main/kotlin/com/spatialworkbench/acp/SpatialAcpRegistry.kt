package com.spatialworkbench.acp

import com.spatialworkbench.acp.security.ApprovalBroker
import com.spatialworkbench.acp.security.ApprovalConsumeResult
import com.spatialworkbench.acp.security.ApprovalCreateResult
import com.spatialworkbench.acp.security.AuditEventInput
import com.spatialworkbench.acp.security.CanonicalJsonHasher
import com.spatialworkbench.acp.security.PolicyDecision
import com.spatialworkbench.acp.security.SensitiveRedactor
import com.spatialworkbench.acp.security.SpatialPolicyEngine
import com.spatialworkbench.acp.security.TamperEvidentAuditLogger
import com.spatialworkbench.agentcore.ai.PiToolSpec
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.loop.PiAgentTool
import com.spatialworkbench.agentcore.loop.PiToolOutput
import com.spatialworkbench.agentcore.security.AcpToolNameNormalizer
import com.spatialworkbench.agentworkbench.i18n.AppLanguage
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.StreamControlMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import com.spatialworkbench.agentworkbench.streaming.AetherTargetValidator
import java.util.ArrayDeque
import java.util.Locale

/**
 * Self-describing App Control Protocol (ACP) registry exposing Spatial Workbench's runtime
 * capabilities to both the built-in Pi-Core voice assistant and remote AetherDesk A2A callers.
 */
class SpatialAcpRegistry(
    private val host: SpatialAcpHost,
    private val allowRemoteControl: () -> Boolean = { false },
    val auditLogger: TamperEvidentAuditLogger = TamperEvidentAuditLogger(),
    val approvalBroker: ApprovalBroker = ApprovalBroker(auditLogger = auditLogger),
    val policyEngine: SpatialPolicyEngine = SpatialPolicyEngine(allowRemoteControl = allowRemoteControl),
) {
    private val undoLock = Any()
    private val undoStack = ArrayDeque<WorkspaceState>()
    private val maxUndoDepth = 12

    private data class RegisteredCommand(
        val effect: AcpEffectClass,
        val staticRisk: RiskTier,
        val spec: PiToolSpec,
        val handler: (ExecutionContext, JsonObject) -> AcpExecutionEnvelope,
    )

    private val commands: LinkedHashMap<String, RegisteredCommand> = LinkedHashMap()

    init {
        registerAll()
        val missingPolicies = commands.keys - SpatialPolicyEngine.COMMAND_POLICIES.keys
        check(missingPolicies.isEmpty()) { "Missing policy metadata for ACP commands: $missingPolicies" }
    }

    fun listToolSpecs(): List<PiToolSpec> = commands.values.map { it.spec }

    fun listToolSpecs(ctx: ExecutionContext): List<PiToolSpec> =
        commands.values
            .filter { policyEngine.isVisibleTo(ctx, it.spec.name) }
            .map { it.spec }

    /**
     * Caller-scoped self-describing catalog (`spatial-acp/1.1` default).
     * Filters out tools the caller is not permitted to see and annotates per-caller approval policy.
     */
    fun catalogJson(
        ctx: ExecutionContext,
        protocolVersion: String = "spatial-acp/1.1",
    ): JsonObject {
        val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }
        return jsonObject {
            put("protocol", protocolVersion)
            put("count", visible.size)
            putStringArray("capabilities", listOf("urn:spatial-workbench:hitl:v1"))
            putArray("tools", visible.map { cmd ->
                jsonObject {
                    put("name", cmd.spec.name)
                    put("effect", cmd.effect.wireIdForProtocol(protocolVersion, cmd.spec.name))
                    val probe = policyEngine.catalogRisk(ctx, cmd.spec.name)
                    val dynamic = policyEngine.isDynamicRisk(cmd.spec.name)
                    put("riskTier", cmd.staticRisk.wireId)
                    put("effectiveRiskForDefaultArgs", probe.effectiveRisk.wireId)
                    put("riskSemantics", if (dynamic) "dynamic" else "static")
                    if (dynamic) {
                        putStringArray(
                            "riskRange",
                            policyEngine.riskRange(cmd.spec.name),
                        )
                    }
                    put("approvalPolicy", policyEngine.approvalPolicyLabel(probe))
                    put("requiresApprovalForCaller", policyEngine.requiresApprovalFor(probe))
                    put("description", cmd.spec.description)
                    put("parameters", cmd.spec.parametersSchema)
                }
            })
        }
    }

    /**
     * Fail-closed legacy catalog projection defaulting to [ExecutionContext.unverifiedRemotePeer].
     * Prefer [catalogJson]`(ctx)` for trusted callers.
     */
    fun catalogJson(): JsonObject = catalogJson(ExecutionContext.unverifiedRemotePeer())

    /**
     * Context-bound PiAgent tool projection. Every invocation routes through the single PEP
     * `execute(ctxProvider(), name, args)` and never exposes raw command handlers.
     */
    fun asPiAgentTools(ctxProvider: () -> ExecutionContext): List<PiAgentTool> {
        // Capture one consistent context snapshot for the visibility projection. Invocation
        // still resolves the latest trusted context so a taint/session change cannot reuse an
        // earlier authorization decision.
        val visibilityCtx = ctxProvider()
        return commands.values
            .filter { cmd -> policyEngine.isVisibleTo(visibilityCtx, cmd.spec.name) }
            .map { cmd ->
                object : PiAgentTool {
                    override val spec: PiToolSpec = cmd.spec
                    override fun execute(args: JsonObject): PiToolOutput =
                        envelopeToToolOutput(execute(ctxProvider(), cmd.spec.name, args))
                }
            }
    }

    /**
     * Context-bound and visibility-filtered PiAgent tool projection for a fixed [ctx].
     */
    fun asVisiblePiAgentTools(ctx: ExecutionContext): List<PiAgentTool> =
        commands.values
            .filter { policyEngine.isVisibleTo(ctx, it.spec.name) }
            .map { cmd ->
                object : PiAgentTool {
                    override val spec: PiToolSpec = cmd.spec
                    override fun execute(args: JsonObject): PiToolOutput =
                        envelopeToToolOutput(execute(ctx, cmd.spec.name, args))
                }
            }

    /**
     * Legacy no-context projection kept strictly for P0 source compatibility with `apps/`.
     * Always fails closed with `CALLER_CONTEXT_MISSING` and zero side effects.
     */
    fun asPiAgentTools(): List<PiAgentTool> = commands.values.map { cmd ->
        object : PiAgentTool {
            override val spec: PiToolSpec = cmd.spec
            override fun execute(args: JsonObject): PiToolOutput =
                envelopeToToolOutput(execute(cmd.spec.name, args))
        }
    }

    /**
     * Legacy no-context execute overload kept strictly fail-closed.
     * Uncontextualized direct execution is forbidden; always use `execute(ctx, toolName, args)`.
     */
    fun execute(toolName: String, args: JsonObject = JsonObject()): AcpExecutionEnvelope {
        val normalized = AcpToolNameNormalizer.normalize(toolName)
        val safeTool = normalized ?: SensitiveRedactor.redactText(toolName, 96)
        val meta = normalized?.let { policyEngine.metaFor(it) }
        val cleanArgs = SpatialPolicyEngine.stripSpoofedControlFields(args)
        val argsHash = CanonicalJsonHasher.canonicalJsonSha256(cleanArgs)
        val preview = SensitiveRedactor.redactArgsPreview(safeTool, cleanArgs)
        val unverified = ExecutionContext.unverifiedRemotePeer()
        val auditRes = auditLogger.record(
            AuditEventInput(
                traceId = unverified.traceId,
                taskId = unverified.taskId,
                contextId = unverified.contextId,
                callerKind = unverified.callerKind,
                callerPeerId = unverified.callerPeerId,
                callerAgentId = unverified.callerAgentId,
                tainted = true,
                toolName = safeTool,
                effect = meta?.staticEffect ?: AcpEffectClass.READ,
                risk = meta?.staticRisk ?: RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
                decision = "POLICY_DENY",
                reasonCode = "CALLER_CONTEXT_MISSING",
                canonicalArgsSha256 = argsHash,
                argsPreviewRedacted = preview,
                outcome = "BLOCKED",
                errorCode = "CALLER_CONTEXT_MISSING",
            ),
            failClosed = true,
        )
        val finalErr = if (auditRes.isFailure) "AUDIT_WRITE_FAILED" else "CALLER_CONTEXT_MISSING"
        return AcpExecutionEnvelope(
            ok = false,
            tool = safeTool,
            effect = meta?.staticEffect ?: AcpEffectClass.READ,
            summary = "Execution rejected: caller ExecutionContext is required",
            error = finalErr,
            fixHint = "Invoke SpatialAcpRegistry.execute(ctx, toolName, args) with a server-constructed ExecutionContext.",
            status = "denied",
            risk = meta?.staticRisk ?: RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
            traceId = unverified.traceId,
        )
    }

    /**
     * Sole Policy Enforcement Point (PEP) for all ACP command executions.
     *
     * Mandatory non-skippable order:
     * 1. Strict tool-name normalization & table lookup.
     * 2. Strip untrusted client-supplied control fields (`approved`, `autoApprove`, `risk`, `callerPeer`, ...).
     * 3. Compute canonical args SHA-256 & redacted preview.
     * 4. Evaluate `SpatialPolicyEngine` (PDP) using server-constructed [ctx] and dynamic risk elevation.
     * 5. For `RequireApproval`, either atomically consume a bound `APPROVED` grant or create/reuse a `PENDING` request.
     * 6. Audit every outcome (fail-closed for T2/T3 and approval lifecycle events).
     */
    fun execute(
        ctx: ExecutionContext,
        toolName: String,
        args: JsonObject = JsonObject(),
    ): AcpExecutionEnvelope {
        val startedMs = System.currentTimeMillis()
        val normalized = AcpToolNameNormalizer.normalize(toolName)
        val cmd = normalized?.let { commands[it] }
        val cleanArgs = SpatialPolicyEngine.stripSpoofedControlFields(args)
        val argsHash = CanonicalJsonHasher.canonicalJsonSha256(cleanArgs)
        val safeToolLabel = normalized ?: SensitiveRedactor.redactText(toolName, 96)
        val preview = SensitiveRedactor.redactArgsPreview(safeToolLabel, cleanArgs)

        if (cmd == null) {
            val auditRes = auditLogger.record(
                AuditEventInput(
                    traceId = ctx.traceId,
                    taskId = ctx.taskId,
                    contextId = ctx.contextId,
                    callerKind = ctx.callerKind,
                    callerPeerId = ctx.callerPeerId,
                    callerAgentId = ctx.callerAgentId,
                    tainted = ctx.tainted,
                    toolName = safeToolLabel,
                    effect = AcpEffectClass.READ,
                    risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
                    decision = "POLICY_DENY",
                    reasonCode = "UNKNOWN_COMMAND",
                    canonicalArgsSha256 = argsHash,
                    argsPreviewRedacted = preview,
                    outcome = "BLOCKED",
                    errorCode = "UNKNOWN_COMMAND",
                ),
                failClosed = true,
            )
            return AcpExecutionEnvelope(
                ok = false,
                tool = safeToolLabel,
                effect = AcpEffectClass.READ,
                summary = "Unknown ACP command '$safeToolLabel'",
                error = if (auditRes.isFailure) "AUDIT_WRITE_FAILED" else "UNKNOWN_COMMAND",
                fixHint = "Call acp.catalog to inspect valid command names.",
                status = "denied",
                risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
                traceId = ctx.traceId,
            )
        }

        val canonicalName = cmd.spec.name
        val decision = policyEngine.evaluate(ctx, canonicalName, cleanArgs)
        var consumedApprovalId: String? = null

        when (decision) {
            is PolicyDecision.Deny -> {
                val auditRes = auditLogger.record(
                    AuditEventInput(
                        traceId = ctx.traceId,
                        taskId = ctx.taskId,
                        contextId = ctx.contextId,
                        callerKind = ctx.callerKind,
                        callerPeerId = ctx.callerPeerId,
                        callerAgentId = ctx.callerAgentId,
                        tainted = ctx.tainted,
                        toolName = canonicalName,
                        effect = decision.effectiveEffect,
                        risk = decision.effectiveRisk,
                        decision = "POLICY_DENY",
                        reasonCode = decision.reasonCode,
                        canonicalArgsSha256 = argsHash,
                        argsPreviewRedacted = preview,
                        outcome = "BLOCKED",
                        durationMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L),
                        errorCode = decision.reasonCode,
                    ),
                    failClosed = true,
                )
                val finalErr = if (auditRes.isFailure) "AUDIT_WRITE_FAILED" else decision.reasonCode
                return AcpExecutionEnvelope(
                    ok = false,
                    tool = canonicalName,
                    effect = decision.effectiveEffect,
                    summary = decision.message,
                    error = finalErr,
                    fixHint = if (finalErr == "REMOTE_CONTROL_DISABLED") {
                        "Enable remote agent control in Agent settings before calling this command."
                    } else {
                        null
                    },
                    status = "denied",
                    risk = decision.effectiveRisk,
                    traceId = ctx.traceId,
                )
            }
            is PolicyDecision.RequireApproval -> {
                val grantId = ctx.presentedGrantId?.takeIf { it.isNotBlank() }
                if (grantId != null) {
                    when (val consumed = approvalBroker.consumeForExecution(grantId, ctx, canonicalName, cleanArgs)) {
                        is ApprovalConsumeResult.Consumed -> {
                            consumedApprovalId = consumed.request.approvalId
                        }
                        is ApprovalConsumeResult.Rejected -> {
                            val finalError = if (consumed.reasonCode == "AUDIT_WRITE_FAILED") {
                                "AUDIT_WRITE_FAILED"
                            } else {
                                consumed.reasonCode
                            }
                            return AcpExecutionEnvelope(
                                ok = false,
                                tool = canonicalName,
                                effect = decision.effectiveEffect,
                                summary = consumed.message,
                                error = finalError,
                                status = "denied",
                                approvalId = grantId,
                                risk = decision.effectiveRisk,
                                traceId = ctx.traceId,
                            )
                        }
                    }
                } else {
                    return when (
                        val created = approvalBroker.createOrReusePending(
                            ctx = ctx,
                            canonicalTool = canonicalName,
                            effect = decision.effectiveEffect,
                            risk = decision.effectiveRisk,
                            argsSha256 = decision.argsSha256,
                            previewRedacted = decision.previewRedacted,
                            summary = decision.summary,
                        )
                    ) {
                        is ApprovalCreateResult.AuditFailed -> AcpExecutionEnvelope(
                            ok = false,
                            tool = canonicalName,
                            effect = decision.effectiveEffect,
                            summary = "Audit write failed; execution aborted (fail-closed)",
                            error = "AUDIT_WRITE_FAILED",
                            status = "denied",
                            risk = decision.effectiveRisk,
                            traceId = ctx.traceId,
                        )
                        is ApprovalCreateResult.LimitExceeded -> AcpExecutionEnvelope(
                            ok = false,
                            tool = canonicalName,
                            effect = decision.effectiveEffect,
                            summary = created.message,
                            error = created.reasonCode,
                            status = "denied",
                            risk = decision.effectiveRisk,
                            traceId = ctx.traceId,
                        )
                        is ApprovalCreateResult.Rejected -> AcpExecutionEnvelope(
                            ok = false,
                            tool = canonicalName,
                            effect = decision.effectiveEffect,
                            summary = created.message,
                            error = created.reasonCode,
                            status = "denied",
                            risk = decision.effectiveRisk,
                            traceId = ctx.traceId,
                        )
                        is ApprovalCreateResult.Ready -> AcpExecutionEnvelope(
                            ok = false,
                            tool = canonicalName,
                            effect = decision.effectiveEffect,
                            summary = "Approval required on host UI before executing '$canonicalName'",
                            error = "APPROVAL_REQUIRED",
                            fixHint = "APPROVAL_REQUIRED_ON_HOST",
                            status = "awaiting_approval",
                            approvalId = created.request.approvalId,
                            risk = decision.effectiveRisk,
                            traceId = ctx.traceId,
                            expiresAtUnixMs = created.request.expiresAtUnixMs,
                            approvalRequired = created.request.toRedactedWireJson(),
                        )
                    }
                }
            }
            is PolicyDecision.Allow -> {
                val requiresFailClosedAudit =
                    decision.effectiveRisk.level >= RiskTier.T2_EXTERNAL_OR_PERSIST.level ||
                        consumedApprovalId != null
                val auditRes = auditLogger.record(
                    AuditEventInput(
                        traceId = ctx.traceId,
                        taskId = ctx.taskId,
                        contextId = ctx.contextId,
                        callerKind = ctx.callerKind,
                        callerPeerId = ctx.callerPeerId,
                        callerAgentId = ctx.callerAgentId,
                        tainted = ctx.tainted,
                        toolName = canonicalName,
                        effect = decision.effectiveEffect,
                        risk = decision.effectiveRisk,
                        decision = "POLICY_ALLOW",
                        reasonCode = decision.reasonCode,
                        canonicalArgsSha256 = argsHash,
                        argsPreviewRedacted = preview,
                        outcome = "ALLOWED",
                    ),
                    failClosed = requiresFailClosedAudit,
                )
                if (requiresFailClosedAudit && auditRes.isFailure) {
                    return AcpExecutionEnvelope(
                        ok = false,
                        tool = canonicalName,
                        effect = decision.effectiveEffect,
                        summary = "Audit write failed; execution aborted (fail-closed)",
                        error = "AUDIT_WRITE_FAILED",
                        status = "denied",
                        approvalId = consumedApprovalId,
                        risk = decision.effectiveRisk,
                        traceId = ctx.traceId,
                    )
                }
            }
        }

        val rawEnv = runCatching { cmd.handler(ctx, cleanArgs) }.getOrElse { err ->
            val safeMsg = SensitiveRedactor.redactText(err.message ?: err.javaClass.simpleName, 256)
            AcpExecutionEnvelope(
                ok = false,
                tool = canonicalName,
                effect = decision.effectiveEffect,
                summary = "ACP command '$canonicalName' failed: $safeMsg",
                error = safeMsg,
            )
        }
        val durationMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
        val requiresFailClosedAudit =
            decision.effectiveRisk.level >= RiskTier.T2_EXTERNAL_OR_PERSIST.level ||
                consumedApprovalId != null
        var outcomeAuditOk = true
        if (consumedApprovalId != null) {
            val outcomeRes = approvalBroker.markExecutionOutcome(
                approvalId = consumedApprovalId,
                ok = rawEnv.ok,
                ctx = ctx,
            )
            if (outcomeRes.isFailure) {
                outcomeAuditOk = false
            }
        }
        val postAuditRes = auditLogger.record(
            AuditEventInput(
                traceId = ctx.traceId,
                taskId = ctx.taskId,
                contextId = ctx.contextId,
                approvalId = consumedApprovalId,
                callerKind = ctx.callerKind,
                callerPeerId = ctx.callerPeerId,
                callerAgentId = ctx.callerAgentId,
                tainted = ctx.tainted,
                toolName = canonicalName,
                effect = decision.effectiveEffect,
                risk = decision.effectiveRisk,
                decision = if (rawEnv.ok) "TOOL_EXECUTED_OK" else "TOOL_EXECUTED_ERR",
                reasonCode = if (rawEnv.ok) "EXECUTED" else "HANDLER_ERROR",
                canonicalArgsSha256 = argsHash,
                argsPreviewRedacted = preview,
                outcome = if (rawEnv.ok) "OK" else "ERROR",
                durationMs = durationMs,
                errorCode = rawEnv.error,
            ),
            failClosed = requiresFailClosedAudit,
        )
        if (requiresFailClosedAudit &&
            (postAuditRes.isFailure || !outcomeAuditOk)
        ) {
            return rawEnv.copy(
                ok = false,
                effect = decision.effectiveEffect,
                status = "error",
                error = "AUDIT_WRITE_FAILED",
                summary = rawEnv.summary +
                    " (tool outcome audit failed; side effects may already have occurred and execution status cannot be confirmed)",
                approvalId = consumedApprovalId,
                risk = decision.effectiveRisk,
                traceId = ctx.traceId,
            )
        }
        return rawEnv.copy(
            effect = decision.effectiveEffect,
            status = if (rawEnv.ok) "executed" else "error",
            approvalId = consumedApprovalId,
            risk = decision.effectiveRisk,
            traceId = ctx.traceId,
        )
    }

    private fun envelopeToToolOutput(env: AcpExecutionEnvelope): PiToolOutput {
        val safeJson = SensitiveRedactor.redactJsonString(env.toJson().stringify())
        return PiToolOutput(
            contentJson = safeJson,
            summary = SensitiveRedactor.redactText(env.summary),
            isError = !env.ok,
        )
    }

    private fun recordUndoPoint() {
        val current = host.getState()
        synchronized(undoLock) {
            if (undoStack.size >= maxUndoDepth) undoStack.removeFirst()
            undoStack.addLast(current)
        }
    }

    private fun register(
        name: String,
        effect: AcpEffectClass,
        description: String,
        schema: JsonObject,
        handler: (ExecutionContext, JsonObject) -> AcpExecutionEnvelope,
    ) {
        val meta = SpatialPolicyEngine.COMMAND_POLICIES[name]
            ?: error("Missing CommandPolicyMeta for '$name'")
        commands[name] = RegisteredCommand(
            effect = meta.staticEffect,
            staticRisk = meta.staticRisk,
            spec = PiToolSpec(name = name, description = description, parametersSchema = schema),
            handler = handler,
        )
    }

    private fun registerAll() {
        register(
            name = "acp.catalog",
            effect = AcpEffectClass.READ,
            description = "Return the self-describing catalog of all available Spatial Workbench ACP commands.",
            schema = emptySchema(),
        ) { ctx, _ ->
            val cat = catalogJson(ctx)
            AcpExecutionEnvelope(
                ok = true,
                tool = "acp.catalog",
                effect = AcpEffectClass.READ,
                summary = "Listed ${cat.int("count") ?: 0} ACP commands",
                result = cat,
            )
        }

        register(
            name = "workspace.get_state",
            effect = AcpEffectClass.READ,
            description = "Inspect the current workspace state: layout topology, center deck, left/right wings, UI theme, environment/MR mode, input mode, open windows, cinema playback, and stream status.",
            schema = emptySchema(),
        ) { ctx, _ ->
            val s = host.getState()
            val stream = host.getStreamStatus()
            val redactNetwork = ctx.callerKind == CallerKind.REMOTE_A2A_PEER
            AcpExecutionEnvelope(
                ok = true,
                tool = "workspace.get_state",
                effect = AcpEffectClass.READ,
                summary = "Workspace state snapshot (${s.activeWindowTopology.name}, ${s.centerDeckModule.name})",
                result = stateSnapshotJson(s, stream, redactNetwork = redactNetwork),
            )
        }

        register(
            name = "workspace.list_capabilities",
            effect = AcpEffectClass.READ,
            description = "List all supported topologies, center decks, wing modules, UI themes, environment packs, window keys, and languages.",
            schema = emptySchema(),
        ) { ctx, _ ->
            val s = host.getState()
            val caps = jsonObject {
                putStringArray("topologies", WorkspaceWindowTopology.entries.map { it.name })
                putStringArray("centerDecks", CenterDeckModule.entries.map { it.name })
                putStringArray("wingModules", WingSlotModule.entries.map { it.name })
                putStringArray("uiThemes", listOf("AUTO") + SpatialUiThemeId.entries.map { it.name })
                putStringArray("environments", listOf("shared_space", "mr_passthrough", "pico_system_env_picker") + s.environmentPacks.map { it.id })
                putStringArray("windows", listOf("stream", "cinema", "dashboard", "volume", "devtools", "left_wing", "right_wing"))
                putStringArray("languages", listOf("zh", "en", "system"))
                putStringArray("streamControlModes", listOf("eye_gaze_pinch", "hand_laser_precision"))
            }
            AcpExecutionEnvelope(
                ok = true,
                tool = "workspace.list_capabilities",
                effect = AcpEffectClass.READ,
                summary = "Enumerated workspace capabilities",
                result = caps,
            )
        }

        register(
            name = "workspace.undo",
            effect = AcpEffectClass.UI_WRITE,
            description = "Undo the most recent layout, theme, wing, or environment change.",
            schema = emptySchema(),
        ) { ctx, _ ->
            val prev = synchronized(undoLock) { if (undoStack.isEmpty()) null else undoStack.removeLast() }
            if (prev == null) {
                AcpExecutionEnvelope(
                    ok = false,
                    tool = "workspace.undo",
                    effect = AcpEffectClass.UI_WRITE,
                    summary = "Nothing to undo",
                    error = "UNDO_STACK_EMPTY",
                )
            } else {
                val restored = host.restoreState(prev)
                AcpExecutionEnvelope(
                    ok = true,
                    tool = "workspace.undo",
                    effect = AcpEffectClass.UI_WRITE,
                    summary = "Reverted workspace to previous state (${restored.activeWindowTopology.name})",
                    result = stateSnapshotJson(
                        restored,
                        host.getStreamStatus(),
                        redactNetwork = ctx.callerKind == CallerKind.REMOTE_A2A_PEER,
                    ),
                )
            }
        }

        register(
            name = "layout.apply_topology",
            effect = AcpEffectClass.UI_WRITE,
            description = "Apply a spatial cockpit layout topology preset (SOLO_COCKPIT, STREAM_WORKSTATION, CINEMA_MONITOR, MULTI_WINDOW_PRO, FOCUS_SINGLE, CUSTOM_COCKPIT).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("topology") {
                        put("type", "string")
                        putStringArray("enum", WorkspaceWindowTopology.entries.map { it.name })
                    }
                }
                putStringArray("required", listOf("topology"))
            },
        ) { _, args ->
            val raw = args.str("topology").orEmpty().trim()
            val topology = parseEnumLoose(WorkspaceWindowTopology.entries, raw)
                ?: return@register invalidArg(
                    "layout.apply_topology",
                    AcpEffectClass.UI_WRITE,
                    "Unknown topology '$raw'",
                    "Use one of: ${WorkspaceWindowTopology.entries.joinToString { it.name }}",
                )
            recordUndoPoint()
            val next = host.dispatch(WorkspaceAction.ApplyLayoutTopology(topology))
            AcpExecutionEnvelope(
                ok = true,
                tool = "layout.apply_topology",
                effect = AcpEffectClass.UI_WRITE,
                summary = "Applied layout topology ${topology.name}",
                result = jsonObject {
                    put("topology", next.activeWindowTopology.name)
                    put("centerDeck", next.centerDeckModule.name)
                    put("leftWingVisible", next.leftWingVisible)
                    put("rightWingVisible", next.rightWingVisible)
                },
            )
        }

        register(
            name = "layout.set_center_deck",
            effect = AcpEffectClass.UI_WRITE,
            description = "Switch the primary 16:9 center panel module (AGENT_WORKBENCH, PC_STREAM_FULL, CINEMA_THEATER, HYBRID_SPLIT).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("module") {
                        put("type", "string")
                        putStringArray("enum", CenterDeckModule.entries.map { it.name })
                    }
                }
                putStringArray("required", listOf("module"))
            },
        ) { _, args ->
            val raw = args.str("module").orEmpty().trim()
            val mod = parseEnumLoose(CenterDeckModule.entries, raw)
                ?: return@register invalidArg(
                    "layout.set_center_deck",
                    AcpEffectClass.UI_WRITE,
                    "Unknown center deck '$raw'",
                    "Use one of: ${CenterDeckModule.entries.joinToString { it.name }}",
                )
            recordUndoPoint()
            val next = host.dispatch(WorkspaceAction.SetCenterDeckModule(mod))
            AcpExecutionEnvelope(
                ok = true,
                tool = "layout.set_center_deck",
                effect = AcpEffectClass.UI_WRITE,
                summary = "Switched center deck to ${mod.name}",
                result = jsonObject { put("centerDeck", next.centerDeckModule.name) },
            )
        }

        register(
            name = "layout.configure_wing",
            effect = AcpEffectClass.UI_WRITE,
            description = "Show/hide the left or right curved cockpit wing, change its module (AGENT_QUEUE, ENVIRONMENT_CONTROLS, PC_STREAM_PREVIEW, CINEMA_NOW_PLAYING, TELEMETRY_SUMMARY), or adjust cockpit curve degrees (10..38) and wing width dp (280..520).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("side") {
                        put("type", "string")
                        putStringArray("enum", listOf("LEFT", "RIGHT"))
                    }
                    putObject("visible") { put("type", "boolean") }
                    putObject("module") {
                        put("type", "string")
                        putStringArray("enum", WingSlotModule.entries.map { it.name })
                    }
                    putObject("curveDegrees") { put("type", "number") }
                    putObject("widthDp") { put("type", "integer") }
                }
            },
        ) { _, args ->
            val sideRaw = args.str("side")?.trim()
            val side = sideRaw?.let { parseEnumLoose(WingSlotSide.entries, it) }
            val visible = args.bool("visible")
            val moduleRaw = args.str("module")?.trim()
            val module = moduleRaw?.let { parseEnumLoose(WingSlotModule.entries, it) }
            val curve = args.float("curveDegrees")
            val width = args.int("widthDp")

            if (sideRaw != null && side == null) {
                return@register invalidArg("layout.configure_wing", AcpEffectClass.UI_WRITE, "Invalid side '$sideRaw'", "Use LEFT or RIGHT")
            }
            if (moduleRaw != null && module == null) {
                return@register invalidArg("layout.configure_wing", AcpEffectClass.UI_WRITE, "Invalid wing module '$moduleRaw'", "Use one of: ${WingSlotModule.entries.joinToString { it.name }}")
            }
            if ((visible != null || module != null) && side == null) {
                return@register invalidArg("layout.configure_wing", AcpEffectClass.UI_WRITE, "Missing side when changing visibility or module", "Specify side='LEFT' or 'RIGHT'")
            }
            if (visible == null && module == null && curve == null && width == null) {
                return@register invalidArg("layout.configure_wing", AcpEffectClass.UI_WRITE, "No wing parameter supplied", "Pass visible, module, curveDegrees, or widthDp")
            }

            recordUndoPoint()
            var next = host.getState()
            if (side != null && visible != null) {
                next = host.dispatch(WorkspaceAction.SetWingVisible(side, visible))
            }
            if (side != null && module != null) {
                next = host.dispatch(WorkspaceAction.BindWingSlot(side, module))
            }
            if (curve != null) {
                next = host.dispatch(WorkspaceAction.SetWingCurveDegrees(curve))
            }
            if (width != null) {
                next = host.dispatch(WorkspaceAction.SetWingWidthDp(width))
            }
            AcpExecutionEnvelope(
                ok = true,
                tool = "layout.configure_wing",
                effect = AcpEffectClass.UI_WRITE,
                summary = "Updated cockpit wing configuration",
                result = jsonObject {
                    put("leftVisible", next.leftWingVisible)
                    put("leftModule", next.leftWingModule.name)
                    put("rightVisible", next.rightWingVisible)
                    put("rightModule", next.rightWingModule.name)
                    put("curveDegrees", next.effectiveWingCurveDegrees)
                    put("widthDp", next.effectiveWingWidthDp)
                },
            )
        }

        register(
            name = "layout.toggle_overhead_deck",
            effect = AcpEffectClass.UI_WRITE,
            description = "Expand or collapse the top overhead status deck.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("expanded") { put("type", "boolean") }
                }
            },
        ) { _, args ->
            val desired = args.bool("expanded")
            val current = host.getState().expandedTopDeck
            val next = if (desired == null || desired != current) {
                recordUndoPoint()
                host.dispatch(WorkspaceAction.ToggleExpandedTopDeck)
            } else {
                host.getState()
            }
            AcpExecutionEnvelope(
                ok = true,
                tool = "layout.toggle_overhead_deck",
                effect = AcpEffectClass.UI_WRITE,
                summary = if (next.expandedTopDeck) "Overhead deck expanded" else "Overhead deck collapsed",
                result = jsonObject { put("expanded", next.expandedTopDeck) },
            )
        }

        register(
            name = "layout.toggle_hybrid_overlay",
            effect = AcpEffectClass.UI_WRITE,
            description = "Switch hybrid workspace between side-by-side split and floating HUD overlay.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("overlay") { put("type", "boolean") }
                }
            },
        ) { _, args ->
            val desired = args.bool("overlay")
            val current = host.getState().hybridOverlayMode
            val next = if (desired == null || desired != current) {
                recordUndoPoint()
                host.dispatch(WorkspaceAction.ToggleHybridOverlayMode)
            } else {
                host.getState()
            }
            AcpExecutionEnvelope(
                ok = true,
                tool = "layout.toggle_hybrid_overlay",
                effect = AcpEffectClass.UI_WRITE,
                summary = if (next.hybridOverlayMode) "Hybrid overlay mode ON" else "Hybrid split mode ON",
                result = jsonObject { put("hybridOverlayMode", next.hybridOverlayMode) },
            )
        }

        register(
            name = "window.set_open",
            effect = AcpEffectClass.UI_WRITE,
            description = "Open or close an auxiliary spatial window (stream, cinema, dashboard, volume, devtools, left_wing, right_wing).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("window") {
                        put("type", "string")
                        putStringArray("enum", listOf("stream", "cinema", "dashboard", "volume", "devtools", "left_wing", "right_wing"))
                    }
                    putObject("open") { put("type", "boolean") }
                }
                putStringArray("required", listOf("window", "open"))
            },
        ) { _, args ->
            val key = args.str("window").orEmpty().trim().lowercase(Locale.ROOT)
            val open = args.bool("open")
                ?: return@register invalidArg("window.set_open", AcpEffectClass.UI_WRITE, "Missing boolean 'open'", "Pass open=true or open=false")
            val outcome = host.openOrCloseWindow(key, open)
            AcpExecutionEnvelope(
                ok = outcome.ok,
                tool = "window.set_open",
                effect = AcpEffectClass.UI_WRITE,
                summary = outcome.summary,
                result = outcome.payload,
                error = outcome.error,
                fixHint = outcome.fixHint,
            )
        }

        register(
            name = "theme.set_ui_skin",
            effect = AcpEffectClass.UI_WRITE,
            description = "Switch the spatial UI glass theme (AUTO, ALPINE_GLASS, MIDNIGHT_COCKPIT, WARM_ATELIER, MR_ADAPTIVE, CYBER_HUD, ZEN_PAPER).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("skin") {
                        put("type", "string")
                        putStringArray("enum", listOf("AUTO") + SpatialUiThemeId.entries.map { it.name })
                    }
                }
                putStringArray("required", listOf("skin"))
            },
        ) { _, args ->
            val raw = args.str("skin").orEmpty().trim()
            val themeId = if (raw.equals("AUTO", ignoreCase = true) || raw.isEmpty()) {
                null
            } else {
                parseEnumLoose(SpatialUiThemeId.entries, raw)
                    ?: return@register invalidArg(
                        "theme.set_ui_skin",
                        AcpEffectClass.UI_WRITE,
                        "Unknown UI skin '$raw'",
                        "Use AUTO or one of: ${SpatialUiThemeId.entries.joinToString { it.name }}",
                    )
            }
            recordUndoPoint()
            val next = host.dispatch(WorkspaceAction.SetUiThemeOverride(themeId))
            AcpExecutionEnvelope(
                ok = true,
                tool = "theme.set_ui_skin",
                effect = AcpEffectClass.UI_WRITE,
                summary = "Switched UI skin to ${next.effectiveUiTheme.name}",
                result = jsonObject {
                    put("uiThemeOverride", next.uiThemeOverride?.name ?: "AUTO")
                    put("effectiveUiTheme", next.effectiveUiTheme.name)
                },
            )
        }

        register(
            name = "environment.switch",
            effect = AcpEffectClass.UI_WRITE,
            description = "Switch spatial immersion/environment: 'shared_space' (PICO OS 6 native system environment), 'mr_passthrough' (Mixed Reality passthrough), 'pico_system_env_picker' (open PICO OS 6 environment picker), or a built-in pack id.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("target") { put("type", "string") }
                }
                putStringArray("required", listOf("target"))
            },
        ) { _, args ->
            val target = args.str("target").orEmpty().trim().lowercase(Locale.ROOT)
            if (target.isEmpty()) {
                return@register invalidArg(
                    "environment.switch",
                    AcpEffectClass.UI_WRITE,
                    "Missing non-empty 'target'",
                    "Use shared_space, mr_passthrough, pico_system_env_picker, or a pack id.",
                )
            }
            when (target) {
                "shared_space", "pico_shared_space", "exit_stage" -> {
                    recordUndoPoint()
                    val next = host.dispatch(WorkspaceAction.ExitStage)
                    AcpExecutionEnvelope(
                        ok = true,
                        tool = "environment.switch",
                        effect = AcpEffectClass.UI_WRITE,
                        summary = "Returned to Shared Space (native PICO OS 6 environment)",
                        result = jsonObject { put("spaceMode", next.spaceModeLabel) },
                    )
                }
                "mr", "mr_passthrough", "passthrough", EnvironmentPackRegistry.ID_MR_PASSTHROUGH -> {
                    recordUndoPoint()
                    val next = host.dispatch(WorkspaceAction.SwitchSceneOnly(EnvironmentPackRegistry.ID_MR_PASSTHROUGH))
                    AcpExecutionEnvelope(
                        ok = true,
                        tool = "environment.switch",
                        effect = AcpEffectClass.UI_WRITE,
                        summary = "Entered MR Passthrough mode",
                        result = jsonObject {
                            put("spaceMode", next.spaceModeLabel)
                            put("environmentPackId", next.activeEnvironmentPackId)
                        },
                    )
                }
                "pico_system_env_picker", "system_picker" -> {
                    recordUndoPoint()
                    host.dispatch(WorkspaceAction.ExitStage)
                    val res = host.openPicoSystemEnvironmentPicker()
                    AcpExecutionEnvelope(
                        ok = res.ok,
                        tool = "environment.switch",
                        effect = AcpEffectClass.UI_WRITE,
                        summary = res.summary,
                        result = res.payload,
                        error = res.error,
                    )
                }
                else -> {
                    val match = host.getState().environmentPacks.firstOrNull {
                        it.id.equals(target, ignoreCase = true) ||
                            it.nameEn.contains(target, ignoreCase = true) ||
                            it.nameZh.contains(target, ignoreCase = true)
                    } ?: return@register invalidArg(
                        "environment.switch",
                        AcpEffectClass.UI_WRITE,
                        "Unknown environment target '$target'",
                        "Use shared_space, mr_passthrough, pico_system_env_picker, or call workspace.list_capabilities.",
                    )
                    recordUndoPoint()
                    val next = host.dispatch(WorkspaceAction.SwitchSceneOnly(match.id))
                    AcpExecutionEnvelope(
                        ok = true,
                        tool = "environment.switch",
                        effect = AcpEffectClass.UI_WRITE,
                        summary = "Switched environment to ${match.nameEn}",
                        result = jsonObject {
                            put("environmentPackId", next.activeEnvironmentPackId)
                            put("spaceMode", next.spaceModeLabel)
                        },
                    )
                }
            }
        }

        register(
            name = "app.set_language",
            effect = AcpEffectClass.UI_WRITE,
            description = "Set app display language ('zh', 'en', or 'system').",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("language") {
                        put("type", "string")
                        putStringArray("enum", listOf("zh", "en", "system"))
                    }
                }
                putStringArray("required", listOf("language"))
            },
        ) { _, args ->
            val raw = args.str("language").orEmpty().trim().lowercase(Locale.ROOT)
            val lang = when (raw) {
                "zh", "zh-cn", "chinese" -> AppLanguage.ZH_CN
                "en", "en-us", "english" -> AppLanguage.EN_US
                "system", "auto" -> AppLanguage.SYSTEM
                else -> return@register invalidArg("app.set_language", AcpEffectClass.UI_WRITE, "Unsupported language '$raw'", "Use zh, en, or system")
            }
            recordUndoPoint()
            val next = host.dispatch(WorkspaceAction.SetLanguage(lang))
            AcpExecutionEnvelope(
                ok = true,
                tool = "app.set_language",
                effect = AcpEffectClass.UI_WRITE,
                summary = "Language set to ${next.language.name}",
                result = jsonObject { put("language", next.language.name) },
            )
        }

        register(
            name = "input.configure",
            effect = AcpEffectClass.UI_WRITE,
            description = "Configure spatial input: controlMode ('eye_gaze_pinch' or 'hand_laser_precision'), eyeGazeCursor (bool), longPinchRightClick (bool), streamMouseMode (bool), or openSystemDialog (bool) to launch PICO OS 6 interaction settings.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("controlMode") {
                        put("type", "string")
                        putStringArray("enum", listOf("eye_gaze_pinch", "hand_laser_precision"))
                    }
                    putObject("eyeGazeCursor") { put("type", "boolean") }
                    putObject("longPinchRightClick") { put("type", "boolean") }
                    putObject("streamMouseMode") { put("type", "boolean") }
                    putObject("openSystemDialog") { put("type", "boolean") }
                }
            },
        ) { _, args ->
            val parsedMode = args.str("controlMode")?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                when (raw.lowercase(Locale.ROOT)) {
                    "eye_gaze_pinch", "eye", "gaze" -> StreamControlMode.EYE_GAZE_PINCH
                    "hand_laser_precision", "hand_laser", "laser" -> StreamControlMode.HAND_LASER_PRECISION
                    else -> return@register invalidArg("input.configure", AcpEffectClass.UI_WRITE, "Invalid controlMode '$raw'", "Use eye_gaze_pinch or hand_laser_precision")
                }
            }
            val eyeCursor = args.bool("eyeGazeCursor")
            val longPinch = args.bool("longPinchRightClick")
            val mouseMode = args.bool("streamMouseMode")
            val openDialog = args.bool("openSystemDialog") == true
            var next = host.getState()
            val willMutate = (parsedMode != null && parsedMode != next.streamControlMode) ||
                (eyeCursor != null && eyeCursor != next.eyeGazeCursorEnabled) ||
                (longPinch != null && longPinch != next.longPinchRightClickEnabled) ||
                (mouseMode != null && mouseMode != next.streamMouseModeEnabled)
            if (willMutate) recordUndoPoint()
            parsedMode?.let { mode ->
                if (next.streamControlMode != mode) next = host.dispatch(WorkspaceAction.SetStreamControlMode(mode))
            }
            eyeCursor?.let { desired ->
                if (next.eyeGazeCursorEnabled != desired) next = host.dispatch(WorkspaceAction.ToggleEyeGazeCursor)
            }
            longPinch?.let { desired ->
                if (next.longPinchRightClickEnabled != desired) next = host.dispatch(WorkspaceAction.ToggleLongPinchRightClick)
            }
            mouseMode?.let { desired ->
                if (next.streamMouseModeEnabled != desired) next = host.dispatch(WorkspaceAction.ToggleStreamMouseMode)
            }
            var dialogNote: String? = null
            if (openDialog) {
                dialogNote = host.openPicoInteractionDialog().summary
            }
            AcpExecutionEnvelope(
                ok = true,
                tool = "input.configure",
                effect = AcpEffectClass.UI_WRITE,
                summary = dialogNote ?: "Updated spatial input configuration (${next.streamControlMode.name})",
                result = jsonObject {
                    put("controlMode", next.streamControlMode.name)
                    put("eyeGazeCursor", next.eyeGazeCursorEnabled)
                    put("longPinchRightClick", next.longPinchRightClickEnabled)
                    put("streamMouseMode", next.streamMouseModeEnabled)
                },
            )
        }

        register(
            name = "cinema.control",
            effect = AcpEffectClass.UI_WRITE,
            description = "Control spatial cinema playback: playing (bool), volume (0.0..1.0), aspectRatio ('16:9' or '21:9'), theaterDimming (bool), audioDucking (bool).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("playing") { put("type", "boolean") }
                    putObject("volume") { put("type", "number") }
                    putObject("aspectRatio") {
                        put("type", "string")
                        putStringArray("enum", listOf("16:9", "21:9"))
                    }
                    putObject("theaterDimming") { put("type", "boolean") }
                    putObject("audioDucking") { put("type", "boolean") }
                }
            },
        ) { _, args ->
            val playing = args.bool("playing")
            val vol = args.float("volume")?.coerceIn(0f, 1f)
            val ratio = args.str("aspectRatio")?.trim()?.let { raw ->
                when (raw) {
                    "16:9", "WIDESCREEN_16_9" -> CinemaAspectRatio.WIDESCREEN_16_9
                    "21:9", "CINEMASCOPE_21_9" -> CinemaAspectRatio.CINEMASCOPE_21_9
                    else -> return@register invalidArg("cinema.control", AcpEffectClass.UI_WRITE, "Invalid aspectRatio '$raw'", "Use 16:9 or 21:9")
                }
            }
            val dim = args.bool("theaterDimming")
            val duck = args.bool("audioDucking")
            recordUndoPoint()
            val next = host.dispatch(
                WorkspaceAction.UpdateCinemaState { c ->
                    c.copy(
                        isPlaying = playing ?: c.isPlaying,
                        volume = vol ?: c.volume,
                        aspectRatio = ratio ?: c.aspectRatio,
                        theaterDimming = dim ?: c.theaterDimming,
                        audioDuckingEnabled = duck ?: c.audioDuckingEnabled,
                    )
                },
            )
            AcpExecutionEnvelope(
                ok = true,
                tool = "cinema.control",
                effect = AcpEffectClass.UI_WRITE,
                summary = "Cinema updated (playing=${next.cinemaState.isPlaying}, volume=${(next.cinemaState.volume * 100).toInt()}%)",
                result = jsonObject {
                    put("playing", next.cinemaState.isPlaying)
                    put("volume", next.cinemaState.volume)
                    put("aspectRatio", next.cinemaState.aspectRatio.label)
                    put("theaterDimming", next.cinemaState.theaterDimming)
                    put("audioDucking", next.cinemaState.audioDuckingEnabled)
                },
            )
        }

        register(
            name = "stream.control",
            effect = AcpEffectClass.REMOTE_CONTROL,
            description = "Inspect or control the AetherDesk PC desktop stream: command ('status', 'connect', 'disconnect', 'set_quality'), optional qualityPreset ('smooth', 'sharp', 'bandwidth_saver'; legacy aliases are normalized).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("command") {
                        put("type", "string")
                        putStringArray("enum", listOf("status", "connect", "disconnect", "set_quality"))
                    }
                    putObject("qualityPreset") {
                        put("type", "string")
                        putStringArray("enum", listOf("smooth", "sharp", "bandwidth_saver"))
                    }
                }
                putStringArray("required", listOf("command"))
            },
        ) { ctx, args ->
            val cmd = args.str("command").orEmpty().trim().lowercase(Locale.ROOT)
            if (cmd == "status") {
                val st = host.getStreamStatus()
                val redactNetwork = ctx.callerKind == CallerKind.REMOTE_A2A_PEER
                val hostLabel = if (redactNetwork && st.hostName.isNotBlank()) "[REDACTED]" else st.hostName
                val safeHostLabel = SensitiveRedactor.redactText(hostLabel, 96)
                return@register AcpExecutionEnvelope(
                    ok = true,
                    tool = "stream.control",
                    effect = AcpEffectClass.READ,
                    summary = if (st.connected) "PC stream connected ($safeHostLabel)" else "PC stream disconnected",
                    result = streamSnapshotJson(st, redactNetwork = redactNetwork),
                )
            }
            val outcome = host.controlStream(cmd, args.str("qualityPreset")?.let(AetherTargetValidator::normalizeQualityPreset))
            AcpExecutionEnvelope(
                ok = outcome.ok,
                tool = "stream.control",
                effect = AcpEffectClass.REMOTE_CONTROL,
                summary = outcome.summary,
                result = outcome.payload,
                error = outcome.error,
                fixHint = outcome.fixHint,
            )
        }

        register(
            name = "stream.send_input",
            effect = AcpEffectClass.DESTRUCTIVE,
            description = "Send remote input to the connected AetherDesk PC stream: action ('click', 'right_click', 'type_text', 'shortcut'), normalized x/y in [0,1], text, or shortcut ('esc', 'tab', 'ctrl_c', 'ctrl_v', 'alt_tab', 'win_d', 'task_mgr').",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("action") {
                        put("type", "string")
                        putStringArray("enum", listOf("click", "right_click", "type_text", "shortcut"))
                    }
                    putObject("x") { put("type", "number") }
                    putObject("y") { put("type", "number") }
                    putObject("text") { put("type", "string") }
                    putObject("shortcut") { put("type", "string") }
                }
                putStringArray("required", listOf("action"))
            },
        ) { _, args ->
            val action = args.str("action").orEmpty().trim().lowercase(Locale.ROOT)
            val outcome = host.sendStreamInput(
                action = action,
                x = args.float("x"),
                y = args.float("y"),
                button = if (action == "right_click") "right" else "left",
                text = args.str("text"),
                shortcut = args.str("shortcut"),
            )
            AcpExecutionEnvelope(
                ok = outcome.ok,
                tool = "stream.send_input",
                effect = AcpEffectClass.DESTRUCTIVE,
                summary = outcome.summary,
                result = outcome.payload,
                error = outcome.error,
                fixHint = outcome.fixHint,
            )
        }

        register(
            name = "a2a.discover_agents",
            effect = AcpEffectClass.READ,
            description = "Discover remote AI Agents (codex, claude, agy, pi, etc.) registered on paired AetherDesk A2A Hub peers over E2EE QUIC.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("skillFilter") { put("type", "string") }
                }
            },
        ) { _, args ->
            val agents = host.discoverRemoteAgents(args.str("skillFilter"))
            AcpExecutionEnvelope(
                ok = true,
                tool = "a2a.discover_agents",
                effect = AcpEffectClass.READ,
                summary = "Discovered ${agents.size} remote A2A agents",
                result = jsonObject {
                    put("count", agents.size)
                    putArray("agents", agents.map { a ->
                        jsonObject {
                            put("peerId", a.peerId)
                            put("peerName", a.peerName)
                            put("agentId", a.agentId)
                            put("name", a.name)
                            put("description", a.description)
                            put("adapter", a.adapter)
                            put("available", a.available)
                            putStringArray("skills", a.skills)
                        }
                    })
                },
            )
        }

        register(
            name = "a2a.send_task",
            effect = AcpEffectClass.REMOTE_CONTROL,
            description = "Delegate a task to a remote AI Agent registered on an AetherDesk A2A Hub peer (e.g. agentId='codex', 'claude', 'agy', or 'pi').",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("agentId") { put("type", "string") }
                    putObject("prompt") { put("type", "string") }
                    putObject("peerRef") { put("type", "string") }
                }
                putStringArray("required", listOf("agentId", "prompt"))
            },
        ) { _, args ->
            val agentId = args.str("agentId").orEmpty().trim()
            val prompt = args.str("prompt").orEmpty().trim()
            if (agentId.isEmpty() || prompt.isEmpty()) {
                return@register invalidArg("a2a.send_task", AcpEffectClass.REMOTE_CONTROL, "agentId and prompt are required", "Call a2a.discover_agents first to see available agentId values.")
            }
            val res = host.sendRemoteA2aTask(agentId, prompt, args.str("peerRef"))
            AcpExecutionEnvelope(
                ok = res.ok,
                tool = "a2a.send_task",
                effect = AcpEffectClass.REMOTE_CONTROL,
                summary = if (res.ok) "Remote agent '$agentId' replied (${res.state})" else "Remote agent '$agentId' failed: ${res.error}",
                result = jsonObject {
                    put("taskId", res.taskId)
                    put("state", res.state)
                    put("replyText", res.replyText)
                },
                error = res.error,
            )
        }

        register(
            name = "a2a.get_or_cancel_task",
            effect = AcpEffectClass.REMOTE_CONTROL,
            description = "Inspect or cancel an active remote A2A task by taskId and agentId.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("taskId") { put("type", "string") }
                    putObject("agentId") { put("type", "string") }
                    putObject("cancel") { put("type", "boolean") }
                    putObject("peerRef") { put("type", "string") }
                }
                putStringArray("required", listOf("taskId", "agentId"))
            },
        ) { _, args ->
            val taskId = args.str("taskId").orEmpty().trim()
            val agentId = args.str("agentId").orEmpty().trim()
            val cancel = args.bool("cancel") ?: false
            if (taskId.isEmpty() || agentId.isEmpty()) {
                return@register invalidArg("a2a.get_or_cancel_task", AcpEffectClass.REMOTE_CONTROL, "taskId and agentId are required", "Provide taskId returned by a2a.send_task.")
            }
            val res = host.queryOrCancelRemoteA2aTask(taskId, agentId, cancel, args.str("peerRef"))
            AcpExecutionEnvelope(
                ok = res.ok,
                tool = "a2a.get_or_cancel_task",
                effect = AcpEffectClass.REMOTE_CONTROL,
                summary = if (res.ok) "Task $taskId state=${res.state}" else "Task query failed: ${res.error}",
                result = jsonObject {
                    put("taskId", res.taskId.ifBlank { taskId })
                    put("state", res.state)
                    put("replyText", res.replyText)
                },
                error = res.error,
            )
        }

        register(
            name = "web.search",
            effect = AcpEffectClass.READ,
            description = "Search the live web for current news, documentation, weather, or factual answers. Returns structured titles, URLs, and snippets.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("query") { put("type", "string") }
                    putObject("maxResults") { put("type", "integer") }
                    putObject("lang") { put("type", "string") }
                }
                putStringArray("required", listOf("query"))
            },
        ) { _, args ->
            val query = args.str("query").orEmpty().trim()
            if (query.isEmpty()) {
                return@register invalidArg("web.search", AcpEffectClass.READ, "Missing search query", "Pass a non-empty 'query' string.")
            }
            val limit = (args.int("maxResults") ?: 5).coerceIn(1, 8)
            val lang = args.str("lang")?.trim()?.ifEmpty { "zh-CN" } ?: "zh-CN"
            val items = host.webSearch(query, limit, lang)
            AcpExecutionEnvelope(
                ok = true,
                tool = "web.search",
                effect = AcpEffectClass.READ,
                summary = "Found ${items.size} web results for '$query'",
                result = jsonObject {
                    put("query", query)
                    put("count", items.size)
                    putArray("results", items.map { item ->
                        jsonObject {
                            put("title", item.title)
                            put("url", item.url)
                            put("snippet", item.snippet)
                            put("source", item.source)
                        }
                    })
                },
            )
        }

        register(
            name = "agent.spawn_subagent",
            effect = AcpEffectClass.READ,
            description = "Delegate one or up to 3 independent research/analysis subtasks to isolated child subagents (with web.search, A2A discovery, MCP, and Skills access; non-recursive). Pass either 'role'+'prompt' or 'tasks' array.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("role") { put("type", "string") }
                    putObject("prompt") { put("type", "string") }
                    putObject("tasks") {
                        put("type", "array")
                        putObject("items") {
                            put("type", "object")
                            putObject("properties") {
                                putObject("role") { put("type", "string") }
                                putObject("prompt") { put("type", "string") }
                            }
                            putStringArray("required", listOf("prompt"))
                        }
                    }
                }
            },
        ) { _, args ->
            val parsedTasks = ArrayList<AcpSubagentTaskSpec>()
            args.arr("tasks")?.items.orEmpty().forEachIndexed { idx, item ->
                val obj = item as? JsonObject ?: return@forEachIndexed
                val p = obj.str("prompt").orEmpty().trim()
                if (p.isNotEmpty()) {
                    parsedTasks += AcpSubagentTaskSpec(
                        role = obj.str("role").orEmpty().trim().ifEmpty { "Subagent-${idx + 1}" },
                        prompt = p,
                    )
                }
            }
            if (parsedTasks.isEmpty()) {
                val p = args.str("prompt").orEmpty().trim()
                if (p.isNotEmpty()) {
                    parsedTasks += AcpSubagentTaskSpec(
                        role = args.str("role").orEmpty().trim().ifEmpty { "Research Subagent" },
                        prompt = p,
                    )
                }
            }
            if (parsedTasks.isEmpty()) {
                return@register invalidArg(
                    "agent.spawn_subagent",
                    AcpEffectClass.READ,
                    "Missing subagent prompt or tasks",
                    "Pass prompt='...' (with optional role) or tasks=[{role, prompt}].",
                )
            }
            val bounded = parsedTasks.take(3)
            val reports = host.runSubagents(bounded)
            val okCount = reports.count { it.ok }
            AcpExecutionEnvelope(
                ok = okCount > 0,
                tool = "agent.spawn_subagent",
                effect = AcpEffectClass.READ,
                summary = "Completed $okCount/${reports.size} subagent task(s)",
                result = jsonObject {
                    put("count", reports.size)
                    putArray("reports", reports.map { r ->
                        jsonObject {
                            put("role", r.role)
                            put("ok", r.ok)
                            put("replyText", r.replyText)
                            put("toolCount", r.toolCount)
                            if (r.error != null) put("error", r.error)
                        }
                    })
                },
                error = if (okCount == 0) reports.firstOrNull()?.error ?: "All subagents failed" else null,
            )
        }

        register(
            name = "mcp.list_servers",
            effect = AcpEffectClass.READ,
            description = "List configured local/remote MCP servers and discover their exposed tools via JSON-RPC 2.0 tools/list.",
            schema = emptySchema(),
        ) { _, _ ->
            val servers = host.listMcpServers()
            val totalTools = servers.sumOf { it.tools.size }
            AcpExecutionEnvelope(
                ok = true,
                tool = "mcp.list_servers",
                effect = AcpEffectClass.READ,
                summary = "Inspected ${servers.size} MCP server(s), $totalTools tool(s)",
                result = jsonObject {
                    put("count", servers.size)
                    putArray("servers", servers.map { s ->
                        jsonObject {
                            put("name", s.name)
                            put("endpointUrl", SensitiveRedactor.redactUrl(s.endpointUrl))
                            put("connected", s.connected)
                            if (s.error != null) put("error", s.error)
                            putArray("tools", s.tools.map { t ->
                                jsonObject {
                                    put("name", t.name)
                                    put("description", t.description)
                                }
                            })
                        }
                    })
                },
            )
        }

        register(
            name = "mcp.call_tool",
            effect = AcpEffectClass.DESTRUCTIVE,
            description = "Invoke a tool on a configured MCP server via JSON-RPC 2.0 tools/call.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("server") { put("type", "string") }
                    putObject("tool") { put("type", "string") }
                    putObject("arguments") { put("type", "object") }
                }
                putStringArray("required", listOf("server", "tool"))
            },
        ) { _, args ->
            val server = args.str("server").orEmpty().trim()
            val tool = args.str("tool").orEmpty().trim()
            if (server.isEmpty() || tool.isEmpty()) {
                return@register invalidArg("mcp.call_tool", AcpEffectClass.DESTRUCTIVE, "server and tool are required", "Call mcp.list_servers first to inspect available servers and tools.")
            }
            val toolArgs = args.obj("arguments") ?: JsonObject()
            val outcome = host.callMcpTool(server, tool, toolArgs)
            AcpExecutionEnvelope(
                ok = outcome.ok,
                tool = "mcp.call_tool",
                effect = AcpEffectClass.DESTRUCTIVE,
                summary = outcome.summary,
                result = outcome.payload,
                error = outcome.error,
                fixHint = outcome.fixHint,
            )
        }

        register(
            name = "skills.list",
            effect = AcpEffectClass.READ,
            description = "List all available built-in, local device, and discovered remote A2A agent skills.",
            schema = emptySchema(),
        ) { _, _ ->
            val skills = host.listSkills()
            AcpExecutionEnvelope(
                ok = true,
                tool = "skills.list",
                effect = AcpEffectClass.READ,
                summary = "Listed ${skills.size} available skill(s)",
                result = jsonObject {
                    put("count", skills.size)
                    putArray("skills", skills.map { sk ->
                        jsonObject {
                            put("id", sk.id)
                            put("name", sk.name)
                            put("description", sk.description)
                            put("source", sk.source)
                        }
                    })
                },
            )
        }

        register(
            name = "skills.load",
            effect = AcpEffectClass.READ,
            description = "Load the full instruction document for a specific skill by its skillId.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("skillId") { put("type", "string") }
                }
                putStringArray("required", listOf("skillId"))
            },
        ) { _, args ->
            val id = args.str("skillId").orEmpty().trim()
            if (id.isEmpty()) {
                return@register invalidArg("skills.load", AcpEffectClass.READ, "Missing skillId", "Call skills.list first.")
            }
            val doc = host.loadSkill(id)
                ?: return@register AcpExecutionEnvelope(
                    ok = false,
                    tool = "skills.load",
                    effect = AcpEffectClass.READ,
                    summary = "Skill '$id' not found",
                    error = "SKILL_NOT_FOUND",
                    fixHint = "Call skills.list to see valid skill IDs.",
                )
            AcpExecutionEnvelope(
                ok = true,
                tool = "skills.load",
                effect = AcpEffectClass.READ,
                summary = "Loaded skill '${doc.name}' (${doc.source})",
                result = jsonObject {
                    put("id", doc.id)
                    put("name", doc.name)
                    put("source", doc.source)
                    put("instructions", doc.instructions)
                },
            )
        }

        register(
            name = "web.fetch",
            effect = AcpEffectClass.READ,
            description = "Safely fetch and extract readable text from a public HTTPS web page URL (blocks private/loopback hosts).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("url") { put("type", "string") }
                    putObject("maxChars") { put("type", "integer") }
                }
                putStringArray("required", listOf("url"))
            },
        ) { _, args ->
            val url = args.str("url").orEmpty().trim()
            if (url.isEmpty()) {
                return@register invalidArg("web.fetch", AcpEffectClass.READ, "Missing url", "Pass a public https:// URL.")
            }
            val maxChars = (args.int("maxChars") ?: 5_000).coerceIn(500, 10_000)
            val fetched = host.webFetch(url, maxChars)
            AcpExecutionEnvelope(
                ok = fetched.ok,
                tool = "web.fetch",
                effect = AcpEffectClass.READ,
                summary = if (fetched.ok) "Fetched '${fetched.title.ifBlank { fetched.url }}' (${fetched.content.length} chars)" else "Web fetch failed: ${fetched.error}",
                result = jsonObject {
                    put("url", fetched.url)
                    put("title", fetched.title)
                    put("content", fetched.content)
                },
                error = fetched.error,
            )
        }

        register(
            name = "workspace.list_files",
            effect = AcpEffectClass.READ,
            description = "List files and notes stored inside the app-private agent workspace sandbox (e.g. notes/, skills/, tasks/).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("subDir") { put("type", "string") }
                }
            },
        ) { _, args ->
            val subDir = args.str("subDir").orEmpty().trim()
            val files = host.listWorkspaceFiles(subDir)
            AcpExecutionEnvelope(
                ok = true,
                tool = "workspace.list_files",
                effect = AcpEffectClass.READ,
                summary = "Listed ${files.size} workspace file(s)",
                result = jsonObject {
                    put("subDir", subDir)
                    put("count", files.size)
                    putArray("files", files.map { f ->
                        jsonObject {
                            put("path", f.path)
                            put("sizeBytes", f.sizeBytes)
                            put("lastModifiedMs", f.lastModifiedMs)
                            put("isDirectory", f.isDirectory)
                        }
                    })
                },
            )
        }

        register(
            name = "workspace.read_file",
            effect = AcpEffectClass.READ,
            description = "Read UTF-8 text from a file inside the app-private agent workspace sandbox (relative path only).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("path") { put("type", "string") }
                    putObject("maxChars") { put("type", "integer") }
                }
                putStringArray("required", listOf("path"))
            },
        ) { _, args ->
            val path = args.str("path").orEmpty().trim()
            if (path.isEmpty()) {
                return@register invalidArg("workspace.read_file", AcpEffectClass.READ, "Missing path", "Pass a relative path inside the workspace sandbox, e.g. 'notes/todo.md'.")
            }
            val maxChars = (args.int("maxChars") ?: 12_000).coerceIn(256, 32_000)
            val outcome = host.readWorkspaceFile(path, maxChars)
            AcpExecutionEnvelope(
                ok = outcome.ok,
                tool = "workspace.read_file",
                effect = AcpEffectClass.READ,
                summary = outcome.summary,
                result = outcome.payload,
                error = outcome.error,
                fixHint = outcome.fixHint,
            )
        }

        register(
            name = "workspace.write_file",
            effect = AcpEffectClass.UI_WRITE,
            description = "Create, overwrite, or append a UTF-8 text/Markdown/JSON file inside the app-private agent workspace sandbox (max 256KB).",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("path") { put("type", "string") }
                    putObject("content") { put("type", "string") }
                    putObject("append") { put("type", "boolean") }
                }
                putStringArray("required", listOf("path", "content"))
            },
        ) { _, args ->
            val path = args.str("path").orEmpty().trim()
            val content = args.str("content") ?: ""
            val append = args.bool("append") ?: false
            if (path.isEmpty()) {
                return@register invalidArg("workspace.write_file", AcpEffectClass.UI_WRITE, "Missing path", "Pass a relative path like 'notes/summary.md'.")
            }
            val outcome = host.writeWorkspaceFile(path, content, append)
            AcpExecutionEnvelope(
                ok = outcome.ok,
                tool = "workspace.write_file",
                effect = AcpEffectClass.UI_WRITE,
                summary = outcome.summary,
                result = outcome.payload,
                error = outcome.error,
                fixHint = outcome.fixHint,
            )
        }

        register(
            name = "workspace.delete_file",
            effect = AcpEffectClass.DESTRUCTIVE,
            description = "Delete a file inside the app-private agent workspace sandbox.",
            schema = jsonObject {
                put("type", "object")
                putObject("properties") {
                    putObject("path") { put("type", "string") }
                }
                putStringArray("required", listOf("path"))
            },
        ) { _, args ->
            val path = args.str("path").orEmpty().trim()
            if (path.isEmpty()) {
                return@register invalidArg("workspace.delete_file", AcpEffectClass.DESTRUCTIVE, "Missing path", "Pass a relative file path to delete.")
            }
            val outcome = host.deleteWorkspaceFile(path)
            AcpExecutionEnvelope(
                ok = outcome.ok,
                tool = "workspace.delete_file",
                effect = AcpEffectClass.DESTRUCTIVE,
                summary = outcome.summary,
                result = outcome.payload,
                error = outcome.error,
                fixHint = outcome.fixHint,
            )
        }
    }

    private fun emptySchema(): JsonObject = jsonObject {
        put("type", "object")
        putObject("properties") {}
    }

    private fun invalidArg(
        tool: String,
        effect: AcpEffectClass,
        error: String,
        fixHint: String,
    ): AcpExecutionEnvelope = AcpExecutionEnvelope(
        ok = false,
        tool = tool,
        effect = effect,
        summary = error,
        error = error,
        fixHint = fixHint,
    )

    private fun <T : Enum<T>> parseEnumLoose(values: List<T>, raw: String): T? {
        val norm = raw.trim().replace('-', '_').replace(' ', '_')
        return values.firstOrNull { it.name.equals(norm, ignoreCase = true) }
    }

    private fun stateSnapshotJson(
        s: WorkspaceState,
        stream: AcpStreamStatusSnapshot,
        redactNetwork: Boolean = false,
    ): JsonObject = jsonObject {
        put("topology", s.activeWindowTopology.name)
        put("centerDeck", s.centerDeckModule.name)
        put("spaceMode", s.spaceModeLabel)
        put("stageMode", s.activeStageMode?.name ?: "SHARED_SPACE")
        put("environmentPackId", s.activeEnvironmentPackId)
        put("uiTheme", s.effectiveUiTheme.name)
        put("language", s.language.name)
        put("leftWingVisible", s.leftWingVisible)
        put("leftWingModule", s.leftWingModule.name)
        put("rightWingVisible", s.rightWingVisible)
        put("rightWingModule", s.rightWingModule.name)
        put("wingCurveDegrees", s.effectiveWingCurveDegrees)
        put("wingWidthDp", s.effectiveWingWidthDp)
        put("expandedTopDeck", s.expandedTopDeck)
        put("hybridOverlayMode", s.hybridOverlayMode)
        put("streamControlMode", s.streamControlMode.name)
        put("eyeGazeCursorEnabled", s.eyeGazeCursorEnabled)
        put("longPinchRightClickEnabled", s.longPinchRightClickEnabled)
        put("streamMouseModeEnabled", s.streamMouseModeEnabled)
        putStringArray("openWindowIds", s.openWindowIds.toList().sorted())
        putObject("cinema") {
            put("playing", s.cinemaState.isPlaying)
            put("volume", s.cinemaState.volume)
            put("aspectRatio", s.cinemaState.aspectRatio.label)
            put("theaterDimming", s.cinemaState.theaterDimming)
            put("audioDucking", s.cinemaState.audioDuckingEnabled)
        }
        put("stream", streamSnapshotJson(stream, redactNetwork = redactNetwork))
    }

    private fun streamSnapshotJson(
        st: AcpStreamStatusSnapshot,
        redactNetwork: Boolean = false,
    ): JsonObject = jsonObject {
        put("paired", st.paired)
        put("hostId", if (redactNetwork && st.hostId.isNotBlank()) "[REDACTED]" else st.hostId)
        put("hostName", if (redactNetwork && st.hostName.isNotBlank()) "[REDACTED]" else st.hostName)
        put("directAddr", if (redactNetwork && st.directAddr.isNotBlank()) "[REDACTED]" else st.directAddr)
        put("connected", st.connected)
        put("connecting", st.connecting)
        put("fps", st.fps)
        put("rttMs", st.rttMs)
        put("qualityPreset", AetherTargetValidator.normalizeQualityPreset(st.qualityPreset))
    }
}
