package com.spatialworkbench.agentworkbench.platform

/**
 * Echo-aware half/full-duplex barge-in detector running on 32ms (512-sample @ 16kHz) frames
 * while星澜 is speaking. Combines Silero VAD neural speech probability with dynamic playback-echo
 * RMS margin so speaker bleed does not self-interrupt while human speech breaks in within ~150ms
 * without losing the opening syllables.
 */
class DuplexBargeInGate(
    private val hardwareAecEnabled: Boolean,
    private val gracePeriodMs: Long = 260L,
    private val requiredFrames: Int = if (hardwareAecEnabled) 4 else 5,
) {
    private val candidateFrames = ArrayList<ByteArray>(8)
    private var missAllowanceUsed = false

    fun reset() {
        candidateFrames.clear()
        missAllowanceUsed = false
    }

    /**
     * Feed one 32ms PCM16 frame captured while TTS is playing.
     * Returns the buffered trigger frames the moment sustained human barge-in is confirmed, or null.
     */
    fun feedFrame(
        framePcm: ByteArray,
        micRms: Float,
        playbackRms: Float,
        noiseFloor: Float,
        vadProb: Float?,
        elapsedSinceTtsStartMs: Long,
    ): List<ByteArray>? {
        if (elapsedSinceTtsStartMs < gracePeriodMs) {
            reset()
            return null
        }
        val rmsFloor = if (hardwareAecEnabled) 115f else 220f
        val echoFactor = if (hardwareAecEnabled) 0.22f else 0.40f
        val rmsThreshold = maxOf(rmsFloor, noiseFloor * 2.4f, playbackRms * echoFactor)
        val vadThreshold = if (hardwareAecEnabled) 0.52f else 0.62f

        val humanSpeech = micRms >= rmsThreshold && (vadProb == null || vadProb >= vadThreshold)
        if (humanSpeech) {
            candidateFrames.add(framePcm.copyOf())
            missAllowanceUsed = false
            if (candidateFrames.size >= requiredFrames) {
                val triggered = candidateFrames.toList()
                reset()
                return triggered
            }
            return null
        }

        // Allow 1 brief dip (e.g. unvoiced plosive) once >= 2 speech frames were seen.
        if (candidateFrames.size >= 2 && !missAllowanceUsed) {
            missAllowanceUsed = true
            candidateFrames.add(framePcm.copyOf())
            return null
        }
        reset()
        return null
    }
}
