package com.spatialworkbench.acp.security

import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.JsonValue
import com.spatialworkbench.agentcore.security.SensitiveRedactor as CoreSensitiveRedactor

/**
 * Facade re-exposing the shared redaction rules under `com.spatialworkbench.acp.security`.
 */
object SensitiveRedactor {
    const val DEFAULT_MAX_PREVIEW_CHARS: Int = CoreSensitiveRedactor.DEFAULT_MAX_PREVIEW_CHARS

    fun redactText(raw: String, maxChars: Int = DEFAULT_MAX_PREVIEW_CHARS): String =
        CoreSensitiveRedactor.redactText(raw, maxChars)

    fun redactUrl(rawUrl: String): String =
        CoreSensitiveRedactor.redactUrl(rawUrl)

    fun redactArgsJson(
        toolName: String,
        rawArgsJson: String,
        maxChars: Int = DEFAULT_MAX_PREVIEW_CHARS,
    ): String = CoreSensitiveRedactor.redactArgsJson(toolName, rawArgsJson, maxChars)

    fun redactArgsPreview(
        toolName: String,
        args: JsonObject,
        maxChars: Int = DEFAULT_MAX_PREVIEW_CHARS,
    ): String = CoreSensitiveRedactor.redactArgsPreview(toolName, args, maxChars)

    fun redactObject(canonicalTool: String, obj: JsonObject): JsonObject =
        CoreSensitiveRedactor.redactObject(canonicalTool, obj)

    fun redactJsonValue(value: JsonValue): JsonValue =
        CoreSensitiveRedactor.redactJsonValue(value)

    fun redactJsonString(rawJson: String): String =
        CoreSensitiveRedactor.redactJsonString(rawJson)

    fun stripControlChars(raw: String): String =
        CoreSensitiveRedactor.stripControlChars(raw)
}
