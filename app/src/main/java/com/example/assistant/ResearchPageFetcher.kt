package com.example.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

data class ResearchPagePayload(val finalUrl: String, val html: String)

data class InspectedResearchPage(
    val title: String,
    val url: String,
    val domain: String,
    val extractedText: String
)

/**
 * Fetches a small number of public pages only after an explicit research request.
 * It follows at most two HTTPS redirects, bounds response size, and extracts readable text only.
 */
class ResearchPageFetcher(
    private val pageLoader: (String) -> ResearchPagePayload? = ::defaultLoad
) {
    suspend fun inspect(
        results: List<InternetResearchHit>,
        maxPages: Int = DEFAULT_PAGE_LIMIT
    ): List<InspectedResearchPage> = withContext(Dispatchers.IO) {
        results.take(maxPages.coerceIn(1, MAX_PAGE_LIMIT)).mapNotNull { hit ->
            if (!ResearchUrlSafety.isPublicHttps(hit.url)) return@mapNotNull null
            val payload = runCatching { pageLoader(hit.url) }.getOrNull() ?: return@mapNotNull null
            if (!ResearchUrlSafety.isPublicHttps(payload.finalUrl)) return@mapNotNull null
            val text = extractReadableText(payload.html)
            if (text.length < MIN_EXTRACTED_CHARS) return@mapNotNull null
            val title = extractTitle(payload.html).ifBlank { hit.title }
            val uri = runCatching { URI(payload.finalUrl) }.getOrNull() ?: return@mapNotNull null
            InspectedResearchPage(
                title = title.take(MAX_TITLE_CHARS),
                url = uri.normalize().toString(),
                domain = uri.host.orEmpty().lowercase().removePrefix("www."),
                extractedText = text.take(MAX_EXTRACTED_CHARS)
            )
        }
    }

    companion object {
        const val DEFAULT_PAGE_LIMIT = 3
        const val MAX_PAGE_LIMIT = 4
        private const val MAX_HTML_CHARS = 512_000
        private const val MAX_EXTRACTED_CHARS = 6_000
        private const val MIN_EXTRACTED_CHARS = 80
        private const val MAX_TITLE_CHARS = 180
        private val TITLE_REGEX = Regex("""(?is)<title[^>]*>(.*?)</title>""")
        private val REMOVE_BLOCKS_REGEX = Regex(
            """(?is)<(script|style|noscript|svg|nav|footer|header|aside|form)[^>]*>.*?</\1>"""
        )
        private val BREAK_REGEX = Regex("""(?i)<br\s*/?>|</(?:p|div|li|h[1-6]|section|article)>""")
        private val TAG_REGEX = Regex("""<[^>]+>""")
        private val SPACE_REGEX = Regex("""[ \t]+""")
        private val MANY_LINES_REGEX = Regex("""\n{3,}""")
        private val NUMERIC_ENTITY_REGEX = Regex("""&#(\d+);""")
        private val HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")

        fun extractReadableText(html: String): String {
            if (html.isBlank()) return ""
            val bounded = html.take(MAX_HTML_CHARS)
                .replace(Regex("""(?is)<!--.*?-->"""), "")
                .replace(REMOVE_BLOCKS_REGEX, " ")
                .replace(BREAK_REGEX, "\n")
                .replace(TAG_REGEX, " ")
                .let(::decodeEntities)
            return bounded.lines()
                .map { it.replace(SPACE_REGEX, " ").trim() }
                .filter { it.length >= 18 }
                .joinToString("\n")
                .replace(MANY_LINES_REGEX, "\n\n")
                .take(MAX_EXTRACTED_CHARS)
        }

        fun extractTitle(html: String): String {
            val raw = TITLE_REGEX.find(html.take(MAX_HTML_CHARS))?.groupValues?.getOrNull(1).orEmpty()
            return decodeEntities(raw.replace(TAG_REGEX, " ")).replace(SPACE_REGEX, " ").trim()
        }

        private fun decodeEntities(input: String): String {
            var value = input.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
            value = NUMERIC_ENTITY_REGEX.replace(value) { match ->
                val cp = match.groupValues[1].toIntOrNull()
                if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else match.value
            }
            return HEX_ENTITY_REGEX.replace(value) { match ->
                val cp = match.groupValues[1].toIntOrNull(16)
                if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else match.value
            }
        }

        private fun defaultLoad(initialUrl: String): ResearchPagePayload? {
            var currentUrl = initialUrl
            repeat(3) { redirectIndex ->
                if (!ResearchUrlSafety.isPublicHttps(currentUrl)) return null
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5_000
                        readTimeout = 7_000
                        instanceFollowRedirects = false
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Smaranam/0.1")
                        setRequestProperty("Accept", "text/html,application/xhtml+xml")
                        setRequestProperty("Accept-Language", "en-US,en;q=0.8")
                    }
                    val status = connection.responseCode
                    if (status in 300..399) {
                        if (redirectIndex >= 2) return null
                        val location = connection.getHeaderField("Location") ?: return null
                        val next = URI(currentUrl).resolve(location).toString()
                        if (!ResearchUrlSafety.isPublicHttps(next)) return null
                        currentUrl = next
                    } else {
                        if (status !in 200..299) return null
                        val contentType = connection.contentType.orEmpty().lowercase()
                        if (!contentType.contains("text/html") &&
                            !contentType.contains("application/xhtml+xml")
                        ) return null
                        val body = BufferedReader(
                            InputStreamReader(connection.inputStream, Charsets.UTF_8),
                            8 * 1024
                        ).use { reader ->
                            val output = StringBuilder(32 * 1024)
                            val buffer = CharArray(4_096)
                            var total = 0
                            while (total < MAX_HTML_CHARS) {
                                val count = reader.read(buffer)
                                if (count <= 0) break
                                output.append(buffer, 0, count)
                                total += count
                            }
                            output.toString()
                        }
                        return ResearchPagePayload(currentUrl, body)
                    }
                } catch (_: Exception) {
                    return null
                } finally {
                    runCatching { connection?.disconnect() }
                }
            }
            return null
        }
    }
}

internal object ResearchUrlSafety {
    fun isPublicHttps(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
        val host = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return false
        if (host == "::1" || host == "::" || host.startsWith("fc") ||
            host.startsWith("fd") || host.startsWith("fe80:")
        ) return false
        val ipv4 = host.split('.').mapNotNull { it.toIntOrNull() }
        if (ipv4.size == 4 && ipv4.all { it in 0..255 }) {
            val a = ipv4[0]
            val b = ipv4[1]
            if (a == 10 || a == 127 || a == 0 || (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) || (a == 192 && b == 168)
            ) return false
        }
        return true
    }
}
