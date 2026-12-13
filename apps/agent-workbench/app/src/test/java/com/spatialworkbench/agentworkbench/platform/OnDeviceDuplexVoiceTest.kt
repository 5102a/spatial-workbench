package com.spatialworkbench.agentworkbench.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceDuplexVoiceTest {
    @Test
    fun bargeInIgnoresGracePeriodAndEchoBleed() {
        val gate = DuplexBargeInGate(hardwareAecEnabled = false, gracePeriodMs = 260L, requiredFrames = 5)
        val frame = ByteArray(1024) { 1 }

        // Inside grace period -> never triggers even with high RMS/VAD
        repeat(6) {
            assertNull(
                gate.feedFrame(
                    framePcm = frame,
                    micRms = 1200f,
                    playbackRms = 400f,
                    noiseFloor = 40f,
                    vadProb = 0.95f,
                    elapsedSinceTtsStartMs = 150L,
                ),
            )
        }

        // Speaker echo bleed (micRms < playbackRms * 0.40) -> rejected
        repeat(8) {
            assertNull(
                gate.feedFrame(
                    framePcm = frame,
                    micRms = 450f,
                    playbackRms = 1600f,
                    noiseFloor = 40f,
                    vadProb = 0.85f,
                    elapsedSinceTtsStartMs = 600L,
                ),
            )
        }
    }

    @Test
    fun bargeInTriggersOnSustainedHumanSpeechAndPreservesFrames() {
        val gate = DuplexBargeInGate(hardwareAecEnabled = true, gracePeriodMs = 260L, requiredFrames = 4)
        var triggered: List<ByteArray>? = null
        for (idx in 0 until 4) {
            val frame = ByteArray(1024) { (idx + 1).toByte() }
            triggered = gate.feedFrame(
                framePcm = frame,
                micRms = 700f,
                playbackRms = 900f,
                noiseFloor = 35f,
                vadProb = 0.82f,
                elapsedSinceTtsStartMs = 500L + idx * 32L,
            )
        }
        assertNotNull(triggered)
        assertEquals(4, triggered!!.size)
        assertEquals(1.toByte(), triggered[0][0])
        assertEquals(4.toByte(), triggered[3][0])
    }

    @Test
    fun senseVoiceTagStrippingAndKokoroSpeakerResolution() {
        assertEquals(
            "星澜同学，帮我切到巨幕影院。",
            OnDeviceSherpaVoiceEngine.cleanSenseVoiceOutput("<|zh|><|NEUTRAL|><|Speech|><|woitn|>星澜同学，帮我切到巨幕影院。"),
        )
        assertEquals(
            OnDeviceSherpaVoiceEngine.SPEAKER_ZH_CUTE_LIVELY,
            OnDeviceSherpaVoiceEngine.resolveKokoroSpeakerId("lively", "我在，请说。"),
        )
        assertEquals(
            OnDeviceSherpaVoiceEngine.SPEAKER_ZH_SWEET_CLEAR,
            OnDeviceSherpaVoiceEngine.resolveKokoroSpeakerId("sweet", "你好呀"),
        )
        assertEquals(
            OnDeviceSherpaVoiceEngine.SPEAKER_ZH_SOFT_WARM,
            OnDeviceSherpaVoiceEngine.resolveKokoroSpeakerId("soft", "收到啦"),
        )
        assertEquals(
            OnDeviceSherpaVoiceEngine.SPEAKER_EN_BRIGHT,
            OnDeviceSherpaVoiceEngine.resolveKokoroSpeakerId("lively", "Switched to cinema mode."),
        )
        assertTrue(VoiceEngineMode.parse(null) == VoiceEngineMode.OPENAI_API)
        assertTrue(VoiceEngineMode.parse("on_device_embedded") == VoiceEngineMode.ON_DEVICE_EMBEDDED)
    }

    @Test
    fun fuzzyPhoneticMatrixCatchesRealAsrWakeVariantsWithoutFalseTriggers() {
        val wakeWords = WakeWordMatcher.DEFAULT_WAKE_WORDS
        for (heard in listOf("新南同学。", "新郎同学。", "西南同学。", "青蓝同学。", "新来同学。", "星狼同学", "金立安同学。", "嗯，欣然同学", "你好心蓝")) {
            val hit = WakeWordMatcher.match(listOf(heard), wakeWords)
            assertNotNull("Expected fuzzy wake match for '$heard'", hit)
            assertTrue(hit is WakeWordMatch.WakeOnly)
        }
        val withCmd = WakeWordMatcher.match(listOf("金立安同学，帮我切到巨幕影院"), wakeWords)
        assertTrue(withCmd is WakeWordMatch.WakeWithCommand)
        assertEquals("帮我切到巨幕影院", (withCmd as WakeWordMatch.WakeWithCommand).command)

        for (nonWake in listOf("全局就是一个共享。", "呵呵呵。", "是真的太慢了，对不对？", "那我都就是只针对项目级别。", "直接排列组合出所有新兰同学的一个。")) {
            assertNull("Must NOT false-trigger on '$nonWake'", WakeWordMatcher.match(listOf(nonWake), wakeWords))
            assertTrue("Casual chatter should skip LLM wake decision", !WakeWordMatcher.shouldAskDecisionModel(nonWake, wakeWords))
        }
        assertTrue(WakeWordMatcher.shouldAskDecisionModel("嘿诺瓦，开透视", wakeWords))
        assertTrue(WakeWordMatcher.isDismissalCommand("退下吧"))
        assertTrue(WakeWordMatcher.isDismissalCommand("好了，先这样"))
        assertTrue(WakeWordMatcher.isDismissalCommand("回到待命"))
        assertTrue(!WakeWordMatcher.isDismissalCommand("帮我写一首关于再见的诗"))
    }

    @Test
    fun workspaceSandboxSupportsSafeReadWriteAndBlocksTraversal() {
        val root = java.nio.file.Files.createTempDirectory("spatial-sandbox-test").toFile()
        try {
            val sandbox = SpatialWorkspaceSandbox(root)
            val w1 = sandbox.writeFile("notes/plan.md", "# Plan\nReview at 10:00\n")
            assertTrue(w1.ok)
            val w2 = sandbox.writeFile("notes/plan.md", "Check A2A", append = true)
            assertTrue(w2.ok)

            val listed = sandbox.listFiles()
            assertTrue(listed.any { it.path == "notes/plan.md" })

            val read = sandbox.readFile("notes/plan.md")
            assertTrue(read.ok)
            assertTrue(read.payload.str("content").orEmpty().contains("Check A2A"))

            // Security: path traversal & absolute paths MUST be denied
            assertTrue(!sandbox.readFile("../secret.txt").ok)
            assertTrue(!sandbox.writeFile("/etc/passwd", "x").ok)
            assertTrue(!sandbox.deleteFile("notes/../../escape").ok)

            val del = sandbox.deleteFile("notes/plan.md")
            assertTrue(del.ok)
            assertTrue(!sandbox.readFile("notes/plan.md").ok)

            // Security: web.fetch SSRF host & CIDR blocking
            assertTrue(SpatialWebSearchClient.isPrivateOrBlockedHost("127.0.0.1"))
            assertTrue(SpatialWebSearchClient.isPrivateOrBlockedHost("192.168.1.10"))
            assertTrue(SpatialWebSearchClient.isPrivateOrBlockedHost("100.64.0.1"))
            assertTrue(SpatialWebSearchClient.isPrivateOrBlockedHost("localhost"))
            assertTrue(!SpatialWebSearchClient.isPrivateOrBlockedHost("developer.picoxr.com"))
            assertTrue(SpatialWebSearchClient.isPrivateOrBlockedAddress(java.net.InetAddress.getByName("100.64.1.2")))
            assertTrue(SpatialWebSearchClient.isPrivateOrBlockedAddress(java.net.InetAddress.getByName("0.0.0.1")))
            assertTrue(SpatialWebSearchClient.isPrivateOrBlockedAddress(java.net.InetAddress.getByName("::ffff:127.0.0.1")))
            assertTrue(!SpatialWebSearchClient.isPrivateOrBlockedAddress(java.net.InetAddress.getByName("8.8.8.8")))
        } finally {
            root.deleteRecursively()
        }
    }
}
