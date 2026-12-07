package com.example.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class InternetResearchHit(
    val title: String,
    val snippet: String,
    val url: String,
    val domain: String
)

data class InternetResearchResponse(
    val query: String,
    val results: List<InternetResearchHit>,
    val searchedAtMs: Long
)

/**
 * Explicit-request web research. Only the text the user submits to the assistant is searched;
 * no screen contents, accessibility data, raw browsing history, or background activity is sent.
 */
class InternetResearchService(
    private val httpGet: (String) -> String? = ::defaultHttpGet,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    suspend fun search(rawQuery: String, limit: Int = DEFAULT_LIMIT): InternetResearchResponse =
        withContext(Dispatchers.IO) {
            val query = normalizeQuery(rawQuery)
            require(query.isNotBlank()) { "Enter a topic or question to search." }
            val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
            val html = httpGet("$SEARCH_ENDPOINT?q=$encoded")
                ?: throw IllegalStateException("The search provider did not return a response.")
            InternetResearchResponse(
                query = query,
                results = parseDuckDuckGoHtml(html, limit),
                searchedAtMs = clock()
            )
        }

    fun formatResults(
        response: InternetResearchResponse,
        inspectedPages: List<InspectedResearchPage> = emptyList()
    ): String {
        if (response.results.isEmpty()) {
            return "The search request reached the provider, but I couldn't extract any usable results. The provider may have changed its page format or limited the request. I won't invent results."
        }
        return buildString {
            appendLine("Web research for: ${response.query}")
            appendLine("Search provider: DuckDuckGo · ${response.results.size} results")
            response.results.forEachIndexed { index, hit ->
                appendLine()
                appendLine("${index + 1}. ${hit.title}")
                if (hit.snippet.isNotBlank()) appendLine(hit.snippet)
                appendLine("Source: ${hit.domain}")
                appendLine("URL: ${hit.url}")
            }
            if (inspectedPages.isNotEmpty()) {
                appendLine()
                appendLine("Relevant extracted passages (verbatim excerpts):")
                inspectedPages.forEachIndexed { index, page ->
                    appendLine()
                    appendLine("[${index + 1}] ${page.title} — ${page.domain}")
                    val excerpts = selectRelevantSentences(response.query, page.extractedText)
                    if (excerpts.isEmpty()) appendLine(page.extractedText.take(600))
                    else excerpts.forEach { appendLine("“${it}”") }
                    appendLine("Source: ${page.url}")
                }
            } else {
                appendLine()
                append("Search-result excerpts only; no full pages could be inspected.")
                return@buildString
            }
            appendLine()
            append("The passages above are extracted source text, not generated quotations or verified commentary. Check the linked sources for full context.")
        }
    }

    private fun selectRelevantSentences(query: String, text: String): List<String> {
        val terms = TOKEN_REGEX.findAll(query.lowercase())
            .map { it.value }
            .filter { it.length > 2 && it !in STOP_WORDS }
            .toSet()
        if (terms.isEmpty()) return emptyList()
        return SENTENCE_SPLIT_REGEX.split(text)
            .map { it.trim() }
            .filter { it.length >= 45 }
            .map { sentence ->
                val tokens = TOKEN_REGEX.findAll(sentence.lowercase()).map { it.value }.toSet()
                sentence to terms.intersect(tokens).size
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(2)
            .map { it.first.take(MAX_EXCERPT_CHARS) }
    }

    companion object {
        const val DEFAULT_LIMIT = 5
        const val MAX_LIMIT = 8
        const val MAX_QUERY_CHARS = 240
        private const val MAX_RESPONSE_CHARS = 384_000
        private const val SEARCH_ENDPOINT = "https://html.duckduckgo.com/html/"
        private val RESULT_ANCHOR_REGEX = Regex(
            """(?is)<a\b[^>]*class=["'][^"']*result__a[^"']*["'][^>]*>.*?</a>"""
        )
        private val SNIPPET_REGEX = Regex(
            """(?is)<(?:a|div)[^>]*class=["'][^"']*result__snippet[^"']*["'][^>]*>(.*?)</(?:a|div)>"""
        )
        private val HREF_REGEX = Regex("""(?is)href=["']([^"']+)["']""")
        private val TAG_REGEX = Regex("""<[^>]+>""")
        private val SPACE_REGEX = Regex("""\s+""")
        private val ENTITY_REGEX = Regex("""&#(\d+);""")
        private val HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")
        private val TOKEN_REGEX = Regex("[a-z0-9]+")
        private val SENTENCE_SPLIT_REGEX = Regex("""(?<=[.!?])\s+|\n+""")
        private const val MAX_EXCERPT_CHARS = 600
        private val STOP_WORDS = setOf("the", "and", "for", "with", "from", "that", "this", "what", "when", "where", "which", "about", "into", "your", "you")

        fun normalizeQuery(raw: String): String {
            val trimmed = raw.trim()
                .replace(Regex("""(?i)^search the web for\s+"""), "")
                .replace(Regex("""(?i)^search online for\s+"""), "")
                .replace(Regex("""(?i)^look this up\s*[:,]?\s*"""), "")
                .trim()
            return trimmed.take(MAX_QUERY_CHARS)
        }

        /** Pure parser so markup changes can be regression-tested with saved fixtures. */
        fun parseDuckDuckGoHtml(html: String, limit: Int = DEFAULT_LIMIT): List<InternetResearchHit> {
            if (html.isBlank()) return emptyList()
            val boundedHtml = html.take(MAX_RESPONSE_CHARS)
            val anchors = RESULT_ANCHOR_REGEX.findAll(boundedHtml).toList()
            val snippets = SNIPPET_REGEX.findAll(boundedHtml).map {
                cleanHtml(it.groupValues[1]).take(MAX_SNIPPET_CHARS)
            }.toList()

            val seen = HashSet<String>()
            return anchors.mapIndexedNotNull { anchorIndex, match ->
                val anchor = match.value
                val rawHref = HREF_REGEX.find(anchor)?.groupValues?.getOrNull(1) ?: return@mapIndexedNotNull null
                val title = cleanHtml(anchor.substringAfter('>').substringBeforeLast("</a>"))
                    .take(MAX_TITLE_CHARS)
                val url = unwrapSearchUrl(rawHref) ?: return@mapIndexedNotNull null
                val uri = runCatching { URI(url) }.getOrNull() ?: return@mapIndexedNotNull null
                val host = uri.host?.lowercase()?.removePrefix("www.") ?: return@mapIndexedNotNull null
                if (title.isBlank() || !isPublicHttps(uri) || !seen.add(uri.normalize().toString())) {
                    return@mapIndexedNotNull null
                }
                val snippet = snippets.getOrNull(anchorIndex).orEmpty()
                InternetResearchHit(title, snippet, uri.normalize().toString(), host)
            }.take(limit.coerceIn(1, MAX_LIMIT))
        }

        private fun unwrapSearchUrl(rawHref: String): String? {
            val decoded = rawHref.replace("&amp;", "&")
            val absolute = when {
                decoded.startsWith("//") -> "https:$decoded"
                decoded.startsWith("/") -> "https://duckduckgo.com$decoded"
                else -> decoded
            }
            val candidate = runCatching { URI(absolute) }.getOrNull() ?: return null
            val host = candidate.host?.lowercase().orEmpty()
            if (host.contains("duckduckgo.com")) {
                val encodedTarget = candidate.rawQuery.orEmpty()
                    .split('&')
                    .firstOrNull { it.startsWith("uddg=") }
                    ?.substringAfter("uddg=")
                    ?: return null
                return runCatching {
                    URLDecoder.decode(encodedTarget, StandardCharsets.UTF_8.name())
                }.getOrNull()
            }
            return if (absolute.startsWith("https://")) absolute else null
        }

        private fun isPublicHttps(uri: URI): Boolean {
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
            val host = uri.host?.lowercase() ?: return false
            if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return false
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

        private fun cleanHtml(raw: String): String {
            var value = raw.replace(Regex("""(?i)<br\s*/?>"""), " ")
                .replace(TAG_REGEX, "")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
            value = ENTITY_REGEX.replace(value) { match ->
                val codePoint = match.groupValues[1].toIntOrNull()
                if (codePoint != null && codePoint in 32..0x10FFFF) String(Character.toChars(codePoint)) else match.value
            }
            value = HEX_ENTITY_REGEX.replace(value) { match ->
                val codePoint = match.groupValues[1].toIntOrNull(16)
                if (codePoint != null && codePoint in 32..0x10FFFF) String(Character.toChars(codePoint)) else match.value
            }
            return value.replace(SPACE_REGEX, " ").trim()
        }

        private fun defaultHttpGet(urlString: String): String? {
            var connection: HttpURLConnection? = null
            return try {
                connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5_000
                    readTimeout = 7_000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Smaranam/0.1")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.8")
                }
                if (connection.responseCode !in 200..299) return null
                BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8), 8 * 1024).use { reader ->
                    val output = StringBuilder(32 * 1024)
                    val buffer = CharArray(4_096)
                    var total = 0
                    while (total < MAX_RESPONSE_CHARS) {
                        val read = reader.read(buffer)
                        if (read <= 0) break
                        output.append(buffer, 0, read)
                        total += read
                    }
                    output.toString()
                }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { connection?.disconnect() }
            }
        }

        private const val MAX_TITLE_CHARS = 180
        private const val MAX_SNIPPET_CHARS = 480
    }
}
