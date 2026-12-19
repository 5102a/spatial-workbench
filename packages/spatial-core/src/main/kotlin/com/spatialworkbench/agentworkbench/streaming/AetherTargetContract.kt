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
    val QUALITY_PRESETS = listOf("smooth", "sharp", "bandwidth_saver")

    /**
     * Maps legacy/alias quality names to AetherDesk 0.8.4's supported presets.
     * `coding_sharp` was used by older Spatial Workbench builds and is kept compatible at
     * every ingress instead of being forwarded verbatim to the SDK.
     */
    fun normalizeQualityPreset(raw: String?): String {
        val normalized = raw.orEmpty().trim().lowercase().replace('-', '_').replace(' ', '_')
        return when (normalized) {
            "sharp", "coding_sharp", "coding", "high", "quality", "clear" -> "sharp"
            "bandwidth_saver", "bandwidth_saver_mode", "saver", "low_bandwidth", "low" -> "bandwidth_saver"
            "smooth", "balanced", "balance", "medium", "auto" -> "smooth"
            else -> "smooth"
        }
    }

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

        val safePreset = normalizeQualityPreset(qualityPreset)
        return AetherTargetInput(
            hostId = resolvedHost,
            directAddr = resolvedAddr,
            relayUrl = rawRelayUrl.trim(),
            relayToken = rawRelayToken.trim(),
            qualityPreset = safePreset,
            targetFps = targetFps.coerceIn(15, 60),
        )
    }

    fun isPairOrConnectUri(raw: String): Boolean {
        val lower = raw.trim().lowercase()
        return lower.startsWith("aether://pair") || lower.startsWith("aether://connect")
    }
}
