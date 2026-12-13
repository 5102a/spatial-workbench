package com.spatialworkbench.agentworkbench

import com.spatialworkbench.acp.AcpRemoteAgentSummary
import com.spatialworkbench.agentworkbench.platform.SpatialMcpClient
import com.spatialworkbench.agentworkbench.platform.SpatialSkillRegistry
import com.spatialworkbench.agentworkbench.platform.SpatialWebSearchClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialAgentExtensionsTest {
    @Test
    fun webSearchParsesBingRssXmlAndDuckDuckGoJson() {
        val sampleRss = """
            <?xml version="1.0" encoding="utf-8"?>
            <rss version="2.0"><channel>
              <item>
                <title>DeepSeek V4.1 &amp; Spatial AI</title>
                <link>https://example.com/ds</link>
                <description>&lt;b&gt;Fast&lt;/b&gt; reasoning model for Pico.</description>
              </item>
            </channel></rss>
        """.trimIndent()
        val items = SpatialWebSearchClient.parseBingRssXml(sampleRss, limit = 5, source = "bing-cn")
        assertEquals(1, items.size)
        assertEquals("DeepSeek V4.1 & Spatial AI", items[0].title)
        assertEquals("https://example.com/ds", items[0].url)
        assertEquals("Fast reasoning model for Pico.", items[0].snippet)

        val ddgJson = """{"Heading":"Pico","AbstractText":"Spatial headset","AbstractURL":"https://pico.example"}"""
        val ddgItems = SpatialWebSearchClient.parseDuckDuckGoJson(ddgJson, limit = 3)
        assertEquals(1, ddgItems.size)
        assertEquals("Spatial headset", ddgItems[0].snippet)
    }

    @Test
    fun mcpClientParsesServerListAndJsonRpcResponses() {
        val parsed = SpatialMcpClient.parseServerList("notes=http://127.0.0.1:8931/mcp\nhttps://mcp.example.com/rpc, bad=ftp://nope")
        assertEquals(2, parsed.size)
        assertEquals("notes", parsed[0].name)
        assertEquals("http://127.0.0.1:8931/mcp", parsed[0].endpointUrl)
        assertEquals("mcp.example.com", parsed[1].name)

        val sseResp = """
            event: message
            data: {"jsonrpc":"2.0","id":"list-1","result":{"tools":[{"name":"search_notes","description":"Search notes"}]}}
        """.trimIndent()
        val tools = SpatialMcpClient.parseToolsListResponse(sseResp)
        assertEquals(1, tools.size)
        assertEquals("search_notes", tools[0].name)

        val callOut = SpatialMcpClient.parseToolCallResponse(
            "notes",
            "search_notes",
            """{"jsonrpc":"2.0","id":"1","result":{"content":[{"type":"text","text":"Found 3 notes"}]}}""",
        )
        assertTrue(callOut.ok)
        assertEquals("Found 3 notes", callOut.summary)
    }

    @Test
    fun skillRegistryCombinesBuiltinAndRemoteA2aSkills() {
        val remote = listOf(
            AcpRemoteAgentSummary(
                peerId = "pc-1",
                peerName = "DEV-WORKSTATION",
                agentId = "codex",
                name = "Codex CLI",
                description = "Coding agent",
                adapter = "codex-cli",
                available = true,
                skills = listOf("coding", "review"),
            ),
        )
        val skills = SpatialSkillRegistry.listSkills(skillsDir = null, remoteAgents = remote)
        assertTrue(skills.any { it.id == "web-research-brief" })
        assertTrue(skills.any { it.id == "a2a:codex:coding" })

        val doc = SpatialSkillRegistry.loadSkill("a2a:codex:coding", remoteAgents = remote)
        assertNotNull(doc)
        assertTrue(doc!!.instructions.contains("codex"))
    }
}
