package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.platform.VadUtteranceSegmenter
import com.spatialworkbench.agentworkbench.platform.WakeWordMatch
import com.spatialworkbench.agentworkbench.platform.WakeWordMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordMatcherTest {
    @Test
    fun matchesWakeOnlyAndSingleBreathCommandInChineseAndEnglish() {
        val primaryWake = WakeWordMatcher.match(listOf("星澜同学！"), WakeWordMatcher.DEFAULT_WAKE_WORDS)
        assertTrue(primaryWake is WakeWordMatch.WakeOnly)

        val primaryCmd = WakeWordMatcher.match(
            listOf("星兰同学，切到巨幕影院"),
            WakeWordMatcher.DEFAULT_WAKE_WORDS,
        )
        assertTrue(primaryCmd is WakeWordMatch.WakeWithCommand)
        assertEquals("切到巨幕影院", (primaryCmd as WakeWordMatch.WakeWithCommand).command)

        val wakeOnly = WakeWordMatcher.match(listOf("你好，星澜！"), WakeWordMatcher.DEFAULT_WAKE_WORDS)
        assertTrue(wakeOnly is WakeWordMatch.WakeOnly)

        val oneBreath = WakeWordMatcher.match(
            listOf("你好星澜，帮我切到巨幕影院"),
            WakeWordMatcher.DEFAULT_WAKE_WORDS,
        )
        assertTrue(oneBreath is WakeWordMatch.WakeWithCommand)
        assertEquals("帮我切到巨幕影院", (oneBreath as WakeWordMatch.WakeWithCommand).command)

        val homophone = WakeWordMatcher.match(
            listOf("你好星兰 换深色主题"),
            WakeWordMatcher.DEFAULT_WAKE_WORDS,
        )
        assertTrue(homophone is WakeWordMatch.WakeWithCommand)
        assertEquals("换深色主题", (homophone as WakeWordMatch.WakeWithCommand).command)

        val english = WakeWordMatcher.match(
            listOf("Hey Nova, switch to stream workstation"),
            WakeWordMatcher.DEFAULT_WAKE_WORDS,
        )
        assertTrue(english is WakeWordMatch.WakeWithCommand)
        assertEquals("switch to stream workstation", (english as WakeWordMatch.WakeWithCommand).command)
    }

    @Test
    fun latinWordBoundaryPreventsFalseTriggersAndRespectsCustomWakeWords() {
        assertNull(
            WakeWordMatcher.match(
                listOf("We need more innovation in spatial UI"),
                WakeWordMatcher.DEFAULT_WAKE_WORDS,
            ),
        )
        // Custom wake word list without 星澜 must NOT trigger on 星兰 alias
        assertNull(
            WakeWordMatcher.match(
                listOf("你好星兰"),
                "贾维斯,jarvis",
            ),
        )
        val customHit = WakeWordMatcher.match(listOf("贾维斯，打开透视"), "贾维斯,jarvis")
        assertTrue(customHit is WakeWordMatch.WakeWithCommand)
        assertEquals("打开透视", (customHit as WakeWordMatch.WakeWithCommand).command)

        // Mid-sentence mentions must NOT false-trigger wake standby
        assertNull(WakeWordMatcher.match(listOf("今天下午去新兰广场喝咖啡"), WakeWordMatcher.DEFAULT_WAKE_WORDS))
        assertNull(WakeWordMatcher.match(listOf("I saw a Chevy Nova yesterday"), WakeWordMatcher.DEFAULT_WAKE_WORDS))
        // Removing bare "星澜" (keeping only "你好星澜") must NOT expand bare "新兰"
        assertNull(WakeWordMatcher.match(listOf("新兰帮我打开影院"), "你好星澜"))
        // Mixed CJK+ASCII phrase still enforces trailing ASCII boundary
        assertNull(WakeWordMatcher.match(listOf("你好novalue"), "你好nova"))
    }

    @Test
    fun extractsLoopbackPortOnlyForLocalGatewayUrls() {
        assertEquals(18080, WakeWordMatcher.extractLocalLoopbackPort("http://127.0.0.1:18080/v1"))
        assertEquals(18082, WakeWordMatcher.extractLocalLoopbackPort("http://localhost:18082/v1"))
        assertNull(WakeWordMatcher.extractLocalLoopbackPort("https://api.openai.com/v1"))
        assertNull(WakeWordMatcher.extractLocalLoopbackPort("http://192.168.1.10:18080/v1"))
        assertNull(WakeWordMatcher.extractLocalLoopbackPort("http://127.0.0.1/v1"))
    }

    @Test
    fun vadSegmenterPreservesPreRollAndRejectsBriefClicks() {
        val vad = VadUtteranceSegmenter(
            preRollFrames = 4,
            onsetFramesRequired = 2,
            minSpeechFrames = 5,
            silenceEndFrames = 6,
            maxUtteranceFrames = 50,
        )
        val quiet = ByteArray(1280) { 1 }
        val loud = ByteArray(1280) { 42 }

        // Ambient silence + 2-frame brief click must NOT emit an utterance
        repeat(6) { assertNull(vad.feedFrame(quiet, 25f)) }
        repeat(2) { assertNull(vad.feedFrame(loud, 280f)) }
        repeat(8) { assertNull(vad.feedFrame(quiet, 25f)) }

        // Real quiet Pico mic speech (6 frames @ RMS=260) preceded by pre-roll -> emits PCM
        repeat(5) { assertNull(vad.feedFrame(quiet, 25f)) }
        repeat(6) { assertNull(vad.feedFrame(loud, 260f)) }
        var emitted: ByteArray? = null
        repeat(6) {
            val out = vad.feedFrame(quiet, 25f)
            if (out != null) emitted = out
        }
        assertTrue("Expected VAD utterance bytes", emitted != null)
        // Includes 4 pre-roll frames + 5 remaining loud frames + 6 trailing silence frames = 15 frames
        assertTrue("Expected pre-roll + speech frames", emitted!!.size >= 12 * 1280)
    }
}
