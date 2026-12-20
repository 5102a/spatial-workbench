package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentcore.security.SensitiveRedactor
import java.util.Locale

data class MediaFailureCopy(
    val summaryZh: String,
    val summaryEn: String,
    val recoveryZh: String,
    val recoveryEn: String,
) {
    fun summary(isZh: Boolean): String = if (isZh) summaryZh else summaryEn

    fun recovery(isZh: Boolean): String = if (isZh) recoveryZh else recoveryEn
}

object MediaFailureMessages {
    fun forError(error: LocalMediaSelectionError): MediaFailureCopy = when (error) {
        LocalMediaSelectionError.PERMISSION_DENIED -> MediaFailureCopy(
            summaryZh = "未获得本地视频读取授权，未读取任何内容。",
            summaryEn = "Local video read permission denied; no content was read.",
            recoveryZh = "请重新选择文件并允许读取，或关闭提示。",
            recoveryEn = "Reselect the file and grant access, or dismiss this notice.",
        )
        LocalMediaSelectionError.URI_UNREADABLE -> MediaFailureCopy(
            summaryZh = "无法读取所选本地视频，请重试或关闭提示。",
            summaryEn = "Selected local video is unreadable; retry or dismiss.",
            recoveryZh = "请确认文件仍存在且可读后重试，或选择其他视频。",
            recoveryEn = "Confirm the file still exists and is readable, then retry or pick another video.",
        )
        LocalMediaSelectionError.UNSUPPORTED_FORMAT -> MediaFailureCopy(
            summaryZh = "不支持该文件格式，请选择视频文件。",
            summaryEn = "Unsupported file format; choose a video file.",
            recoveryZh = "请选择受支持的视频格式（如 MP4、MKV 或 WebM）。",
            recoveryEn = "Choose a supported video format such as MP4, MKV, or WebM.",
        )
        LocalMediaSelectionError.INVALID_URI -> MediaFailureCopy(
            summaryZh = "无效的媒体地址，未读取任何内容。",
            summaryEn = "Invalid media URI; nothing was loaded.",
            recoveryZh = "请检查地址；仅支持 http/https/rtsp/rtsps 或已授权的本地文件。",
            recoveryEn = "Check the address; only http/https/rtsp/rtsps or an authorized local file is allowed.",
        )
        LocalMediaSelectionError.PICKER_UNAVAILABLE -> MediaFailureCopy(
            summaryZh = "当前界面无法打开系统选片器，请重试。",
            summaryEn = "System media picker is unavailable in this host; retry.",
            recoveryZh = "请在支持系统选片器的界面重试。",
            recoveryEn = "Retry from a host that can launch the system media picker.",
        )
        LocalMediaSelectionError.NETWORK_UNREACHABLE -> MediaFailureCopy(
            summaryZh = "无法连接媒体服务器。",
            summaryEn = "Media server is unreachable.",
            recoveryZh = "请检查网络连接和地址后重试，或关闭提示。",
            recoveryEn = "Check the network connection and address, then retry or dismiss.",
        )
        LocalMediaSelectionError.HTTP_ERROR -> MediaFailureCopy(
            summaryZh = "媒体服务器返回了错误响应。",
            summaryEn = "The media server returned an error response.",
            recoveryZh = "请确认地址仍然有效或稍后重试，或关闭提示。",
            recoveryEn = "Confirm the address is still valid or retry later, or dismiss.",
        )
        LocalMediaSelectionError.TIMEOUT -> MediaFailureCopy(
            summaryZh = "加载媒体超时。",
            summaryEn = "Loading the media timed out.",
            recoveryZh = "请检查网络或文件状态后重试，或关闭提示。",
            recoveryEn = "Check the network or file state, then retry or dismiss.",
        )
        LocalMediaSelectionError.EMPTY_SOURCE -> MediaFailureCopy(
            summaryZh = "媒体来源为空。",
            summaryEn = "The media source is empty.",
            recoveryZh = "请选择本地视频或输入有效的网络地址。",
            recoveryEn = "Choose a local video or enter a valid network address.",
        )
        LocalMediaSelectionError.UNKNOWN -> MediaFailureCopy(
            summaryZh = "播放失败，原因未知。",
            summaryEn = "Playback failed for an unknown reason.",
            recoveryZh = "请重试，或选择其他本地视频或网络地址。",
            recoveryEn = "Retry, or choose another local video or network address.",
        )
    }
}

data class MediaFailureDiagnostic(
    val error: LocalMediaSelectionError,
    val safeDetail: String,
)

object MediaFailureClassifier {
    private val HTTP_STATUS = Regex(
        "(?i)(?:\\bhttp(?:/\\d(?:\\.\\d)?)?\\s+(?:(?:status|error|response)\\s+)?|" +
            "\\bstatus(?:\\s+code)?\\s*[:=]?\\s*|" +
            "\\bresponse\\s+code\\s*[:=]?\\s*|" +
            "\\bcode\\s*[:=]?\\s*)([1-5]\\d\\d)\\b",
    )

