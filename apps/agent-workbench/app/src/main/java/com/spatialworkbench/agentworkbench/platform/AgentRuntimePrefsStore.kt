package com.spatialworkbench.agentworkbench.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.spatialworkbench.agentcore.ai.LlmEndpointConfig
import com.spatialworkbench.agentcore.ai.LlmProviderKind
import com.spatialworkbench.agentcore.ai.LlmReasoningEffort
import java.io.File
import org.json.JSONObject

enum class VoiceEngineMode(val wireId: String) {
    OPENAI_API("openai_api"),
    ON_DEVICE_EMBEDDED("on_device_embedded"),
    SYSTEM_QUALCOMM("system_qualcomm");

    companion object {
        fun parse(raw: String?): VoiceEngineMode =
            entries.firstOrNull {
                it.wireId.equals(raw?.trim(), ignoreCase = true) ||
                    it.name.equals(raw?.trim(), ignoreCase = true)
            } ?: OPENAI_API
    }
}

data class AgentRuntimeSettings(
    val llmConfig: LlmEndpointConfig = LlmEndpointConfig(),
    val voiceEngineMode: VoiceEngineMode = VoiceEngineMode.OPENAI_API,
    val voiceApiBaseUrl: String = "http://127.0.0.1:18086/v1",
    val voiceApiKey: String = "",
    val sttModel: String = "qwen3-asr-1.7b",
    val ttsModel: String = "tts-1",
    val ttsVoice: String = "vivian",
    val ttsReplyEnabled: Boolean = true,
    val wakeWordEnabled: Boolean = true,
    val wakeWords: String = WakeWordMatcher.DEFAULT_WAKE_WORDS,
    val a2aHostEnabled: Boolean = false,
    val a2aAgentId: String = DEFAULT_AGENT_ID,
    val a2aAgentName: String = DEFAULT_AGENT_NAME,
    val allowRemoteControl: Boolean = false,
    val mcpServersSpec: String = "",
) {
    companion object {
        const val DEFAULT_AGENT_ID = "xinglan"
        const val DEFAULT_AGENT_NAME = "星澜 · Nova"
    }
    fun effectiveVoiceBaseUrl(): String =
        voiceApiBaseUrl.trim().ifEmpty {
            if (llmConfig.provider == LlmProviderKind.OPENAI_COMPATIBLE) {
                llmConfig.baseUrl.trim()
            } else {
                LlmProviderKind.OPENAI_COMPATIBLE.defaultBaseUrl
            }
        }

    /**
     * Never forward an Anthropic or Gemini API key to an OpenAI Whisper/TTS endpoint:
     * only fall back to `llmConfig.apiKey` when `voiceApiKey` and custom `voiceApiBaseUrl` are
     * blank AND the active LLM provider is already `OPENAI_COMPATIBLE`.
     */
    fun effectiveVoiceApiKey(): String {
        val explicit = voiceApiKey.trim()
        if (explicit.isNotEmpty()) return explicit
        return if (voiceApiBaseUrl.isBlank() && llmConfig.provider == LlmProviderKind.OPENAI_COMPATIBLE) {
            llmConfig.apiKey.trim()
        } else {
            ""
        }
    }
}

internal const val AGENT_SECURITY_SCHEMA_VERSION = 1

internal data class SecurityPrefsResolution(
    val a2aHostEnabled: Boolean,
    val allowRemoteControl: Boolean,
    val needsMigration: Boolean,
    val upgradeNoticePending: Boolean,
)

/**
 * Resolves the fail-closed security toggles (`a2aHostEnabled`, `allowRemoteControl`).
 * Fresh installs and legacy installs without the security schema migration are forced off;
 * only a value written after migration (an explicit user re-enable) survives reload.
 */
