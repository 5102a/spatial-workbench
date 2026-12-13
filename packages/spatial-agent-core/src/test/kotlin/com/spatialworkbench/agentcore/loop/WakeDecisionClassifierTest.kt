package com.spatialworkbench.agentcore.loop

import com.spatialworkbench.agentcore.ai.LlmEndpointConfig
import com.spatialworkbench.agentcore.ai.LlmProviderKind
import com.spatialworkbench.agentcore.ai.LlmReasoningEffort
import com.spatialworkbench.agentcore.ai.PiAiClient
import com.spatialworkbench.agentcore.ai.PiAiTurnResult
import com.spatialworkbench.agentcore.ai.PiMessage
import com.spatialworkbench.agentcore.ai.PiToolSpec
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeDecisionClassifierTest {
    @Test
    fun forcesReasoningEffortOffAndParsesFuzzyWakeAndCommand() {
        var capturedEffort: LlmReasoningEffort? = null
        val fakeClient = object : PiAiClient {
            override fun complete(
                config: LlmEndpointConfig,
                messages: List<PiMessage>,
                tools: List<PiToolSpec>,
                abortFlag: AtomicBoolean,
                onTextDelta: (String) -> Unit,
            ): PiAiTurnResult {
                capturedEffort = config.reasoningEffort
                val userMsg = (messages.last() as PiMessage.User).content
                val json = when {
                    userMsg.contains("青蓝同学") -> """{"wake": true, "command": "帮我切到巨幕影院"}"""
                    userMsg.contains("新南同学") -> """```json
{"wake":true,"command":""}
```"""
                    else -> """{"wake": false, "command": ""}"""
                }
                return PiAiTurnResult(text = json)
            }
        }
        val classifier = WakeDecisionClassifier(fakeClient)
        val cfg = LlmEndpointConfig(
            provider = LlmProviderKind.OPENAI_COMPATIBLE,
            baseUrl = "http://127.0.0.1:18080/v1",
            apiKey = "test",
            model = "deepseek-v4.1-flash",
            reasoningEffort = LlmReasoningEffort.MEDIUM,
        )

        val r1 = classifier.decide("青蓝同学，帮我切到巨幕影院", "星澜同学,你好星澜,hey nova", cfg)
        assertEquals(LlmReasoningEffort.OFF, capturedEffort)
        assertTrue(r1.shouldWake)
        assertEquals("帮我切到巨幕影院", r1.command)

        val r2 = classifier.decide("新南同学。", "星澜同学,你好星澜,hey nova", cfg)
        assertTrue(r2.shouldWake)
        assertEquals("", r2.command)

        val r3 = classifier.decide("全局就是一个共享。", "星澜同学,你好星澜,hey nova", cfg)
        assertFalse(r3.shouldWake)

        // Single-char filler skips LLM call completely
        val r4 = classifier.decide("哦。", "星澜同学,你好星澜,hey nova", cfg)
        assertFalse(r4.shouldWake)
    }
}