    private val TIMEOUT_MARKERS = listOf(
        "timeout", "timed out", "timed_out", "etimedout", "deadline exceeded",
    )
    private val PERMISSION_MARKERS = listOf(
        "permission", "denied", "unauthor", "securityexception", "eacces", "eperm", "not authorized",
    )
    private val UNSUPPORTED_MARKERS = listOf(
        "unsupported", "malformed", "no decoder", "decoder", "codec", "not a valid",
        "unrecognized format", "invalid format",
    )
    private val UNREADABLE_MARKERS = listOf(
        "unreadable", "not found", "filenotfound", "cannot open", "can't open", "failed to open",
        "no descriptor", "enoent", "eio", "ioexception", "i/o", "cannot read", "read failed",
    )
    private val NETWORK_MARKERS = listOf(
        "unreachable", "unknownhost", "unknown host", "no route", "connect", "connection",
        "econnrefused", "econnreset", "enetunreach", "ehostunreach", "dns", "network",
        "offline", "socket", "broken pipe",
    )

    fun classify(source: MediaSource, rawDetail: String?): LocalMediaSelectionError {
        val detail = rawDetail.orEmpty().lowercase(Locale.ROOT)
        return when (source) {
            MediaSource.BuiltInDemo -> classifyDetail(detail, localSource = false)
            is MediaSource.LocalDocument -> when {
                source.uri.isBlank() -> LocalMediaSelectionError.EMPTY_SOURCE
                !LocalMediaValidation.isContentUri(source.uri) -> LocalMediaSelectionError.INVALID_URI
                else -> classifyDetail(detail, localSource = true)
            }
            is MediaSource.NetworkUrl -> {
                val url = source.url.trim()
                when {
                    url.isEmpty() -> LocalMediaSelectionError.EMPTY_SOURCE
                    !LocalMediaValidation.isAllowedNetworkUrl(url) -> LocalMediaSelectionError.INVALID_URI
                    else -> classifyDetail(detail, localSource = false)
                }
            }
        }
    }

    fun describe(source: MediaSource, rawDetail: String?): MediaFailureDiagnostic {
        val error = classify(source, rawDetail)
        val redacted = MediaDiagnosticRedactor.redactDiagnostic(rawDetail)
        val safeDetail = redacted.ifBlank { MediaFailureMessages.forError(error).summaryEn }
        return MediaFailureDiagnostic(error = error, safeDetail = safeDetail)
    }

    private fun classifyDetail(detail: String, localSource: Boolean): LocalMediaSelectionError {
        if (detail.isBlank()) return LocalMediaSelectionError.UNKNOWN
        if (!localSource) {
            val status = HTTP_STATUS.find(detail)?.groupValues?.get(1)?.toIntOrNull()
            if (status != null && status in 400..599) return LocalMediaSelectionError.HTTP_ERROR
        }
        if (containsAny(detail, TIMEOUT_MARKERS) || hasCode(detail, "-110")) {
            return LocalMediaSelectionError.TIMEOUT
        }
        if (localSource && containsAny(detail, PERMISSION_MARKERS)) {
            return LocalMediaSelectionError.PERMISSION_DENIED
        }
        if (containsAny(detail, UNSUPPORTED_MARKERS) || hasCode(detail, "-1007") || hasCode(detail, "-1010")) {
            return LocalMediaSelectionError.UNSUPPORTED_FORMAT
        }
        if (localSource) {
            if (containsAny(detail, UNREADABLE_MARKERS) || hasCode(detail, "-1004")) {
                return LocalMediaSelectionError.URI_UNREADABLE
            }
        } else if (containsAny(detail, NETWORK_MARKERS) || hasCode(detail, "-1004")) {
            return LocalMediaSelectionError.NETWORK_UNREACHABLE
        }
        return LocalMediaSelectionError.UNKNOWN
    }

    private fun containsAny(detail: String, markers: List<String>): Boolean =
        markers.any { detail.contains(it) }

    private fun hasCode(detail: String, code: String): Boolean =
        Regex("(?<![0-9])${Regex.escape(code)}(?![0-9])").containsMatchIn(detail)
}

/**
 * Media-specific diagnostic redaction. Reuses the shared [SensitiveRedactor] for credentials,
 * inline secrets and sensitive query parameters, and additionally removes URL userinfo, local
 * `file://`/`content://` URIs and private absolute paths. Any failure or residual leak fails
 * closed to [REDACTION_FAILED] rather than surfacing raw diagnostics.
 */
object MediaDiagnosticRedactor {
    const val REDACTION_FAILED: String = "Playback diagnostic withheld (redaction failed)"
    const val MAX_DETAIL_CHARS: Int = 200

    private val PATH_SEGMENT = """[^\s"'<>\\/]+"""
    private val FINAL_PATH_SEGMENT =
        """$PATH_SEGMENT(?: [^\s"'<>\\/]*\.[A-Za-z0-9]{1,16})?"""
    private val PATH_TAIL = """(?:$PATH_SEGMENT(?: $PATH_SEGMENT)*[\\/])*$FINAL_PATH_SEGMENT"""