internal fun resolveSecurityPrefsForLoad(
    storedA2aHostEnabled: Boolean,
    storedAllowRemoteControl: Boolean,
    storedSchemaVersion: Int,
    hasExistingPreferences: Boolean,
): SecurityPrefsResolution {
    if (storedSchemaVersion >= AGENT_SECURITY_SCHEMA_VERSION) {
        return SecurityPrefsResolution(
            a2aHostEnabled = storedA2aHostEnabled,
            allowRemoteControl = storedAllowRemoteControl,
            needsMigration = false,
            upgradeNoticePending = false,
        )
    }
    return SecurityPrefsResolution(
        a2aHostEnabled = false,
        allowRemoteControl = false,
        needsMigration = true,
        upgradeNoticePending = hasExistingPreferences,
    )
}

/**
 * Applies one-shot auto-pair security toggles fail-closed: when `a2aHostEnabled` or
 * `allowRemoteControl` is omitted from the auto-pair JSON, the result is `false` even if
 * [base] had previously enabled it. Only an explicit field in the auto-pair file can set `true`.
 */
internal fun applyAutoPairSecurityPrefs(
    base: AgentRuntimeSettings,
    explicitA2aHostEnabled: Boolean?,
    explicitAllowRemoteControl: Boolean?,
): AgentRuntimeSettings = base.copy(
    a2aHostEnabled = explicitA2aHostEnabled ?: false,
    allowRemoteControl = explicitAllowRemoteControl ?: false,
)

/**
 * Persists Pi-Core LLM API configuration, Voice STT/TTS engine settings, and AetherDesk A2A Hub
 * registration toggles in app-private SharedPreferences (excluded from Android Cloud Backup &
 * Device Transfer), with one-shot local provisioning via `agent_llm_autopair.json` that deletes
 * the temporary provisioning file immediately upon import so secrets never linger on external storage.
 *
 * Security toggles default to fail-closed (`a2aHostEnabled=false`, `allowRemoteControl=false`).
 * Legacy installs are migrated once and receive a pending one-time guidance flag
 * ([consumeSecurityUpgradeNotice]); the Controls → Nova & A2A UI must present the guidance before
 * the user explicitly re-enables either toggle.
 */
object AgentRuntimePrefsStore {
    private const val TAG = "AgentRuntimePrefsStore"
    private const val PREFS_NAME = "spatial_agent_prefs_v1"
    private const val AUTOPAIR_FILENAME = "agent_llm_autopair.json"

    private const val KEY_PROVIDER = "llm_provider"
    private const val KEY_BASE_URL = "llm_base_url"
    private const val KEY_API_KEY = "llm_api_key"
    private const val KEY_MODEL = "llm_model"
    private const val KEY_REASONING_EFFORT = "llm_reasoning_effort"
    private const val KEY_STREAMING = "llm_streaming"
    private const val KEY_VOICE_MODE = "voice_engine_mode"
    private const val KEY_VOICE_BASE_URL = "voice_api_base_url"
    private const val KEY_VOICE_API_KEY = "voice_api_key"
    private const val KEY_STT_MODEL = "voice_stt_model"
    private const val KEY_TTS_MODEL = "voice_tts_model"
    private const val KEY_TTS_VOICE = "voice_tts_voice"
    private const val KEY_TTS_ENABLED = "voice_tts_enabled"
    private const val KEY_WAKE_WORD_ENABLED = "voice_wake_word_enabled"
    private const val KEY_WAKE_WORDS = "voice_wake_words"
    private const val KEY_A2A_HOST_ENABLED = "a2a_host_enabled"
    private const val KEY_A2A_AGENT_ID = "a2a_agent_id"
    private const val KEY_A2A_AGENT_NAME = "a2a_agent_name"
    private const val KEY_ALLOW_REMOTE_CONTROL = "allow_remote_control"
    private const val KEY_MCP_SERVERS_SPEC = "mcp_servers_spec"
    private const val KEY_AUTOPAIR_MTIME = "llm_autopair_mtime"
    private const val KEY_SECURITY_SCHEMA_VERSION = "agent_security_schema_version"
    private const val KEY_SECURITY_UPGRADE_NOTICE_PENDING = "agent_security_upgrade_notice_pending"

