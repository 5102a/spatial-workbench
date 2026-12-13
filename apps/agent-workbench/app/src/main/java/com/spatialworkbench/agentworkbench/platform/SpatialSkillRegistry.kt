package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.acp.AcpRemoteAgentSummary
import com.spatialworkbench.acp.AcpSkillDocument
import com.spatialworkbench.acp.AcpSkillSummary
import java.io.File

/**
 * Lightweight Agent Skills registry combining:
 * 1. Built-in spatial workflow skills,
 * 2. Local Markdown skills dropped in `<filesDir>/skills/` (`*.md` or `SKILL.md` subfolders),
 * 3. Remote skills dynamically discovered from paired AetherDesk A2A Hub agents.
 */
object SpatialSkillRegistry {
    private val BUILTIN_SKILLS: List<AcpSkillDocument> = listOf(
        AcpSkillDocument(
            id = "spatial-cockpit-director",
            name = "空间驾驶舱导演",
            instructions = "根据用户意图一键编排 Pico Space Pro 空间布局、视觉风格与全景/MR 透视：" +
                "工作编码优先 STREAM_WORKSTATION + MIDNIGHT_COCKPIT；观影优先 CINEMA_THEATER + 调光；现实交互优先 mr_passthrough。",
            source = "builtin",
        ),
        AcpSkillDocument(
            id = "web-research-brief",
            name = "联网调研简报",
            instructions = "遇到实时新闻、技术方案对比或资料核实：1) 用 web.search 检索权威来源；" +
                "2) 复杂多主题对比用 agent.spawn_subagent 并行拆分调研；3) 输出结构化要点供大屏阅读，语音播报交给口语化改写。",
            source = "builtin",
        ),
        AcpSkillDocument(
            id = "a2a-dev-delegation",
            name = "AetherDesk 跨设备研发协同",
            instructions = "涉及修改电脑代码、跑测试或调用 PC 工具时：1) 先调 a2a.discover_agents 确认电脑端在线的 codex / claude / agy；" +
                "2) 用 a2a.send_task 派发清晰任务并说明验收标准；3) 汇报结果摘要与风险点。",
            source = "builtin",
        ),
        AcpSkillDocument(
            id = "mcp-tool-bridge",
            name = "MCP 扩展工具桥接",
            instructions = "当用户要求访问外部笔记、日历、数据库或电脑侧 MCP 服务时：" +
                "先调用 mcp.list_servers 获取可用工具与参数描述，再调用 mcp.call_tool 执行并总结结果。",
            source = "builtin",
        ),
    )

    fun listSkills(
        skillsDir: File? = null,
        remoteAgents: List<AcpRemoteAgentSummary> = emptyList(),
        extraSkillsDirs: List<File> = emptyList(),
    ): List<AcpSkillSummary> {
        val out = ArrayList<AcpSkillSummary>()
        BUILTIN_SKILLS.forEach { doc ->
            out += AcpSkillSummary(
                id = doc.id,
                name = doc.name,
                description = doc.instructions.take(80),
                source = doc.source,
            )
        }
        loadLocalMarkdownSkills(listOfNotNull(skillsDir) + extraSkillsDirs).forEach { doc ->
            out += AcpSkillSummary(
                id = doc.id,
                name = doc.name,
                description = doc.instructions.lineSequence().firstOrNull { it.isNotBlank() }?.take(80).orEmpty(),
                source = doc.source,
            )
        }
        remoteAgents.forEach { ra ->
            ra.skills.forEach { sk ->
                val clean = sk.trim()
                if (clean.isNotEmpty()) {
                    out += AcpSkillSummary(
                        id = "a2a:${ra.agentId}:$clean",
                        name = "${ra.name} · $clean",
                        description = "Remote A2A skill on ${ra.peerName} (${ra.adapter}) — delegate via a2a.send_task(agentId='${ra.agentId}')",
                        source = "a2a:${ra.peerName}",
                    )
                }
            }
        }
        return out
    }

    fun loadSkill(
        skillId: String,
        skillsDir: File? = null,
        remoteAgents: List<AcpRemoteAgentSummary> = emptyList(),
        extraSkillsDirs: List<File> = emptyList(),
    ): AcpSkillDocument? {
        val target = skillId.trim()
        BUILTIN_SKILLS.firstOrNull { it.id.equals(target, ignoreCase = true) }?.let { return it }
        loadLocalMarkdownSkills(listOfNotNull(skillsDir) + extraSkillsDirs).firstOrNull { it.id.equals(target, ignoreCase = true) }?.let { return it }
        if (target.startsWith("a2a:", ignoreCase = true)) {
            val parts = target.split(":", limit = 3)
            if (parts.size == 3) {
                val agentId = parts[1]
                val skill = parts[2]
                val ra = remoteAgents.firstOrNull { it.agentId.equals(agentId, ignoreCase = true) }
                if (ra != null) {
                    return AcpSkillDocument(
                        id = target,
                        name = "${ra.name} · $skill",
                        instructions = "Delegate this '$skill' capability to remote A2A agent '${ra.agentId}' (${ra.name}) on peer '${ra.peerName}' using a2a.send_task.",
                        source = "a2a:${ra.peerName}",
                    )
                }
            }
        }
        return null
    }

    private fun loadLocalMarkdownSkills(skillsDirs: List<File>): List<AcpSkillDocument> {
        val out = ArrayList<AcpSkillDocument>()
        val seenIds = HashSet<String>()
        for (skillsDir in skillsDirs) {
            if (!skillsDir.exists() || !skillsDir.isDirectory) continue
            skillsDir.listFiles().orEmpty().sortedBy { it.name }.forEach { entry ->
                val file = when {
                    entry.isFile && entry.name.endsWith(".md", ignoreCase = true) -> entry
                    entry.isDirectory -> File(entry, "SKILL.md").takeIf { it.isFile }
                    else -> null
                } ?: return@forEach
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.trim().orEmpty()
                if (text.isEmpty()) return@forEach
                val id = entry.name.removeSuffix(".md").trim()
                if (!seenIds.add(id.lowercase())) return@forEach
                val title = text.lineSequence().firstOrNull { it.startsWith("#") }?.trimStart('#', ' ')?.ifBlank { id } ?: id
                out += AcpSkillDocument(
                    id = id,
                    name = title,
                    instructions = text.take(4000),
                    source = "local",
                )
            }
        }
        return out
    }
}
