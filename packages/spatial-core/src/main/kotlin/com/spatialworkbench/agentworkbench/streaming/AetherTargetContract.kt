package com.spatialworkbench.agentworkbench.streaming

enum class StreamTransportMode {
    AETHERDESK_SDK,
    COMPANION_HTTP,
}

data class AetherTargetInput(
    val hostId: String,
    val directAddr: String = "",
    val relayUrl: String = "",
    val relayToken: String = "",
    val qualityPreset: String = "smooth",
    val targetFps: Int = 60,
)

/**
 * Pure Kotlin parser/validator for AetherDesk viewer connection parameters so both JVM tests
 * and PICO OS 6 stream windows share deterministic validation and shorthand parsing.
 */
object AetherTargetValidator {
    val QUALITY_PRESETS = listOf("smooth", "balanced", "sharp")

    /**
     * Supports either explicit `(hostId, directAddr)` or compact `hostId@ip:port` shorthand.
     * Returns null when the resulting hostId is blank or contains whitespace/control chars.
     */
    fun normalize(
        rawHostOrShorthand: String,
        rawDirectAddr: String = "",
        rawRelayUrl: String = "",
        rawRelayToken: String = "",
        qualityPreset: String = "smooth",
        targetFps: Int = 60,
    ): AetherTargetInput? {
        val trimmedHost = rawHostOrShorthand.trim()
        val trimmedAddr = rawDirectAddr.trim()
        if (trimmedHost.isEmpty()) return null

        val (resolvedHost, resolvedAddr) = if (
            trimmedHost.contains("@") &&
            !trimmedHost.startsWith("aether://", ignoreCase = true) &&
            trimmedAddr.isEmpty()
        ) {
            val idx = trimmedHost.indexOf('@')
            trimmedHost.substring(0, idx).trim() to trimmedHost.substring(idx + 1).trim()
        } else {
            trimmedHost to trimmedAddr
        }

        if (resolvedHost.isEmpty() || resolvedHost.any { it.isWhitespace() }) return null
        if (resolvedAddr.any { it.isWhitespace() }) return null

        val safePreset = qualityPreset.trim().lowercase().takeIf { it in QUALITY_PRESETS } ?: "smooth"
        return AetherTargetInput(
            hostId = resolvedHost,
            directAddr = resolvedAddr,
            relayUrl = rawRelayUrl.trim(),
            relayToken = rawRelayToken.trim(),
            qualityPreset = safePreset,
            targetFps = targetFps.coerceIn(15, 120),
        )
    }

    fun isPairOrConnectUri(raw: String): Boolean {
        val lower = raw.trim().lowercase()
        return lower.startsWith("aether://pair") || lower.startsWith("aether://connect")
    }
}
