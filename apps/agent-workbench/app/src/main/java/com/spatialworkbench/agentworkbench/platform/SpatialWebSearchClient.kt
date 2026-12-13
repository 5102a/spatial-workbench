package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.acp.AcpWebFetchResult
import com.spatialworkbench.acp.AcpWebSearchItem
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure JDK live Web Search & safe public Web Fetch client for 星澜 (Nova) with zero third-party
 * dependencies. Queries clean, CAPTCHA-free Bing RSS (`cn.bing.com` / `www.bing.com`) with
 * DuckDuckGo Instant Answer fallback, plus SSRF-safe HTTPS page text extraction.
 */
object SpatialWebSearchClient {
    private val ITEM_REGEX = Regex("<item>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE)
    private val TITLE_REGEX = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val SCRIPT_STYLE_REGEX = Regex("<(script|style|noscript|svg)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)
    private val TAG_CLEAN_REGEX = Regex("<[^>]+>")

    fun search(query: String, maxResults: Int = 5, lang: String = "zh-CN"): List<AcpWebSearchItem> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val limit = maxResults.coerceIn(1, 8)
        val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name())

        val endpoints = if (lang.startsWith("zh", ignoreCase = true)) {
            listOf(
                "https://cn.bing.com/search?format=rss&q=$encoded" to "bing-cn",
                "https://www.bing.com/search?format=rss&q=$encoded" to "bing",
            )
        } else {
            listOf(
                "https://www.bing.com/search?format=rss&q=$encoded" to "bing",
                "https://cn.bing.com/search?format=rss&q=$encoded" to "bing-cn",
            )
        }

        for ((url, source) in endpoints) {
            val xml = fetchText(url)
            if (xml != null) {
                val parsed = parseBingRssXml(xml, limit, source)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        val ddgRaw = fetchText("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
        if (ddgRaw != null) {
            return parseDuckDuckGoJson(ddgRaw, limit)
        }
        return emptyList()
    }

    /**
     * Safely fetch readable text from a public HTTPS URL. Blocks non-HTTPS schemes and private,
     * loopback, link-local, or ULA addresses to prevent SSRF inside the local network.
     */
    fun fetchPublicUrl(url: String, maxChars: Int = 5_000): AcpWebFetchResult {
        val cleanUrl = url.trim()
        val uri = runCatching { URI.create(cleanUrl) }.getOrNull()
            ?: return AcpWebFetchResult(ok = false, url = cleanUrl, error = "INVALID_URL")
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return AcpWebFetchResult(ok = false, url = cleanUrl, error = "ONLY_HTTPS_ALLOWED")
        }
        val host = uri.host?.trim()?.lowercase().orEmpty()
        if (host.isEmpty() || isPrivateOrBlockedHost(host)) {
            return AcpWebFetchResult(ok = false, url = cleanUrl, error = "BLOCKED_PRIVATE_HOST")
        }
        return runCatching {
            val resolved = InetAddress.getAllByName(host)
            if (resolved.isEmpty() || resolved.any { isPrivateOrBlockedAddress(it) }) {
                return AcpWebFetchResult(ok = false, url = cleanUrl, error = "BLOCKED_PRIVATE_IP")
            }
            val conn = uri.toURL().openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15; PicoSpacePro) SpatialWorkbench/1.0")
            conn.setRequestProperty("Accept", "text/html, text/plain, application/json;q=0.9")
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return AcpWebFetchResult(ok = false, url = cleanUrl, error = "HTTP_$code")
                }
                val raw = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                    val buf = CharArray(8192)
                    val sb = StringBuilder()
                    while (sb.length < 180_000) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        sb.append(buf, 0, n)
                    }
                    sb.toString()
                }
                val title = TITLE_REGEX.find(raw)?.groupValues?.getOrNull(1)
                    ?.let { decodeXmlEntities(TAG_CLEAN_REGEX.replace(it, " ")).replace(Regex("\\s+"), " ").trim() }
                    .orEmpty()
                val stripped = SCRIPT_STYLE_REGEX.replace(raw, " ")
                val plain = decodeXmlEntities(TAG_CLEAN_REGEX.replace(stripped, " "))
                    .replace(Regex("\\s+"), " ")
                    .trim()
                AcpWebFetchResult(
                    ok = true,
                    url = cleanUrl,
                    title = title,
                    content = plain.take(maxChars.coerceIn(500, 10_000)),
                )
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            AcpWebFetchResult(ok = false, url = cleanUrl, error = err.message ?: err.javaClass.simpleName)
        }
    }

    internal fun isPrivateOrBlockedHost(host: String): Boolean {
        val h = host.trim().lowercase().trim('[', ']')
        return h == "localhost" ||
            h.endsWith(".local") ||
            h.endsWith(".internal") ||
            h == "127.0.0.1" ||
            h == "::1" ||
            h.startsWith("0.") ||
            h.startsWith("10.") ||
            h.startsWith("192.168.") ||
            h.startsWith("169.254.") ||
            Regex("^100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.").containsMatchIn(h) ||
            Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(h) ||
            Regex("^198\\.1[89]\\.").containsMatchIn(h)
    }

    internal fun isPrivateOrBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (bytes.size == 4) {
            return isBlockedIpv4Bytes(bytes, 0)
        }
        if (bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            if ((first and 0xFE) == 0xFC) return true // IPv6 ULA fc00::/7
            // IPv4-mapped IPv6 (::ffff:0:0/96)
            val isIpv4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
                (bytes[10].toInt() and 0xFF) == 0xFF &&
                (bytes[11].toInt() and 0xFF) == 0xFF
            if (isIpv4Mapped && isBlockedIpv4Bytes(bytes, 12)) return true
        }
        return false
    }

    private fun isBlockedIpv4Bytes(bytes: ByteArray, offset: Int): Boolean {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        return b0 == 0 || // 0.0.0.0/8
            b0 == 10 || // 10.0.0.0/8
            (b0 == 100 && b1 in 64..127) || // 100.64.0.0/10 (CGNAT)
            b0 == 127 || // 127.0.0.0/8
            (b0 == 169 && b1 == 254) || // 169.254.0.0/16
            (b0 == 172 && b1 in 16..31) || // 172.16.0.0/12
            (b0 == 192 && b1 == 168) || // 192.168.0.0/16
            (b0 == 198 && b1 in 18..19) || // 198.18.0.0/15 (benchmarking)
            b0 >= 224 // multicast + 240.0.0.0/4 reserved
    }

    internal fun parseBingRssXml(xml: String, limit: Int, source: String = "bing"): List<AcpWebSearchItem> {
        val results = ArrayList<AcpWebSearchItem>(limit)
        for (match in ITEM_REGEX.findAll(xml)) {
            if (results.size >= limit) break
            val block = match.groupValues[1]
            val title = extractXmlTag(block, "title")
            val link = extractXmlTag(block, "link")
            val desc = extractXmlTag(block, "description")
            if (title.isNotBlank() && link.isNotBlank()) {
                results += AcpWebSearchItem(
                    title = title,
                    url = link,
                    snippet = desc.ifBlank { title },
                    source = source,
                )
            }
        }
        return results
    }

    internal fun parseDuckDuckGoJson(rawJson: String, limit: Int): List<AcpWebSearchItem> {
        val root = runCatching { MiniJson.parseObject(rawJson) }.getOrNull() ?: return emptyList()
        val out = ArrayList<AcpWebSearchItem>(limit)
        val absText = root.str("AbstractText").orEmpty().trim()
        val absUrl = root.str("AbstractURL").orEmpty().trim()
        val heading = root.str("Heading").orEmpty().trim()
        if (absText.isNotBlank()) {
            out += AcpWebSearchItem(
                title = heading.ifBlank { "DuckDuckGo Instant Answer" },
                url = absUrl,
                snippet = absText,
                source = "duckduckgo",
            )
        }
        root.arr("RelatedTopics")?.items.orEmpty().forEach { item ->
            if (out.size >= limit) return@forEach
            val obj = item as? JsonObject ?: return@forEach
            val text = obj.str("Text").orEmpty().trim()
            val url = obj.str("FirstURL").orEmpty().trim()
            if (text.isNotBlank() && url.isNotBlank()) {
                out += AcpWebSearchItem(
                    title = text.substringBefore(" - ").take(80),
                    url = url,
                    snippet = text,
                    source = "duckduckgo",
                )
            }
        }
        return out
    }

    private fun extractXmlTag(block: String, tag: String): String {
        val regex = Regex("<$tag[^>]*>([\\s\\S]*?)</$tag>", RegexOption.IGNORE_CASE)
        val raw = regex.find(block)?.groupValues?.getOrNull(1).orEmpty()
        val noCdata = raw.replace("<![CDATA[", "").replace("]]>", "")
        val decoded = decodeXmlEntities(noCdata)
        val noTags = TAG_CLEAN_REGEX.replace(decoded, " ")
        return noTags.replace(Regex("\\s+"), " ").trim()
    }

    private fun decodeXmlEntities(text: String): String =
        text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")

    private fun fetchText(url: String): String? =
        runCatching {
            val uri = URI.create(url)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            val conn = uri.toURL().openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", "SpatialWorkbench/1.0 (PicoSpacePro)")
            conn.setRequestProperty("Accept", "application/rss+xml, application/xml, application/json, text/xml")
            try {
                if (conn.responseCode !in 200..299) return null
                conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
}