    fun load(context: Context): AgentRuntimeSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val securityResolution = resolveSecurityPrefsForLoad(
            storedA2aHostEnabled = prefs.getBoolean(KEY_A2A_HOST_ENABLED, false),
            storedAllowRemoteControl = prefs.getBoolean(KEY_ALLOW_REMOTE_CONTROL, false),
            storedSchemaVersion = prefs.getInt(KEY_SECURITY_SCHEMA_VERSION, 0),
            hasExistingPreferences = prefs.all.isNotEmpty(),
        )
        if (securityResolution.needsMigration) {
            prefs.edit()
                .putBoolean(KEY_A2A_HOST_ENABLED, securityResolution.a2aHostEnabled)
                .putBoolean(KEY_ALLOW_REMOTE_CONTROL, securityResolution.allowRemoteControl)
                .putInt(KEY_SECURITY_SCHEMA_VERSION, AGENT_SECURITY_SCHEMA_VERSION)
                .putBoolean(KEY_SECURITY_UPGRADE_NOTICE_PENDING, securityResolution.upgradeNoticePending)
                .apply()
        }
        val existingAgentId = prefs.getString(KEY_A2A_AGENT_ID, AgentRuntimeSettings.DEFAULT_AGENT_ID)
            .orEmpty().ifBlank { AgentRuntimeSettings.DEFAULT_AGENT_ID }
        val existingAgentName = prefs.getString(KEY_A2A_AGENT_NAME, AgentRuntimeSettings.DEFAULT_AGENT_NAME)
            .orEmpty().ifBlank { AgentRuntimeSettings.DEFAULT_AGENT_NAME }
        val provider = LlmProviderKind.parse(prefs.getString(KEY_PROVIDER, null))
        val existing = AgentRuntimeSettings(
            llmConfig = LlmEndpointConfig(
                provider = provider,
                baseUrl = prefs.getString(KEY_BASE_URL, null)?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl,
                apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
                model = prefs.getString(KEY_MODEL, null)?.takeIf { it.isNotBlank() } ?: provider.defaultModel,
                reasoningEffort = LlmReasoningEffort.parse(prefs.getString(KEY_REASONING_EFFORT, null)),
                streamingEnabled = prefs.getBoolean(KEY_STREAMING, true),
            ),
            voiceEngineMode = VoiceEngineMode.parse(prefs.getString(KEY_VOICE_MODE, null)),
            voiceApiBaseUrl = prefs.getString(KEY_VOICE_BASE_URL, "http://127.0.0.1:18086/v1").orEmpty(),
            voiceApiKey = prefs.getString(KEY_VOICE_API_KEY, "").orEmpty(),
            sttModel = prefs.getString(KEY_STT_MODEL, "qwen3-asr-1.7b").orEmpty().ifBlank { "qwen3-asr-1.7b" },
            ttsModel = prefs.getString(KEY_TTS_MODEL, "tts-1").orEmpty().ifBlank { "tts-1" },
            ttsVoice = prefs.getString(KEY_TTS_VOICE, "vivian").orEmpty().ifBlank { "vivian" },
            ttsReplyEnabled = prefs.getBoolean(KEY_TTS_ENABLED, true),
            wakeWordEnabled = prefs.getBoolean(KEY_WAKE_WORD_ENABLED, true),
            wakeWords = prefs.getString(KEY_WAKE_WORDS, WakeWordMatcher.DEFAULT_WAKE_WORDS)
                .orEmpty().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS },
            a2aHostEnabled = securityResolution.a2aHostEnabled,
            a2aAgentId = existingAgentId,
            a2aAgentName = existingAgentName,
            allowRemoteControl = securityResolution.allowRemoteControl,
            mcpServersSpec = prefs.getString(KEY_MCP_SERVERS_SPEC, "").orEmpty(),
        )

        val lastMtime = prefs.getLong(KEY_AUTOPAIR_MTIME, -1L)
        readLocalAutoPair(context, existing)?.let { (imported, file, mtime) ->
            val deleted = runCatching { file.delete() }.getOrDefault(false)
            if (!deleted && file.exists()) {
                Log.w(TAG, "Could not delete one-shot autopair file; will retry deletion on next launch")
            }
            if (mtime != lastMtime) {
                save(context, imported)
                if (deleted || !file.exists()) {
                    prefs.edit().putLong(KEY_AUTOPAIR_MTIME, mtime).apply()
                }
                return imported
            }
        }

        return existing
    }

    fun save(context: Context, settings: AgentRuntimeSettings) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_PROVIDER, settings.llmConfig.provider.wireId)
            .putString(KEY_BASE_URL, settings.llmConfig.baseUrl.trim())
            .putString(KEY_API_KEY, settings.llmConfig.apiKey.trim())
            .putString(KEY_MODEL, settings.llmConfig.model.trim())
            .putString(KEY_REASONING_EFFORT, settings.llmConfig.reasoningEffort.wireId)
            .putBoolean(KEY_STREAMING, settings.llmConfig.streamingEnabled)
            .putString(KEY_VOICE_MODE, settings.voiceEngineMode.wireId)
            .putString(KEY_VOICE_BASE_URL, settings.voiceApiBaseUrl.trim())
            .putString(KEY_VOICE_API_KEY, settings.voiceApiKey.trim())
            .putString(KEY_STT_MODEL, settings.sttModel.trim())
            .putString(KEY_TTS_MODEL, settings.ttsModel.trim())
            .putString(KEY_TTS_VOICE, settings.ttsVoice.trim())
            .putBoolean(KEY_TTS_ENABLED, settings.ttsReplyEnabled)
            .putBoolean(KEY_WAKE_WORD_ENABLED, settings.wakeWordEnabled)
            .putString(KEY_WAKE_WORDS, settings.wakeWords.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS })
            .putBoolean(KEY_A2A_HOST_ENABLED, settings.a2aHostEnabled)
            .putString(KEY_A2A_AGENT_ID, settings.a2aAgentId.trim().ifBlank { AgentRuntimeSettings.DEFAULT_AGENT_ID })
            .putString(KEY_A2A_AGENT_NAME, settings.a2aAgentName.trim().ifBlank { AgentRuntimeSettings.DEFAULT_AGENT_NAME })
            .putBoolean(KEY_ALLOW_REMOTE_CONTROL, settings.allowRemoteControl)
            .putString(KEY_MCP_SERVERS_SPEC, settings.mcpServersSpec.trim())
            .putInt(KEY_SECURITY_SCHEMA_VERSION, AGENT_SECURITY_SCHEMA_VERSION)
            .apply()
    }

    /**
     * True when a migrated legacy install still needs to show the fail-closed security guidance.
     * UI carrier follow-up: surface it in Controls → Nova & A2A before the user re-enables toggles.
     */
    fun isSecurityUpgradeNoticePending(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SECURITY_UPGRADE_NOTICE_PENDING, false)

    /**
     * Consumes the pending one-time guidance flag, returning true at most once per migrated install.
     */
    fun consumeSecurityUpgradeNotice(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pending = prefs.getBoolean(KEY_SECURITY_UPGRADE_NOTICE_PENDING, false)
        if (pending) {
            prefs.edit().putBoolean(KEY_SECURITY_UPGRADE_NOTICE_PENDING, false).apply()
        }
        return pending
    }

    private fun readLocalAutoPair(
        context: Context,
        base: AgentRuntimeSettings,
    ): Triple<AgentRuntimeSettings, File, Long>? {
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val candidates = listOfNotNull(
            File(context.filesDir, AUTOPAIR_FILENAME),
            if (isDebuggable) context.getExternalFilesDir(null)?.let { File(it, AUTOPAIR_FILENAME) } else null,
        )
        for (file in candidates) {
            if (!file.exists() || !file.isFile) continue
            val parsed = runCatching {
                val json = JSONObject(file.readText(Charsets.UTF_8))
                val provider = if (json.has("provider")) LlmProviderKind.parse(json.optString("provider")) else base.llmConfig.provider
                val baseUrl = if (json.has("baseUrl")) {
                    json.optString("baseUrl", "").trim().ifBlank { provider.defaultBaseUrl }
                } else {
                    base.llmConfig.baseUrl
                }
                val apiKey = if (json.has("apiKey")) json.optString("apiKey", "").trim() else base.llmConfig.apiKey
                val model = if (json.has("model")) {
                    json.optString("model", "").trim().ifBlank { provider.defaultModel }
                } else {
                    base.llmConfig.model
                }
                val reasoningEffort = if (json.has("reasoningEffort")) {
                    LlmReasoningEffort.parse(json.optString("reasoningEffort"))
                } else {
                    base.llmConfig.reasoningEffort
                }
                if (baseUrl.isBlank() || model.isBlank()) return@runCatching null
                Log.i(TAG, "Imported one-shot local agent LLM profile (provider=${provider.wireId}, model=$model, effort=${reasoningEffort.wireId})")
                val importedWithoutSecurity = base.copy(
                    llmConfig = base.llmConfig.copy(
                        provider = provider,
                        baseUrl = baseUrl,
                        apiKey = apiKey,
                        model = model,
                        reasoningEffort = reasoningEffort,
                        streamingEnabled = if (json.has("streamingEnabled")) json.optBoolean("streamingEnabled", true) else base.llmConfig.streamingEnabled,
                    ),
                    voiceEngineMode = if (json.has("voiceEngineMode")) VoiceEngineMode.parse(json.optString("voiceEngineMode")) else base.voiceEngineMode,
                    voiceApiBaseUrl = if (json.has("voiceApiBaseUrl")) json.optString("voiceApiBaseUrl", "").trim() else base.voiceApiBaseUrl,
                    voiceApiKey = if (json.has("voiceApiKey")) json.optString("voiceApiKey", "").trim() else base.voiceApiKey,
                    sttModel = if (json.has("sttModel")) json.optString("sttModel", "").trim().ifBlank { base.sttModel } else base.sttModel,
                    ttsModel = if (json.has("ttsModel")) json.optString("ttsModel", "").trim().ifBlank { base.ttsModel } else base.ttsModel,
                    ttsVoice = if (json.has("ttsVoice")) json.optString("ttsVoice", "").trim().ifBlank { base.ttsVoice } else base.ttsVoice,
                    ttsReplyEnabled = if (json.has("ttsReplyEnabled")) json.optBoolean("ttsReplyEnabled", true) else base.ttsReplyEnabled,
                    wakeWordEnabled = if (json.has("wakeWordEnabled")) json.optBoolean("wakeWordEnabled", true) else base.wakeWordEnabled,
                    wakeWords = if (json.has("wakeWords")) {
                        json.optString("wakeWords", "").trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS }
                    } else {
                        base.wakeWords
                    },
                    a2aAgentId = if (json.has("a2aAgentId")) json.optString("a2aAgentId", "").trim().ifBlank { base.a2aAgentId } else base.a2aAgentId,
                    a2aAgentName = if (json.has("a2aAgentName")) json.optString("a2aAgentName", "").trim().ifBlank { base.a2aAgentName } else base.a2aAgentName,
                    mcpServersSpec = if (json.has("mcpServersSpec")) json.optString("mcpServersSpec", "").trim() else base.mcpServersSpec,
                )
                val imported = applyAutoPairSecurityPrefs(
                    base = importedWithoutSecurity,
                    explicitA2aHostEnabled = if (json.has("a2aHostEnabled")) {
                        json.optBoolean("a2aHostEnabled", false)
                    } else {
                        null
                    },
                    explicitAllowRemoteControl = if (json.has("allowRemoteControl")) {
                        json.optBoolean("allowRemoteControl", false)
                    } else {
                        null
                    },
                )
                Triple(imported, file, file.lastModified())
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
