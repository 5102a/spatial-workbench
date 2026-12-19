package com.spatialworkbench.agentworkbench.content

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.spatialworkbench.agentcore.ai.LlmProviderKind
import com.spatialworkbench.agentcore.ai.LlmReasoningEffort
import com.spatialworkbench.agentworkbench.platform.WakeWordMatcher
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.platform.AgentChatEntry
import com.spatialworkbench.agentworkbench.platform.AgentCoordinatorUiState
import com.spatialworkbench.agentworkbench.platform.AgentMessageRole
import com.spatialworkbench.agentworkbench.platform.SpatialAgentCoordinator
import com.spatialworkbench.agentworkbench.platform.VoiceAssistantPhase
import com.spatialworkbench.agentworkbench.platform.VoiceAssistantUiState
import com.spatialworkbench.agentworkbench.platform.VoiceEngineMode
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingPill
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSpinner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialToggleRow
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.spatialInteractiveHover
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor

enum class XinglanVisualState {
    STANDBY,
    LISTENING,
    WORKING,
    SPEAKING,
}

private fun resolveXinglanVisualState(
    agentState: AgentCoordinatorUiState,
    voiceState: VoiceAssistantUiState,
): XinglanVisualState = when {
    voiceState.phase == VoiceAssistantPhase.LISTENING -> XinglanVisualState.LISTENING
    voiceState.phase == VoiceAssistantPhase.SPEAKING -> XinglanVisualState.SPEAKING
    agentState.isRunning || voiceState.phase == VoiceAssistantPhase.TRANSCRIBING -> XinglanVisualState.WORKING
    else -> XinglanVisualState.STANDBY
}

/**
 * Silky-smooth, zero-layout-jump anthropomorphic glowing orb avatar for 星澜 (Nova).
 * Uses a strictly fixed square Canvas with fluid radial halos and subtle expressive eyes/smile
 * tailored to each state (standby, listening, working/thinking, speaking).
 */
