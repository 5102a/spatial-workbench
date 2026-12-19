package com.spatialworkbench.acp.security

import com.spatialworkbench.acp.AcpEffectClass
import com.spatialworkbench.acp.CallerKind
import com.spatialworkbench.acp.ExecutionContext
import com.spatialworkbench.acp.RiskTier
import com.spatialworkbench.agentcore.json.JsonObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class CommandPolicyMeta(
    val name: String,
    val staticEffect: AcpEffectClass,
    val staticRisk: RiskTier,
    val requiresRemoteControlFlag: Boolean = false,
)

sealed interface PolicyDecision {
    val effectiveEffect: AcpEffectClass
    val effectiveRisk: RiskTier
    val reasonCode: String

    data class Allow(
        override val effectiveEffect: AcpEffectClass,
        override val effectiveRisk: RiskTier,
        override val reasonCode: String = "POLICY_ALLOW",
    ) : PolicyDecision

    data class RequireApproval(
        override val effectiveEffect: AcpEffectClass,
        override val effectiveRisk: RiskTier,
        override val reasonCode: String,
        val argsSha256: String,
        val previewRedacted: String,
        val summary: String,
    ) : PolicyDecision

    data class Deny(
        override val effectiveEffect: AcpEffectClass,
        override val effectiveRisk: RiskTier,
        override val reasonCode: String,
        val message: String,
    ) : PolicyDecision
}

/**
 * Server-side Policy Decision Point (PDP) implementing fail-closed least privilege,
 * dynamic risk elevation, taint escalation, and caller-scoped visibility filtering.
 */