    // `file:/` (single slash) is accepted alongside standard `scheme://` URIs.
    private val SCHEME_URI = Regex(
        """(?i)\b(?:https?|rtsp|rtsps|content)://[^\s"'<>]+|\bfile:/{1,2}[^\s"'<>]+""",
    )
    private val USERINFO = Regex("""(?i)\b([a-z][a-z0-9+.-]*://)([^/\s@]+)@""")
    private val WINDOWS_PATH = Regex("""(?i)\b[a-z]:[\\/]$PATH_TAIL""")
    private val UNC_PATH = Regex("""(?i)\\\\$PATH_SEGMENT\\$PATH_TAIL""")
    private val POSIX_PATH = Regex("""(?<![\w/])/$PATH_TAIL""")

    private val RESIDUAL_USERINFO = Regex("""(?i)\b[a-z][a-z0-9+.-]*://(?!\[REDACTED\]@)[^/\s@]+@""")
    private val RESIDUAL_LOCAL_URI = Regex("""(?i)\b(?:file|content):/+""")
    private val RESIDUAL_WINDOWS_PATH = Regex("""(?i)\b[a-z]:[\\/]""")
    private val RESIDUAL_UNC_PATH = Regex("""(?i)\\\\[^\s\\"'<>]+\\""")
    private val RESIDUAL_POSIX_PATH = Regex(
        """(?i)(?<![\w/])/(?:data|storage|sdcard|mnt|home|Users|var|tmp|system|private|root)/""",
    )
    private val RESIDUAL_QUERY_SECRET = Regex(
        "(?i)[?&](?:token|access_token|refresh_token|auth_token|authorization|auth|key|api_key|" +
            "api-key|apikey|sig|signature|secret|password|passwd|session|sessionid|session_id|" +
            "cookie|nonce|id_token|bearer_token|jwt)=([^&#\\s\\[]+)",
    )
    private val RESIDUAL_INLINE_SECRET = Regex(
        "(?i)\\b(?:password|passwd|secret|api_key|api-key|apikey|access_token|refresh_token|" +
            "auth_token|authorization|token|bearer|cookie|sig|signature)=((?!\\[REDACTED\\])[^\\s&]+)",
    )
    private val RESIDUAL_AUTH_HEADER = Regex(
        "(?i)\\bBearer\\s+(?!\\[REDACTED\\])[A-Za-z0-9._~+/=-]{8,}",
    )
    private val RESIDUAL_KNOWN_TOKEN = Regex(
        "sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|AKIA[0-9A-Z]{16}|" +
            "eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}",
    )

    fun redactDiagnostic(raw: String?, maxChars: Int = MAX_DETAIL_CHARS): String =
        redactWith(raw, maxChars) { text, limit -> SensitiveRedactor.redactText(text, limit) }

    internal fun redactWith(
        raw: String?,
        maxChars: Int,
        textRedactor: (String, Int) -> String,
    ): String {
        val original = raw?.trim().orEmpty()
        if (original.isEmpty()) return ""
        if (maxChars <= 0) return REDACTION_FAILED
        return try {
            var out = SensitiveRedactor.stripControlChars(original)
            out = SCHEME_URI.replace(out) { match ->
                val uri = match.value
                val withoutUserInfo = USERINFO.replace(uri) { userInfo ->
                    "${userInfo.groupValues[1]}[REDACTED]@"
                }
                val lower = withoutUserInfo.lowercase(Locale.ROOT)
                if (lower.startsWith("file:") || lower.startsWith("content:")) {
                    "[LOCAL_URI]"
                } else {
                    SensitiveRedactor.redactUrl(withoutUserInfo)
                }
            }
            out = USERINFO.replace(out) { match -> "${match.groupValues[1]}[REDACTED]@" }
            out = WINDOWS_PATH.replace(out, "[LOCAL_PATH]")
            out = UNC_PATH.replace(out, "[LOCAL_PATH]")
            out = POSIX_PATH.replace(out, "[LOCAL_PATH]")
            out = textRedactor(out, maxChars)
            if (out.isBlank() || containsResidualLeak(out)) REDACTION_FAILED else out
        } catch (_: Throwable) {
            REDACTION_FAILED
        }
    }

    private fun containsResidualLeak(text: String): Boolean =
        RESIDUAL_USERINFO.containsMatchIn(text) ||
            RESIDUAL_LOCAL_URI.containsMatchIn(text) ||
            RESIDUAL_WINDOWS_PATH.containsMatchIn(text) ||
            RESIDUAL_UNC_PATH.containsMatchIn(text) ||
            RESIDUAL_POSIX_PATH.containsMatchIn(text) ||
            RESIDUAL_QUERY_SECRET.containsMatchIn(text) ||
            RESIDUAL_INLINE_SECRET.containsMatchIn(text) ||
            RESIDUAL_AUTH_HEADER.containsMatchIn(text) ||
            RESIDUAL_KNOWN_TOKEN.containsMatchIn(text)
}