@Composable
fun XinglanOrbAvatar(
    visualState: XinglanVisualState,
    rmsLevel: Float,
    sizeDp: Dp = 26.dp,
) {
    val transition = rememberInfiniteTransition(label = "xinglan_orb")
    val breathe by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathe",
    )
    val orbitDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbit",
    )
    val smoothRms by animateFloatAsState(
        targetValue = if (visualState == XinglanVisualState.LISTENING) rmsLevel.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessLow),
        label = "smooth_rms",
    )
    val coreColor by animateColorAsState(
        targetValue = when (visualState) {
            XinglanVisualState.STANDBY -> Color(0xFF38D9C0)
            XinglanVisualState.LISTENING -> Color(0xFFFF7A90)
            XinglanVisualState.WORKING -> Color(0xFF60A5FA)
            XinglanVisualState.SPEAKING -> Color(0xFF34D399)
        },
        animationSpec = tween(durationMillis = 420),
        label = "core_color",
    )
    val glowSecondary by animateColorAsState(
        targetValue = when (visualState) {
            XinglanVisualState.STANDBY -> Color(0xFF7C8CFF)
            XinglanVisualState.LISTENING -> Color(0xFFFFB86C)
            XinglanVisualState.WORKING -> Color(0xFFA78BFA)
            XinglanVisualState.SPEAKING -> Color(0xFF38BDF8)
        },
        animationSpec = tween(durationMillis = 420),
        label = "glow_secondary",
    )

    Canvas(modifier = Modifier.size(sizeDp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = size.minDimension / 2f
        val coreR = maxR * 0.60f

        // 1. Soft breathing outer luminous halo (never shifts layout bounds)
        val haloScale = when (visualState) {
            XinglanVisualState.STANDBY -> 0.84f + breathe * 0.12f
            XinglanVisualState.LISTENING -> 0.86f + breathe * 0.06f + smoothRms * 0.08f
            XinglanVisualState.WORKING -> 0.88f + breathe * 0.10f
            XinglanVisualState.SPEAKING -> 0.86f + breathe * 0.14f
        }.coerceAtMost(1.0f)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    coreColor.copy(alpha = 0.42f),
                    glowSecondary.copy(alpha = 0.16f),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = maxR * haloScale,
            ),
            radius = maxR * haloScale,
            center = Offset(cx, cy),
        )

        // 2. Smooth state ring (working: rotating aurora arc; listening/speaking: gentle translucent halo ring)
        when (visualState) {
            XinglanVisualState.WORKING -> {
                val ringR = coreR * 1.24f
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(Color.Transparent, coreColor, glowSecondary, Color.Transparent),
                        center = Offset(cx, cy),
                    ),
                    startAngle = orbitDeg,
                    sweepAngle = 210f,
                    useCenter = false,
                    topLeft = Offset(cx - ringR, cy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = (size.minDimension * 0.08f).coerceAtLeast(1.8f), cap = StrokeCap.Round),
                )
            }
            XinglanVisualState.LISTENING -> {
                val ringR = coreR * (1.16f + smoothRms * 0.18f)
                drawCircle(
                    color = coreColor.copy(alpha = 0.48f),
                    radius = ringR.coerceAtMost(maxR * 0.96f),
                    center = Offset(cx, cy),
                    style = Stroke(width = (size.minDimension * 0.06f).coerceAtLeast(1.4f)),
                )
            }
            XinglanVisualState.SPEAKING -> {
                val ringR = coreR * (1.14f + breathe * 0.16f)
                drawCircle(
                    color = coreColor.copy(alpha = 0.38f + breathe * 0.2f),
                    radius = ringR.coerceAtMost(maxR * 0.96f),
                    center = Offset(cx, cy),
                    style = Stroke(width = (size.minDimension * 0.06f).coerceAtLeast(1.4f)),
                )
            }
            XinglanVisualState.STANDBY -> Unit
        }

        // 3. Soft translucent luminous pearl body
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    coreColor.copy(alpha = 0.88f),
                    glowSecondary.copy(alpha = 0.78f),
                ),
                center = Offset(cx - coreR * 0.25f, cy - coreR * 0.25f),
                radius = coreR * 1.35f,
            ),
            radius = coreR,
            center = Offset(cx, cy),
        )

        // 4. Cute minimalist anthropomorphic eyes & expression inside the orb
        val eyeColor = Color(0xFF0E172A).copy(alpha = 0.82f)
        val eyeOffsetX = coreR * 0.34f
        val eyeY = cy - coreR * 0.06f
        val eyeR = (coreR * 0.135f).coerceAtLeast(1.3f)

        when (visualState) {
            XinglanVisualState.STANDBY -> {
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx - eyeOffsetX, eyeY))
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx + eyeOffsetX, eyeY))
            }
            XinglanVisualState.LISTENING -> {
                // Bright attentive eyes slightly larger & gently lifted
                val bigEye = eyeR * 1.18f
                drawCircle(color = eyeColor, radius = bigEye, center = Offset(cx - eyeOffsetX, eyeY - coreR * 0.06f))
                drawCircle(color = eyeColor, radius = bigEye, center = Offset(cx + eyeOffsetX, eyeY - coreR * 0.06f))
                drawCircle(color = Color.White.copy(alpha = 0.9f), radius = bigEye * 0.34f, center = Offset(cx - eyeOffsetX - bigEye * 0.25f, eyeY - coreR * 0.10f))
                drawCircle(color = Color.White.copy(alpha = 0.9f), radius = bigEye * 0.34f, center = Offset(cx + eyeOffsetX - bigEye * 0.25f, eyeY - coreR * 0.10f))
            }
            XinglanVisualState.WORKING -> {
                // Thoughtful eyes gently shifting left/right
                val glanceX = (breathe - 0.5f) * coreR * 0.18f
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx - eyeOffsetX + glanceX, eyeY - coreR * 0.04f))
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx + eyeOffsetX + glanceX, eyeY - coreR * 0.04f))
            }
            XinglanVisualState.SPEAKING -> {
                // Happy crescent eyes + tiny soft smile arc gently breathing while talking
                drawCircle(color = eyeColor, radius = eyeR * 0.95f, center = Offset(cx - eyeOffsetX, eyeY - coreR * 0.08f))
                drawCircle(color = eyeColor, radius = eyeR * 0.95f, center = Offset(cx + eyeOffsetX, eyeY - coreR * 0.08f))
                val smileW = coreR * 0.44f
                val smileH = coreR * (0.18f + breathe * 0.12f)
                drawArc(
                    color = eyeColor,
                    startAngle = 15f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(cx - smileW / 2f, cy + coreR * 0.04f),
                    size = Size(smileW, smileH),
                    style = Stroke(width = (coreR * 0.13f).coerceAtLeast(1.2f), cap = StrokeCap.Round),
                )
            }
        }
    }
}

/**
 * Calm, zero-jump spatial voice assistant capsule for the top header bar.
 * Displays ALL星澜 states (standby, listening, transcribing, working/tool, speaking, or soft error)
 * directly inside this single capsule without spawning any secondary status ribbon below the bar.
 */