class SpatialPolicyEngine(
    private val allowRemoteControl: () -> Boolean = { false },
    private val maxHopCount: Int = 3,
    private val maxToolCallsPerTask: Int = 64,
) {
    private val taskCallCounters = ConcurrentHashMap<String, AtomicInteger>()

    fun metaFor(canonicalTool: String): CommandPolicyMeta? = COMMAND_POLICIES[canonicalTool]

    fun allPolicies(): Map<String, CommandPolicyMeta> = COMMAND_POLICIES

    fun computeEffectiveClassification(
        canonicalTool: String,
        args: JsonObject,
    ): Pair<AcpEffectClass, RiskTier> {
        val meta = COMMAND_POLICIES[canonicalTool]
            ?: return AcpEffectClass.READ to RiskTier.T3_DESTRUCTIVE_OR_CONTROL
        return when (canonicalTool) {
            "stream.control" -> {
                val sub = args.str("command").orEmpty().trim().lowercase(Locale.ROOT)
                if (sub == "status") {
                    AcpEffectClass.READ to RiskTier.T0_READ_LOCAL
                } else {
                    AcpEffectClass.REMOTE_CONTROL to RiskTier.T2_EXTERNAL_OR_PERSIST
                }
            }
            "a2a.get_or_cancel_task" -> {
                val cancel = args.bool("cancel") ?: false
                if (cancel) {
                    AcpEffectClass.REMOTE_CONTROL to RiskTier.T2_EXTERNAL_OR_PERSIST
                } else {
                    AcpEffectClass.READ to RiskTier.T0_READ_LOCAL
                }
            }
            "environment.switch" -> {
                val target = args.str("target").orEmpty().trim().lowercase(Locale.ROOT)
                if (target == "pico_system_env_picker" || target == "system_picker") {
                    AcpEffectClass.UI_WRITE to RiskTier.T2_EXTERNAL_OR_PERSIST
                } else {
                    AcpEffectClass.UI_WRITE to RiskTier.T1_REVERSIBLE_UI
                }
            }
            "input.configure" -> {
                val openSystemDialog = args.bool("openSystemDialog") == true
                if (openSystemDialog) {
                    AcpEffectClass.UI_WRITE to RiskTier.T2_EXTERNAL_OR_PERSIST
                } else {
                    AcpEffectClass.UI_WRITE to RiskTier.T1_REVERSIBLE_UI
                }
            }
            "workspace.write_file" -> {
                val path = args.str("path").orEmpty()
                if (isSensitiveWritePath(path)) {
                    AcpEffectClass.DESTRUCTIVE to RiskTier.T3_DESTRUCTIVE_OR_CONTROL
                } else {
                    AcpEffectClass.UI_WRITE to RiskTier.T2_EXTERNAL_OR_PERSIST
                }
            }
            "stream.send_input" -> {
                val action = args.str("action").orEmpty().trim().lowercase(Locale.ROOT)
                if (action == "click" || action == "right_click") {
                    AcpEffectClass.DESTRUCTIVE to RiskTier.T2_EXTERNAL_OR_PERSIST
                } else {
                    AcpEffectClass.DESTRUCTIVE to RiskTier.T3_DESTRUCTIVE_OR_CONTROL
                }
            }
            "mcp.call_tool" -> {
                // Never trust MCP self-declared readOnlyHint to downgrade risk.
                AcpEffectClass.DESTRUCTIVE to RiskTier.T3_DESTRUCTIVE_OR_CONTROL
            }
            else -> meta.staticEffect to meta.staticRisk
        }
    }

    /**
     * Evaluate whether [ctx] may invoke [canonicalTool] with [args].
     *
     * Client-supplied control flags (`approved`, `autoApprove`, `risk`, `callerPeer`, etc.)
     * are strictly ignored; only server-constructed [ctx] and computed risk are trusted.
     */
    fun evaluate(
        ctx: ExecutionContext,
        canonicalTool: String,
        args: JsonObject,
        consumeBudget: Boolean = true,
    ): PolicyDecision {
        val meta = COMMAND_POLICIES[canonicalTool]
            ?: return PolicyDecision.Deny(
                effectiveEffect = AcpEffectClass.READ,
                effectiveRisk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
                reasonCode = "UNKNOWN_COMMAND",
                message = "Command '$canonicalTool' is not registered",
            )

        val (effect, risk) = computeEffectiveClassification(canonicalTool, args)

        // 1. Hop-count and per-task budget checks (hard deny).
        if (ctx.hopCount > maxHopCount) {
            return PolicyDecision.Deny(effect, risk, "HOP_LIMIT_EXCEEDED", "A2A hop limit exceeded ($maxHopCount)")
        }
        if (consumeBudget && ctx.taskId.isNotBlank()) {
            val count = taskCallCounters.computeIfAbsent(ctx.taskId) { AtomicInteger(0) }.incrementAndGet()
            if (count > maxToolCallsPerTask) {
                return PolicyDecision.Deny(effect, risk, "TASK_RATE_LIMITED", "Task tool call budget exceeded")
            }
        }

        // 2. Sandbox path escape checks on file operations (hard deny; never prompt HITL).
        if (canonicalTool == "workspace.write_file" ||
            canonicalTool == "workspace.delete_file" ||
            canonicalTool == "workspace.read_file"
        ) {
            val rawPath = args.str("path").orEmpty()
            if (rawPath.isBlank()) {
                return PolicyDecision.Deny(
                    effect,
                    risk,
                    "MISSING_PATH",
                    "Workspace file operation requires a non-empty relative path",
                )
            }
            if (!isSafeRelativePath(rawPath)) {
                return PolicyDecision.Deny(
                    effect,
                    risk,
                    "PATH_TRAVERSAL_FORBIDDEN",
                    "Unsafe workspace path rejected",
                )
            }
        }
        if (canonicalTool == "workspace.list_files") {
            val subDir = args.str("subDir").orEmpty()
            if (subDir.isNotBlank() && !isSafeRelativePath(subDir)) {
                return PolicyDecision.Deny(
                    effect,
                    risk,
                    "PATH_TRAVERSAL_FORBIDDEN",
                    "Unsafe workspace directory rejected",
                )
            }
        }

        // 3. Global remote control kill-switch (default false / fail-closed).
        val isStreamReadOnly = canonicalTool == "stream.control" &&
            args.str("command").orEmpty().trim().lowercase(Locale.ROOT) == "status"
        val isA2aCancel = canonicalTool == "a2a.get_or_cancel_task" && (args.bool("cancel") ?: false)
        val requiresRcToggle = (meta.requiresRemoteControlFlag && !isStreamReadOnly && canonicalTool != "a2a.get_or_cancel_task") ||
            isA2aCancel
        if (requiresRcToggle && !allowRemoteControl()) {
            return PolicyDecision.Deny(
                effect,
                risk,
                "REMOTE_CONTROL_DISABLED",
                "Remote control tool '$canonicalTool' is disabled by user policy",
            )
        }

        // 4. Caller-role policy matrix (fail-closed).
        return when (ctx.callerKind) {
            CallerKind.REMOTE_A2A_PEER -> evaluateRemotePeer(ctx, canonicalTool, effect, risk, args)
            CallerKind.SUBAGENT -> evaluateSubagent(canonicalTool, effect, risk)
            CallerKind.LOCAL_VOICE_REFLEX -> evaluateLocalVoiceReflex(canonicalTool, effect, risk, args)
            CallerKind.LOCAL_USER_UI, CallerKind.LOCAL_AGENT -> evaluateLocalPrincipal(ctx, canonicalTool, effect, risk, args)
        }
    }

    fun isVisibleTo(ctx: ExecutionContext, canonicalTool: String): Boolean {
        val meta = COMMAND_POLICIES[canonicalTool] ?: return false
        return when (ctx.callerKind) {
            CallerKind.REMOTE_A2A_PEER -> {
                if (ctx.isUnverifiedPeer) {
                    canonicalTool in REMOTE_READ_ALLOWLIST
                } else {
                    canonicalTool in REMOTE_READ_ALLOWLIST || canonicalTool in VERIFIED_REMOTE_HITL_UI_TOOLS
                }
            }
            CallerKind.SUBAGENT -> canonicalTool in SUBAGENT_ALLOWLIST
            CallerKind.LOCAL_VOICE_REFLEX -> {
                // Voice reflex may only originate HITL requests for the allowlisted T2/T3 tools;
                // it can never approve them. stream.send_input is always hidden and denied.
                if (canonicalTool == "stream.send_input") {
                    false
                } else {
                    val (_, risk) = computeEffectiveClassification(
                        canonicalTool,
                        catalogBaselineArgs(canonicalTool),
                    )
                    risk.level <= RiskTier.T1_REVERSIBLE_UI.level || canonicalTool in VOICE_REFLEX_HITL_TOOLS
                }
            }
            CallerKind.LOCAL_USER_UI, CallerKind.LOCAL_AGENT -> true
        }
    }

    /**
     * Metadata for catalogs. Dynamic commands are evaluated at their least-privileged baseline
     * parameter (or denied when a required subcommand is absent); catalog callers must surface
     * [isDynamicRisk] and [riskRange] so a static row is not read as covering elevated inputs.
     */
    fun catalogRisk(ctx: ExecutionContext, canonicalTool: String) =
        evaluate(ctx, canonicalTool, catalogBaselineArgs(canonicalTool), consumeBudget = false)

    fun riskRange(canonicalTool: String): List<String> =
        DYNAMIC_RISK_RANGE[canonicalTool] ?: listOf(
            COMMAND_POLICIES[canonicalTool]?.staticRisk?.wireId ?: RiskTier.T3_DESTRUCTIVE_OR_CONTROL.wireId,
        )

    fun isDynamicRisk(canonicalTool: String): Boolean = canonicalTool in DYNAMIC_RISK_TOOLS

    fun approvalPolicyLabel(ctx: ExecutionContext, canonicalTool: String): String =
        approvalPolicyLabel(catalogRisk(ctx, canonicalTool))

    /** Label for an already-computed probe so catalog builders evaluate each command only once. */
    fun approvalPolicyLabel(probe: PolicyDecision): String = when (probe) {
        is PolicyDecision.Allow -> "auto"
        is PolicyDecision.RequireApproval -> "hitl"
        is PolicyDecision.Deny -> "deny"
    }

    fun requiresApprovalFor(ctx: ExecutionContext, canonicalTool: String): Boolean =
        requiresApprovalFor(catalogRisk(ctx, canonicalTool))

    /** Approval requirement for an already-computed probe (see [approvalPolicyLabel]). */
    fun requiresApprovalFor(probe: PolicyDecision): Boolean = probe is PolicyDecision.RequireApproval

    fun resetTaskBudget(taskId: String) {
        taskCallCounters.remove(taskId)
    }

    private fun evaluateRemotePeer(
        ctx: ExecutionContext,
        canonicalTool: String,
        effect: AcpEffectClass,
        risk: RiskTier,
        args: JsonObject,
    ): PolicyDecision {
        // Decision #6: unverified peers are strictly limited to read-only T0 allowlist.
        if (canonicalTool in REMOTE_READ_ALLOWLIST) {
            if (risk == RiskTier.T0_READ_LOCAL) {
                return PolicyDecision.Allow(effect, risk, "REMOTE_READ_ALLOW")
            }
            return PolicyDecision.Deny(
                effect,
                risk,
                "REMOTE_CALLER_FORBIDDEN",
                "Remote peer may only call read-only subcommand of '$canonicalTool'",
            )
        }
        if (ctx.isUnverifiedPeer) {
            return PolicyDecision.Deny(
                effect,
                risk,
                "UNVERIFIED_PEER_READ_ONLY",
                "Unverified A2A peer is restricted to read-only T0 tools",
            )
        }
        // Decision #1: verified remote A2A peer T1 UI tools ALWAYS require HITL (no auto-allow).
        if (canonicalTool in VERIFIED_REMOTE_HITL_UI_TOOLS && risk == RiskTier.T1_REVERSIBLE_UI) {
            return requireApproval(
                canonicalTool = canonicalTool,
                effect = effect,
                risk = risk,
                reasonCode = "REMOTE_T1_REQUIRES_HITL",
                args = args,
                callerLabel = ctx.callerPeerId,
            )
        }
        return PolicyDecision.Deny(
            effect,
            risk,
            "REMOTE_CALLER_FORBIDDEN",
            "Remote A2A peer is forbidden from invoking '$canonicalTool'",
        )
    }

    private fun evaluateSubagent(
        canonicalTool: String,
        effect: AcpEffectClass,
        risk: RiskTier,
    ): PolicyDecision {
        if (canonicalTool == "agent.spawn_subagent") {
            return PolicyDecision.Deny(
                effect,
                risk,
                "SUBAGENT_RECURSION_FORBIDDEN",
                "Subagents may not spawn nested subagents",
            )
        }
        if (canonicalTool in SUBAGENT_ALLOWLIST && risk == RiskTier.T0_READ_LOCAL) {
            return PolicyDecision.Allow(effect, risk, "SUBAGENT_READ_ALLOW")
        }
        return PolicyDecision.Deny(
            effect,
            risk,
            "SUBAGENT_TOOL_FORBIDDEN",
            "Subagent is restricted to read-only T0 allowlist",
        )
    }

    private fun evaluateLocalVoiceReflex(
        canonicalTool: String,
        effect: AcpEffectClass,
        risk: RiskTier,
        args: JsonObject,
    ): PolicyDecision {
        // Voice reflex is a low-latency local path. It may directly run safe reads and
        // reversible T1 UI actions, but never stream input (which could type/shortcut).
        if (canonicalTool == "stream.send_input") {
            return PolicyDecision.Deny(
                effect,
                risk,
                "VOICE_REFLEX_STREAM_INPUT_FORBIDDEN",
                "Voice reflex cannot directly trigger stream.send_input",
            )
        }
        if (risk == RiskTier.T0_READ_LOCAL) {
            return PolicyDecision.Allow(effect, risk, "LOCAL_READ_ALLOW")
        }
        if (risk == RiskTier.T1_REVERSIBLE_UI) {
            return PolicyDecision.Allow(effect, risk, "LOCAL_T1_ALLOW")
        }
        if (canonicalTool in VOICE_REFLEX_HITL_TOOLS) {
            return requireApproval(
                canonicalTool = canonicalTool,
                effect = effect,
                risk = risk,
                reasonCode = "VOICE_REFLEX_HITL_REQUIRED",
                args = args,
                callerLabel = "voice-reflex",
            )
        }
        return PolicyDecision.Deny(
            effect,
            risk,
            "VOICE_REFLEX_TIER_FORBIDDEN",
            "Voice reflex cannot directly trigger T2/T3 command '$canonicalTool'",
        )
    }

    private fun evaluateLocalPrincipal(
        ctx: ExecutionContext,
        canonicalTool: String,
        effect: AcpEffectClass,
        risk: RiskTier,
        args: JsonObject,
    ): PolicyDecision {
        // Pure T0 reads are always allowed locally.
        if (risk == RiskTier.T0_READ_LOCAL) {
            return PolicyDecision.Allow(effect, risk, "LOCAL_READ_ALLOW")
        }
        // T2 and T3 always require physical HITL approval (Decision #3 & #4).
        if (risk.level >= RiskTier.T2_EXTERNAL_OR_PERSIST.level) {
            val reason = when {
                ctx.tainted -> "TAINTED_REQUIRES_HITL"
                canonicalTool == "workspace.write_file" && risk == RiskTier.T3_DESTRUCTIVE_OR_CONTROL ->
                    "SENSITIVE_PATH_WRITE_HITL"
                else -> "HIGH_RISK_REQUIRES_HITL"
            }
            return requireApproval(
                canonicalTool = canonicalTool,
                effect = effect,
                risk = risk,
                reasonCode = reason,
                args = args,
                callerLabel = ctx.callerAgentId,
            )
        }
        // Taint escalation on T1 sensitive actions (system/input/subagent).
        if (ctx.tainted && canonicalTool in TAINT_ESCALATED_T1_TOOLS) {
            return requireApproval(
                canonicalTool = canonicalTool,
                effect = effect,
                risk = risk,
                reasonCode = "TAINTED_REQUIRES_HITL",
                args = args,
                callerLabel = ctx.callerAgentId,
            )
        }
        return PolicyDecision.Allow(effect, risk, "LOCAL_T1_ALLOW")
    }

    private fun requireApproval(
        canonicalTool: String,
        effect: AcpEffectClass,
        risk: RiskTier,
        reasonCode: String,
        args: JsonObject,
        callerLabel: String,
    ): PolicyDecision.RequireApproval {
        val argsHash = CanonicalJsonHasher.canonicalJsonSha256(args)
        val preview = SensitiveRedactor.redactArgsPreview(canonicalTool, args)
        val safeCaller = SensitiveRedactor.redactText(callerLabel, 64)
        val summary = "Approval required for '$canonicalTool' (${risk.wireId}) requested by '$safeCaller'"
        return PolicyDecision.RequireApproval(
            effectiveEffect = effect,
            effectiveRisk = risk,
            reasonCode = reasonCode,
            argsSha256 = argsHash,
            previewRedacted = preview,
            summary = summary,
        )
    }

    companion object {
        private val SPOOFED_CONTROL_KEYS: Set<String> = setOf(
            "approved",
            "_approved",
            "autoapprove",
            "auto_approve",
            "_autoapprove",
            "skipapproval",
            "skip_approval",
            "_skipapproval",
            "hitlstrictapproval",
            "hitl_strict_approval",
            "risk",
            "_risk",
            "risktier",
            "risk_tier",
            "callerpeer",
            "caller_peer",
            "_callerpeer",
            "callerpeerid",
            "caller_peer_id",
            "callerkind",
            "caller_kind",
            "grantid",
            "grant_id",
            "approvalnonce",
            "approval_nonce",
            "approversessionproof",
            "approver_session_proof",
        )

        val REMOTE_READ_ALLOWLIST: Set<String> = setOf(
            "acp.catalog",
            "workspace.get_state",
            "workspace.list_capabilities",
            "stream.control", // only command == "status" (enforced dynamically)
            "skills.list",
        )

        val VERIFIED_REMOTE_HITL_UI_TOOLS: Set<String> = setOf(
            "workspace.undo",
            "layout.apply_topology",
            "layout.set_center_deck",
            "layout.configure_wing",
            "layout.toggle_overhead_deck",
            "layout.toggle_hybrid_overlay",
            "window.set_open",
            "theme.set_ui_skin",
            "environment.switch", // only T1 targets (pico_system_env_picker -> T2 DENY)
            "app.set_language",
            "cinema.control",
        )

        val SUBAGENT_ALLOWLIST: Set<String> = setOf(
            "acp.catalog",
            "workspace.get_state",
            "workspace.list_capabilities",
            "stream.control", // only command == "status"
            "a2a.discover_agents",
            "web.search",
            "web.fetch",
            "mcp.list_servers",
            "skills.list",
            "skills.load",
            "workspace.list_files",
            "workspace.read_file",
        )

        val TAINT_ESCALATED_T1_TOOLS: Set<String> = setOf(
            "environment.switch",
            "input.configure",
            "agent.spawn_subagent",
        )

        val VOICE_REFLEX_HITL_TOOLS: Set<String> = setOf(
            "stream.control",
            "a2a.send_task",
            "a2a.get_or_cancel_task",
            "mcp.call_tool",
            "workspace.write_file",
            "workspace.delete_file",
            "environment.switch",
            "input.configure",
        )

        val DYNAMIC_RISK_TOOLS: Set<String> = setOf(
            "stream.control",
            "a2a.get_or_cancel_task",
            "environment.switch",
            "input.configure",
            "workspace.write_file",
            "stream.send_input",
        )

        val DYNAMIC_RISK_RANGE: Map<String, List<String>> = mapOf(
            "stream.control" to listOf(RiskTier.T0_READ_LOCAL.wireId, RiskTier.T2_EXTERNAL_OR_PERSIST.wireId),
            "a2a.get_or_cancel_task" to listOf(RiskTier.T0_READ_LOCAL.wireId, RiskTier.T2_EXTERNAL_OR_PERSIST.wireId),
            "environment.switch" to listOf(RiskTier.T1_REVERSIBLE_UI.wireId, RiskTier.T2_EXTERNAL_OR_PERSIST.wireId),
            "input.configure" to listOf(RiskTier.T1_REVERSIBLE_UI.wireId, RiskTier.T2_EXTERNAL_OR_PERSIST.wireId),
            "workspace.write_file" to listOf(RiskTier.T2_EXTERNAL_OR_PERSIST.wireId, RiskTier.T3_DESTRUCTIVE_OR_CONTROL.wireId),
            "stream.send_input" to listOf(RiskTier.T2_EXTERNAL_OR_PERSIST.wireId, RiskTier.T3_DESTRUCTIVE_OR_CONTROL.wireId),
        )

        /**
         * Least-privileged parameter probe used by catalog metadata. This is the same input
         * seen by `computeEffectiveClassification`; missing required subcommands are left
         * missing so the evaluator cannot silently claim T0.
         */
        fun catalogBaselineArgs(canonicalTool: String): JsonObject = when (canonicalTool) {
            "stream.control" -> JsonObject(mapOf("command" to com.spatialworkbench.agentcore.json.JsonString("status")))
            "a2a.get_or_cancel_task" -> JsonObject(mapOf("cancel" to com.spatialworkbench.agentcore.json.JsonBool(false)))
            "environment.switch" -> JsonObject(
                mapOf("target" to com.spatialworkbench.agentcore.json.JsonString("shared_space")),
            )
            "input.configure" -> JsonObject(
                mapOf("openSystemDialog" to com.spatialworkbench.agentcore.json.JsonBool(false)),
            )
            // File operations are hard-denied on a blank path (M2), so the catalog probe must
            // supply a legal relative path or every file command is mislabeled as "deny".
            "workspace.read_file",
            "workspace.delete_file",
            "workspace.write_file" -> JsonObject(
                mapOf("path" to com.spatialworkbench.agentcore.json.JsonString("notes/probe.md")),
            )
            "stream.send_input" -> JsonObject(
                mapOf("action" to com.spatialworkbench.agentcore.json.JsonString("click")),
            )
            "mcp.call_tool" -> JsonObject()
            else -> JsonObject()
        }

        val TAINT_SOURCE_TOOLS: Set<String> = setOf(
            "web.search",
            "web.fetch",
            "mcp.call_tool",
            "skills.load",
            "a2a.send_task",
            "workspace.read_file",
        )

        val COMMAND_POLICIES: Map<String, CommandPolicyMeta> = linkedMapOf(
            "acp.catalog" to CommandPolicyMeta("acp.catalog", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "workspace.get_state" to CommandPolicyMeta("workspace.get_state", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "workspace.list_capabilities" to CommandPolicyMeta("workspace.list_capabilities", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "workspace.undo" to CommandPolicyMeta("workspace.undo", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "layout.apply_topology" to CommandPolicyMeta("layout.apply_topology", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "layout.set_center_deck" to CommandPolicyMeta("layout.set_center_deck", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "layout.configure_wing" to CommandPolicyMeta("layout.configure_wing", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "layout.toggle_overhead_deck" to CommandPolicyMeta("layout.toggle_overhead_deck", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "layout.toggle_hybrid_overlay" to CommandPolicyMeta("layout.toggle_hybrid_overlay", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "window.set_open" to CommandPolicyMeta("window.set_open", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "theme.set_ui_skin" to CommandPolicyMeta("theme.set_ui_skin", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "environment.switch" to CommandPolicyMeta("environment.switch", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "app.set_language" to CommandPolicyMeta("app.set_language", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "input.configure" to CommandPolicyMeta("input.configure", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "cinema.control" to CommandPolicyMeta("cinema.control", AcpEffectClass.UI_WRITE, RiskTier.T1_REVERSIBLE_UI),
            "stream.control" to CommandPolicyMeta("stream.control", AcpEffectClass.REMOTE_CONTROL, RiskTier.T2_EXTERNAL_OR_PERSIST, requiresRemoteControlFlag = true),
            "stream.send_input" to CommandPolicyMeta("stream.send_input", AcpEffectClass.DESTRUCTIVE, RiskTier.T3_DESTRUCTIVE_OR_CONTROL, requiresRemoteControlFlag = true),
            "a2a.discover_agents" to CommandPolicyMeta("a2a.discover_agents", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "a2a.send_task" to CommandPolicyMeta("a2a.send_task", AcpEffectClass.REMOTE_CONTROL, RiskTier.T2_EXTERNAL_OR_PERSIST, requiresRemoteControlFlag = true),
            "a2a.get_or_cancel_task" to CommandPolicyMeta("a2a.get_or_cancel_task", AcpEffectClass.REMOTE_CONTROL, RiskTier.T2_EXTERNAL_OR_PERSIST, requiresRemoteControlFlag = true),
            "web.search" to CommandPolicyMeta("web.search", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "web.fetch" to CommandPolicyMeta("web.fetch", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "agent.spawn_subagent" to CommandPolicyMeta("agent.spawn_subagent", AcpEffectClass.READ, RiskTier.T1_REVERSIBLE_UI),
            "mcp.list_servers" to CommandPolicyMeta("mcp.list_servers", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "mcp.call_tool" to CommandPolicyMeta("mcp.call_tool", AcpEffectClass.DESTRUCTIVE, RiskTier.T3_DESTRUCTIVE_OR_CONTROL, requiresRemoteControlFlag = true),
            "skills.list" to CommandPolicyMeta("skills.list", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "skills.load" to CommandPolicyMeta("skills.load", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "workspace.list_files" to CommandPolicyMeta("workspace.list_files", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "workspace.read_file" to CommandPolicyMeta("workspace.read_file", AcpEffectClass.READ, RiskTier.T0_READ_LOCAL),
            "workspace.write_file" to CommandPolicyMeta("workspace.write_file", AcpEffectClass.UI_WRITE, RiskTier.T2_EXTERNAL_OR_PERSIST),
            "workspace.delete_file" to CommandPolicyMeta("workspace.delete_file", AcpEffectClass.DESTRUCTIVE, RiskTier.T3_DESTRUCTIVE_OR_CONTROL),
        )

        fun stripSpoofedControlFields(args: JsonObject): JsonObject {
            if (args.fields.isEmpty()) return args
            val filtered = args.fields.filterKeys { it.trim().lowercase(Locale.ROOT) !in SPOOFED_CONTROL_KEYS }
            return if (filtered.size == args.fields.size) args else JsonObject(filtered)
        }

        fun normalizeRelativePath(raw: String): String {
            var norm = raw.trim().replace('\\', '/').replace(Regex("/+"), "/").trimStart('/')
            while (norm.startsWith("./")) {
                norm = norm.removePrefix("./").trimStart('/')
            }
            return norm
        }

        fun isSafeRelativePath(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.contains('\u0000')) return false
            if (trimmed.startsWith('/') || trimmed.startsWith('\\')) return false
            if (Regex("^[A-Za-z]:").containsMatchIn(trimmed)) return false
            val lower = trimmed.lowercase(Locale.ROOT)
            if (lower.contains("%2e%2e") || lower.contains("%2f") || lower.contains("%5c")) return false
            val parts = trimmed.replace('\\', '/').split('/')
            return parts.none { it == ".." }
        }

        fun isSensitiveWritePath(raw: String): Boolean {
            val norm = normalizeRelativePath(raw).lowercase(Locale.ROOT)
            return norm == "skills" ||
                norm.startsWith("skills/") ||
                norm == "config" ||
                norm.startsWith("config/") ||
                norm.endsWith(".sh") ||
                norm.endsWith(".bat") ||
                norm.endsWith(".cmd") ||
                norm.endsWith(".ps1")
        }
    }
}