@Composable
fun SpatialVoiceHeaderPill(
    agentState: AgentCoordinatorUiState,
    voiceState: VoiceAssistantUiState,
    strings: WorkbenchStrings,
    onRequestMicPermission: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val visualState = resolveXinglanVisualState(agentState, voiceState)
    val isSoftError = !voiceState.lastError.isNullOrBlank() && visualState == XinglanVisualState.STANDBY
    val activeColor by animateColorAsState(
        targetValue = when {
            isSoftError || voiceState.phase == VoiceAssistantPhase.ERROR -> Color(0xFFF5A629)
            visualState == XinglanVisualState.LISTENING -> Color(0xFFFF7A90)
            visualState == XinglanVisualState.WORKING -> Color(0xFF60A5FA)
            visualState == XinglanVisualState.SPEAKING -> Color(0xFF34D399)
            voiceState.phase == VoiceAssistantPhase.WAKE_STANDBY -> Color(0xFF38D9C0)
            else -> tokens.accent.toComposeColor()
        },
        animationSpec = tween(durationMillis = 360),
        label = "pill_accent",
    )
    val label = when {
        voiceState.phase == VoiceAssistantPhase.LISTENING -> if (isZh) "星澜 · 聆听中" else "Nova · Listening"
        voiceState.phase == VoiceAssistantPhase.TRANSCRIBING -> if (isZh) "星澜 · 识别中" else "Nova · Hearing"
        agentState.activeToolLabel != null -> agentState.activeToolLabel
        agentState.isRunning -> if (isZh) "星澜 · 思考中" else "Nova · Thinking"
        voiceState.phase == VoiceAssistantPhase.SPEAKING -> if (isZh) "星澜 · 说话中" else "Nova · Speaking"
        isSoftError -> if (isZh) "星澜 · 重试语音" else "Nova · Retry Voice"
        voiceState.phase == VoiceAssistantPhase.WAKE_STANDBY -> if (isZh) "星澜 · 待命" else "Nova · Ready"
        else -> if (isZh) "星澜" else "Nova"
    }
    val isActive = visualState != XinglanVisualState.STANDBY || isSoftError
    val shape = RoundedCornerShape(999.dp)
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .widthIn(min = 128.dp)
            .spatialInteractiveHover(
                shape = shape,
                enabled = true,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.02f,
            )
            .clip(shape)
            .background(
                if (isActive) activeColor.copy(alpha = 0.22f)
                else tokens.elevatedFill.toComposeColor(alphaScale = 0.80f),
            )
            .border(
                width = if (isActive) 1.15.dp else 0.75.dp,
                color = if (isActive) activeColor.copy(alpha = 0.82f)
                else tokens.borderColor.toComposeColor(alphaScale = 0.55f),
                shape = shape,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    if (!voiceState.hasMicPermission) {
                        onRequestMicPermission()
                    } else if (agentState.isRunning) {
                        SpatialAgentCoordinator.abortCurrentRun()
                    } else {
                        if (isSoftError) SpatialAgentCoordinator.clearVoiceError()
                        SpatialAgentCoordinator.toggleVoiceCapture()
                    }
                },
            )
            .padding(horizontal = 11.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XinglanOrbAvatar(
            visualState = visualState,
            rmsLevel = voiceState.rmsLevel,
            sizeDp = 22.dp,
        )
        Text(
            text = label,
            color = tokens.primaryText.toComposeColor(),
            style = SpatialTypography.buttonCompact,
            maxLines = 1,
        )
    }
}

private fun conciseToolDisplayName(toolName: String, isZh: Boolean): String {
    if (!isZh) return toolName
    return when (toolName) {
        "acp.catalog" -> "能力目录"
        "workspace.get_state" -> "读取工作台"
        "workspace.list_capabilities" -> "空间能力"
        "workspace.undo" -> "撤销操作"
        "web.search" -> "联网搜索"
        "web.fetch" -> "读取网页"
        "workspace.list_files" -> "查看文件"
        "workspace.read_file" -> "读取文件"
        "workspace.write_file" -> "写入文件"
        "workspace.delete_file" -> "删除文件"
        "agent.spawn_subagent" -> "子智能体"
        "mcp.list_servers" -> "MCP 列表"
        "mcp.call_tool" -> "MCP 工具"
        "skills.list" -> "技能列表"
        "skills.load" -> "读取技能"
        "a2a.discover_agents" -> "发现远端 Agent"
        "a2a.send_task" -> "委派远端 Agent"
        "a2a.get_or_cancel_task" -> "远端任务控制"
        "layout.apply_topology" -> "切换布局"
        "layout.set_center_deck" -> "切换主屏"
        "layout.configure_wing" -> "调整翼屏"
        "layout.toggle_overhead_deck" -> "顶置总览"
        "layout.toggle_hybrid_overlay" -> "双联叠加"
        "window.set_open" -> "窗口控制"
        "theme.set_ui_skin" -> "切换主题"
        "environment.switch" -> "切换全景/透视"
        "app.set_language" -> "切换语言"
        "input.configure" -> "交互模式"
        "cinema.control" -> "影院模式"
        "stream.control" -> "串流控制"
        "stream.send_input" -> "键鼠控制"
        else -> toolName
    }
}

/**
 * Clean conversational feed showing ONLY user utterances and星澜's final spoken replies,
 * plus a compact summary of how many / which tools were invoked (hiding raw tool outputs
 * and intermediate LLM prose).
 */
@Composable
fun PiAgentConversationFeed(
    entries: List<AgentChatEntry>,
    isRunning: Boolean,
    activeToolLabel: String?,
    activeTurnTools: List<String>,
    isZh: Boolean,
) {
    val tokens = LocalSpatialThemeTokens.current
    val visibleEntries = entries.filter { it.role != AgentMessageRole.TOOL }.takeLast(12)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        visibleEntries.forEach { entry ->
            val tagColor = when {
                entry.isError -> Color(0xFFEB4752)
                entry.role == AgentMessageRole.USER -> tokens.accent.toComposeColor()
                entry.role == AgentMessageRole.A2A_REMOTE -> Color(0xFF23D19E)
                else -> Color(0xFF38D9C0)
            }
            val roleLabel = when (entry.role) {
                AgentMessageRole.USER -> if (isZh) "我" else "You"
                AgentMessageRole.ASSISTANT -> if (isZh) "星澜" else "Nova"
                AgentMessageRole.A2A_REMOTE -> "A2A"
                AgentMessageRole.SYSTEM -> if (isZh) "星澜" else "Nova"
                AgentMessageRole.TOOL -> "ACP"
            }
            val toolSummary = if (entry.toolsUsed.isNotEmpty()) {
                val names = entry.toolsUsed.joinToString(if (isZh) "、" else ", ") {
                    conciseToolDisplayName(it, isZh)
                }
                if (isZh) "调用 ${entry.toolsUsed.size} 个工具：$names"
                else "Used ${entry.toolsUsed.size} tool${if (entry.toolsUsed.size > 1) "s" else ""}: $names"
            } else {
                ""
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (entry.role == AgentMessageRole.USER) tokens.accentSoft.toComposeColor(alphaScale = 0.52f)
                        else tokens.cardFill.toComposeColor(alphaScale = 0.74f),
                    )
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = roleLabel,
                        color = tagColor,
                        style = SpatialTypography.badge,
                    )
                    val headerMeta = if (toolSummary.isNotBlank()) toolSummary else entry.meta
                    if (headerMeta.isNotBlank()) {
                        Text(
                            text = headerMeta,
                            color = tokens.secondaryText.toComposeColor(),
                            style = SpatialTypography.badge,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = entry.text,
                    color = tokens.primaryText.toComposeColor(alphaScale = 0.95f),
                    style = SpatialTypography.body,
                )
            }
        }
        if (isRunning) {
            val statusLine = buildString {
                append(activeToolLabel ?: if (isZh) "星澜正在思考…" else "Nova is thinking…")
                if (activeTurnTools.isNotEmpty()) {
                    val names = activeTurnTools.joinToString(if (isZh) "、" else ", ") {
                        conciseToolDisplayName(it, isZh)
                    }
                    if (isZh) append(" · 已调用 ${activeTurnTools.size} 个工具（$names）")
                    else append(" · ${activeTurnTools.size} tool(s): $names")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(tokens.accentSoft.toComposeColor(alphaScale = 0.38f))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                XinglanOrbAvatar(
                    visualState = XinglanVisualState.WORKING,
                    rmsLevel = 0f,
                    sizeDp = 18.dp,
                )
                Text(
                    text = statusLine,
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.body,
                    maxLines = 2,
                )
            }
        }
    }
}

/**
 * Calm, structured Agent LLM API + Voice Engine + AetherDesk A2A Hub configuration panel
 * housed inside the Settings Drawer so the main spatial cockpit remains uncluttered.
 */
@Composable
fun AgentAndA2aSettingsSection(
    strings: WorkbenchStrings,
) {
    val tokens = LocalSpatialThemeTokens.current
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val agentState by SpatialAgentCoordinator.state.collectAsState()
    val voiceState by SpatialAgentCoordinator.voiceState.collectAsState()
    val settings = agentState.settings

    var baseUrlDraft by remember(settings.llmConfig.baseUrl) { mutableStateOf(settings.llmConfig.baseUrl) }
    var apiKeyDraft by remember(settings.llmConfig.apiKey) { mutableStateOf(settings.llmConfig.apiKey) }
    var modelDraft by remember(settings.llmConfig.model) { mutableStateOf(settings.llmConfig.model) }
    var voiceBaseDraft by remember(settings.voiceApiBaseUrl) { mutableStateOf(settings.voiceApiBaseUrl) }
    var voiceApiKeyDraft by remember(settings.voiceApiKey) { mutableStateOf(settings.voiceApiKey) }
    var sttModelDraft by remember(settings.sttModel) { mutableStateOf(settings.sttModel) }
    var wakeWordsDraft by remember(settings.wakeWords) { mutableStateOf(settings.wakeWords) }
    var mcpServersDraft by remember(settings.mcpServersSpec) { mutableStateOf(settings.mcpServersSpec) }
    var remoteTaskPrompt by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Built-in Pi-Core LLM API Configuration
        SpatialSectionHeader(if (isZh) "星澜（Nova）· 大模型 API 与思考强度" else "Nova · LLM API & Reasoning Effort")
        val providers = LlmProviderKind.entries
        SpatialSegmentedControl(
            options = listOf("OpenAI 兼容", "Anthropic", "Gemini"),
            selectedIndex = providers.indexOf(settings.llmConfig.provider).coerceAtLeast(0),
            compact = true,
            onSelect = { idx ->
                val p = providers[idx]
                baseUrlDraft = p.defaultBaseUrl
                modelDraft = p.defaultModel
                SpatialAgentCoordinator.updateSettings { cur ->
                    cur.copy(
                        llmConfig = cur.llmConfig.copy(
                            provider = p,
                            baseUrl = p.defaultBaseUrl,
                            model = p.defaultModel,
                        ),
                    )
                }
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextField(
                value = baseUrlDraft,
                onValueChange = { baseUrlDraft = it },
                placeholder = { Text("Base URL (https://api.openai.com/v1)", color = tokens.secondaryText.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.weight(1.25f),
            )
            TextField(
                value = modelDraft,
                onValueChange = { modelDraft = it },
                placeholder = { Text("Model (gpt-4o-mini / deepseek-chat)", color = tokens.secondaryText.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.weight(0.95f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                placeholder = { Text("API Key (sk-...)", color = tokens.secondaryText.toComposeColor()) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            SpatialGlassButton(
                text = if (isZh) "保存配置" else "Save API",
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                onClick = {
                    SpatialAgentCoordinator.updateSettings { cur ->
                        cur.copy(
                            llmConfig = cur.llmConfig.copy(
                                baseUrl = baseUrlDraft.trim(),
                                apiKey = apiKeyDraft.trim(),
                                model = modelDraft.trim(),
                            ),
                            voiceApiBaseUrl = voiceBaseDraft.trim(),
                            voiceApiKey = voiceApiKeyDraft.trim(),
                            sttModel = sttModelDraft.trim().ifBlank { "qwen3-asr-1.7b" },
                            wakeWords = wakeWordsDraft.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS },
                            mcpServersSpec = mcpServersDraft.trim(),
                        )
                    }
                },
            )
            SpatialGhostIconButton(
                text = if (isZh) "测试连接" else "Test",
                compact = true,
                onClick = {
                    SpatialAgentCoordinator.updateSettings { cur ->
                        cur.copy(
                            llmConfig = cur.llmConfig.copy(
                                baseUrl = baseUrlDraft.trim(),
                                apiKey = apiKeyDraft.trim(),
                                model = modelDraft.trim(),
                            ),
                            voiceApiBaseUrl = voiceBaseDraft.trim(),
                            voiceApiKey = voiceApiKeyDraft.trim(),
                            sttModel = sttModelDraft.trim().ifBlank { "qwen3-asr-1.7b" },
                            wakeWords = wakeWordsDraft.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS },
                            mcpServersSpec = mcpServersDraft.trim(),
                        )
                    }
                    SpatialAgentCoordinator.testLlmConnection()
                },
            )
        }
        val efforts = LlmReasoningEffort.entries
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isZh) "思考强度" else "Reasoning Effort",
                color = tokens.secondaryText.toComposeColor(),
                style = SpatialTypography.meta,
            )
            SpatialSegmentedControl(
                options = if (isZh) listOf("关闭", "低", "中", "高") else listOf("Off", "Low", "Medium", "High"),
                selectedIndex = efforts.indexOf(settings.llmConfig.reasoningEffort).coerceAtLeast(0),
                compact = true,
                onSelect = { idx ->
                    val chosen = efforts[idx]
                    SpatialAgentCoordinator.updateSettings { cur ->
                        cur.copy(llmConfig = cur.llmConfig.copy(reasoningEffort = chosen))
                    }
                },
            )
        }
        if (agentState.llmTunnelStatus.isNotBlank()) {
            Text(
                text = agentState.llmTunnelStatus,
                color = if (agentState.llmTunnelActive) Color(0xFF23D19E) else Color(0xFFF5A629),
                style = SpatialTypography.badge,
            )
        }
        agentState.lastTestStatus?.let { status ->
            Text(
                text = status,
                color = if (status.startsWith("OK")) Color(0xFF23D19E) else Color(0xFFF5A629),
                style = SpatialTypography.meta,
            )
        }

        // 2. Spatial Voice STT/TTS Engine & Wake-Word Standby Settings
        SpatialSectionHeader(if (isZh) "星澜语音引擎与口令唤醒" else "Nova Voice Engine & Wake-Word")
        SpatialToggleRow(
            title = if (isZh) "免触控口令唤醒（持续待命）" else "Hands-Free Wake-Word Standby",
            subtitle = if (isZh) {
                val activeLabel = when {
                    !settings.wakeWordEnabled -> "已关闭"
                    voiceState.phase == VoiceAssistantPhase.WAKE_STANDBY -> "待命聆听中"
                    else -> "已开启"
                }
                "$activeLabel · 直接说「星澜同学」或「星澜同学，切到巨幕影院」"
            } else {
                val activeLabel = if (settings.wakeWordEnabled) "Active" else "Off"
                "$activeLabel · Say '星澜同学' or 'Hey Nova, switch to cinema'"
            },
            checked = settings.wakeWordEnabled,
            onToggle = {
                SpatialAgentCoordinator.updateSettings {
                    it.copy(
                        wakeWordEnabled = !it.wakeWordEnabled,
                        wakeWords = wakeWordsDraft.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS },
                    )
                }
            },
        )
        if (settings.wakeWordEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = wakeWordsDraft,
                    onValueChange = { wakeWordsDraft = it },
                    placeholder = {
                        Text(
                            if (isZh) "唤醒口令（逗号分隔，如：星澜同学,你好星澜,hey nova）" else "Wake phrases (comma-separated)",
                            color = tokens.secondaryText.toComposeColor(),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                SpatialGhostIconButton(
                    text = if (isZh) "应用口令" else "Apply",
                    compact = true,
                    onClick = {
                        SpatialAgentCoordinator.updateSettings {
                            it.copy(wakeWords = wakeWordsDraft.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS })
                        }
                    },
                )
            }
        }
        val voiceModes = VoiceEngineMode.entries
        SpatialSegmentedControl(
            options = if (isZh) {
                listOf("Windows 语音桥（默认）", "片上离线", "系统引擎")
            } else {
                listOf("Windows Bridge (Default)", "On-Device", "System")
            },
            selectedIndex = voiceModes.indexOf(settings.voiceEngineMode).coerceAtLeast(0),
            compact = true,
            onSelect = { idx ->
                SpatialAgentCoordinator.updateSettings { it.copy(voiceEngineMode = voiceModes[idx]) }
            },
        )
        if (settings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED) {
            val speakerIds = listOf("lively", "sweet", "soft")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isZh) "星澜内置声线（离线）" else "Nova Built-In Voice",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                SpatialSegmentedControl(
                    options = if (isZh) listOf("元气少女", "清甜灵动", "温柔软萌") else listOf("Lively", "Sweet", "Soft"),
                    selectedIndex = speakerIds.indexOf(settings.ttsVoice.lowercase()).let { if (it >= 0) it else 0 },
                    compact = true,
                    onSelect = { idx ->
                        SpatialAgentCoordinator.updateSettings { it.copy(ttsVoice = speakerIds[idx]) }
                    },
                )
            }
        }
        SpatialToggleRow(
            title = if (isZh) "星澜语音播报与随时打断（半全双工）" else "Spoken TTS & Duplex Barge-In",
            subtitle = if (isZh) {
                val engineLabel = when (settings.voiceEngineMode) {
                    VoiceEngineMode.OPENAI_API -> "Windows 语音桥（Qwen3-ASR + Qwen3-TTS · 硬件 AEC）"
                    VoiceEngineMode.ON_DEVICE_EMBEDDED -> voiceState.onDeviceVoiceStatus.ifBlank { "片上离线引擎" }
                    VoiceEngineMode.SYSTEM_QUALCOMM -> "系统语音引擎"
                }
                "$engineLabel · 麦克风=${if (voiceState.hasMicPermission) "已授权" else "未授权"} · 说话中可直接插话打断"
            } else {
                "${settings.voiceEngineMode.wireId} · Mic=${voiceState.hasMicPermission} · Duplex barge-in active"
            },
            checked = settings.ttsReplyEnabled,
            onToggle = {
                SpatialAgentCoordinator.updateSettings { it.copy(ttsReplyEnabled = !it.ttsReplyEnabled) }
            },
        )
        if (settings.voiceEngineMode == VoiceEngineMode.OPENAI_API) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextField(
                    value = voiceBaseDraft,
                    onValueChange = { voiceBaseDraft = it },
                    placeholder = { Text(if (isZh) "语音 API Base URL（留空复用 OpenAI）" else "Voice API Base URL (blank = OpenAI)", color = tokens.secondaryText.toComposeColor()) },
                    singleLine = true,
                    modifier = Modifier.weight(1.1f),
                )
                TextField(
                    value = voiceApiKeyDraft,
                    onValueChange = { voiceApiKeyDraft = it },
                    placeholder = { Text(if (isZh) "语音 API Key（留空仅复用 OpenAI Key）" else "Voice API Key", color = tokens.secondaryText.toComposeColor()) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1.0f),
                )
                TextField(
                    value = sttModelDraft,
                    onValueChange = { sttModelDraft = it },
                    placeholder = { Text("qwen3-asr-1.7b", color = tokens.secondaryText.toComposeColor()) },
                    singleLine = true,
                    modifier = Modifier.weight(0.6f),
                )
                SpatialGhostIconButton(
                    text = if (isZh) "保存语音" else "Save",
                    compact = true,
                    onClick = {
                        SpatialAgentCoordinator.updateSettings {
                            it.copy(
                                voiceApiBaseUrl = voiceBaseDraft.trim(),
                                voiceApiKey = voiceApiKeyDraft.trim(),
                                sttModel = sttModelDraft.trim().ifBlank { "qwen3-asr-1.7b" },
                            )
                        }
                    },
                )
            }
        }

        // 3. AetherDesk A2A Hub Bidirectional Registration & Remote Agents
        SpatialSectionHeader(if (isZh) "AetherDesk A2A Hub · 双向注册与跨设备编排" else "AetherDesk A2A Hub · Bidirectional Mesh")
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPaddingDp = 12.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialStatusDot(
                        color = if (agentState.a2aHostRunning) Color(0xFF23D19E) else Color(0xFFF5A629),
                        sizeDp = 8.dp,
                    )
                    Text(
                        text = agentState.a2aHostStatus,
                        color = tokens.primaryText.toComposeColor(),
                        style = SpatialTypography.cardTitle,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpatialGhostIconButton(
                        text = if (agentState.discoveringRemote) {
                            if (isZh) "发现中…" else "Scanning…"
                        } else {
                            if (isZh) "发现远端 Agent" else "Discover Peers"
                        },
                        compact = true,
                        onClick = { SpatialAgentCoordinator.triggerRemoteDiscovery() },
                    )
                    SpatialGhostIconButton(
                        text = if (isZh) "重启节点" else "Restart Node",
                        compact = true,
                        onClick = { SpatialAgentCoordinator.restartA2aHost() },
                    )
                }
            }
            if (agentState.a2aEndpointId.isNotBlank()) {
                Text(
                    text = "Pico A2A ID: ${agentState.a2aEndpointId.take(14)}…${agentState.a2aEndpointId.takeLast(8)}  ·  Agent: ${settings.a2aAgentId}",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            if (agentState.a2aLocalAddrs.isNotEmpty()) {
                Text(
                    text = "QUIC: ${agentState.a2aLocalAddrs.take(2).joinToString(" · ")}",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.badge,
                )
            }
            SpatialToggleRow(
                title = if (isZh) "向 AetherDesk A2A Hub 注册本机智能体" else "Register Built-in Agent to A2A Hub",
                subtitle = if (isZh) "授权 PC 可自动发现 Pico-Spatial-Workbench:${settings.a2aAgentId} 并经 E2EE QUIC 调用" else "Allows paired PC AetherDesk Hub to discover & invoke this headset agent over QUIC",
                checked = settings.a2aHostEnabled,
                onToggle = {
                    SpatialAgentCoordinator.updateSettings { it.copy(a2aHostEnabled = !it.a2aHostEnabled) }
                },
            )
            SpatialToggleRow(
                title = if (isZh) "允许智能体操控串流、MCP 与远端 Agent" else "Allow Remote Stream, MCP & A2A Control",
                subtitle = if (isZh) {
                    "开启后允许调用 stream.send_input、mcp.call_tool 与 a2a.send_task。此开关仅为本机 UI/工具入口策略，不是服务端安全边界。"
                } else {
                    "Enables REMOTE_CONTROL tools (PC input, MCP calls, and remote A2A delegation). This is a local UI/tool ingress policy, not a server-side security boundary."
                },
                checked = settings.allowRemoteControl,
                onToggle = {
                    SpatialAgentCoordinator.updateSettings { it.copy(allowRemoteControl = !it.allowRemoteControl) }
                },
            )
            Text(
                text = if (isZh) {
                    "HITL 审批提示：ToolApprovalRequest / pendingApprovals 目前仅存在于前端 TS 合约，Rust Gateway 尚未强制拦截，不能视为服务端安全边界。"
                } else {
                    "HITL note: ToolApprovalRequest / pendingApprovals currently exist only in the frontend TS contract; the Rust Gateway does not enforce them, so they are not a server-side security boundary."
                },
                color = Color(0xFFF5A629),
                style = SpatialTypography.badge,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = mcpServersDraft,
                    onValueChange = { mcpServersDraft = it },
                    placeholder = {
                        Text(
                            if (isZh) "MCP 服务地址（如 notes=http://127.0.0.1:8931/mcp，逗号分隔）" else "MCP Servers (e.g. notes=http://127.0.0.1:8931/mcp)",
                            color = tokens.secondaryText.toComposeColor(),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                SpatialGhostIconButton(
                    text = if (isZh) "保存 MCP" else "Save MCP",
                    compact = true,
                    onClick = {
                        SpatialAgentCoordinator.updateSettings {
                            it.copy(mcpServersSpec = mcpServersDraft.trim())
                        }
                    },
                )
            }

            if (agentState.discoveringRemote) {
                SpatialLoadingPill(
                    label = if (isZh) "正在发现远端 Agent…" else "Discovering remote agents…",
                )
            }
            if (agentState.remoteDiscoveryError != null) {
                val discoveryMessage = when (agentState.remoteDiscoveryError) {
                    "NO_CONTEXT" -> if (isZh) "发现失败：应用上下文尚未就绪。" else "Discovery failed: app context is not ready."
                    "SDK_UNAVAILABLE" -> if (isZh) "发现失败：AetherDesk SDK 不可用。" else "Discovery failed: AetherDesk SDK is unavailable."
                    "NO_PAIRED_HOST" -> if (isZh) "发现失败：尚未配对 AetherDesk 主机，请先完成配对。" else "Discovery failed: no paired AetherDesk host. Pair a host first."
                    "A2A_DISCOVERY_FAILED" -> if (isZh) "发现失败：远端 Agent 目录不可用。" else "Discovery failed: remote agent catalog is unavailable."
                    else -> if (isZh) {
                        "发现失败：${agentState.remoteDiscoveryError}"
                    } else {
                        "Discovery failed: ${agentState.remoteDiscoveryError}"
                    }
                }
                Text(
                    text = discoveryMessage,
                    color = Color(0xFFEB4752),
                    style = SpatialTypography.meta,
                )
            } else if (agentState.remoteDiscoveryCompleted && agentState.remoteAgents.isEmpty() && !agentState.discoveringRemote) {
                Text(
                    text = if (isZh) "未发现可用远端 Agent。" else "No remote agents were found.",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            if (agentState.remoteAgents.isNotEmpty()) {
                Text(
                    text = if (isZh) "已发现的远端 Agent（${agentState.remoteAgents.size}）" else "Discovered Remote Agents (${agentState.remoteAgents.size})",
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                agentState.remoteAgents.forEach { ra ->
                    val selected = agentState.selectedRemoteAgentId == ra.agentId &&
                        agentState.selectedRemotePeerId == ra.peerId
                    val agentDescription = ra.description.trim().takeIf { it.isNotEmpty() }
                    SpatialGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        accentOverride = if (selected) tokens.accent.toComposeColor() else null,
                        contentPaddingDp = 10.dp,
                        onClick = { SpatialAgentCoordinator.selectRemoteAgent(ra.agentId, ra.peerId) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${ra.peerName}:${ra.agentId} (${ra.name})",
                                    color = tokens.primaryText.toComposeColor(),
                                    style = SpatialTypography.buttonCompact,
                                    maxLines = 1,
                                )
                                Text(
                                    text = "${ra.adapter} · ${ra.skills.joinToString(", ")}",
                                    color = tokens.secondaryText.toComposeColor(),
                                    style = SpatialTypography.badge,
                                    maxLines = 1,
                                )
                                if (agentDescription != null) {
                                    Text(
                                        text = agentDescription,
                                        color = tokens.secondaryText.toComposeColor(),
                                        style = SpatialTypography.meta,
                                        maxLines = 2,
                                    )
                                }
                            }
                            SpatialStatusTag(
                                text = if (ra.available) "Ready" else "Offline",
                                accent = if (ra.available) Color(0xFF23D19E) else Color(0xFFF5A629),
                            )
                        }
                    }
                }
            }
            val selectedRemote = agentState.remoteAgents.firstOrNull {
                it.agentId == agentState.selectedRemoteAgentId && it.peerId == agentState.selectedRemotePeerId
            }
            if (selectedRemote != null) {
                Text(
                    text = if (isZh) {
                        "向 ${selectedRemote.peerName}:${selectedRemote.agentId} 发送任务"
                    } else {
                        "Send task to ${selectedRemote.peerName}:${selectedRemote.agentId}"
                    },
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextField(
                        value = remoteTaskPrompt,
                        onValueChange = { remoteTaskPrompt = it },
                        placeholder = {
                            Text(
                                if (isZh) "输入要交给远端 Agent 的任务…" else "Describe the task for the remote agent…",
                                color = tokens.secondaryText.toComposeColor(),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    SpatialGlassButton(
                        text = if (isZh) "发送任务" else "Send Task",
                        variant = GlassButtonVariant.PRIMARY,
                        compact = true,
                        enabled = settings.allowRemoteControl && remoteTaskPrompt.isNotBlank() && !agentState.remoteTaskRunning,
                        loading = agentState.remoteTaskRunning,
                        tooltipText = if (!settings.allowRemoteControl) {
                            if (isZh) "本机远端控制入口策略已关闭" else "Local remote-control ingress policy is off"
                        } else {
                            null
                        },
                        onClick = {
                            val prompt = remoteTaskPrompt.trim()
                            if (prompt.isNotEmpty()) {
                                val sent = SpatialAgentCoordinator.sendRemoteTaskFromHub(
                                    agentId = selectedRemote.agentId,
                                    peerRef = selectedRemote.peerId,
                                    prompt = prompt,
                                )
                                if (sent) {
                                    remoteTaskPrompt = ""
                                }
                            }
                        },
                    )
                }
                if (!settings.allowRemoteControl) {
                    Text(
                        text = if (isZh) {
                            "远端任务已禁用：请先开启上方的“允许智能体操控串流、MCP 与远端 Agent”。该开关只是本机 UI/工具入口策略，不是服务端安全边界。"
                        } else {
                            "Remote tasks are disabled: enable 'Allow Remote Stream, MCP & A2A Control' above. This switch is only a local UI/tool ingress policy, not a server-side security boundary."
                        },
                        color = Color(0xFFF5A629),
                        style = SpatialTypography.meta,
                    )
                }
                if (agentState.remoteTaskRunning) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpatialSpinner(sizeDp = 14.dp)
                        Text(
                            text = if (isZh) "远端 Agent 正在执行任务…" else "Remote agent is running the task…",
                            color = tokens.secondaryText.toComposeColor(),
                            style = SpatialTypography.meta,
                        )
                    }
                }
                agentState.remoteTaskError?.let { rawError ->
                    val errorText = when (rawError) {
                        "REMOTE_CONTROL_DISABLED" -> if (isZh) {
                            "本机远端控制入口策略已关闭，任务未发送。"
                        } else {
                            "Local remote-control ingress policy is disabled; the task was not sent."
                        }
                        "NO_CONTEXT" -> if (isZh) "任务失败：应用上下文尚未就绪。" else "Task failed: app context is not ready."
                        "SDK_UNAVAILABLE" -> if (isZh) "任务失败：AetherDesk SDK 不可用。" else "Task failed: AetherDesk SDK is unavailable."
                        else -> if (isZh) "任务失败：$rawError" else "Task failed: $rawError"
                    }
                    Text(
                        text = errorText,
                        color = Color(0xFFEB4752),
                        style = SpatialTypography.meta,
                    )
                }
                agentState.remoteTaskReply?.let { reply ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(tokens.accentSoft.toComposeColor(alphaScale = 0.38f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "A2A · ${agentState.remoteTaskAgentId ?: selectedRemote.agentId}",
                            color = Color(0xFF23D19E),
                            style = SpatialTypography.badge,
                        )
                        Text(
                            text = reply,
                            color = tokens.primaryText.toComposeColor(alphaScale = 0.95f),
                            style = SpatialTypography.body,
                        )
                    }
                }
            }
        }
    }
}
