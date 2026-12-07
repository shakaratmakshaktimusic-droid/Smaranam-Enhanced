package com.example.data.remote

import com.example.domain.DevotionalVerse
import com.example.domain.VedabaseVerseRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ultra-lightweight, zero-dependency online-first Vedabase.io verse fetcher.
 *
 * - Runs strictly on-demand on [Dispatchers.IO] when the Home screen opens (once/day)
 *   or when the user taps "Another verse". Zero background services, zero polling.
 * - Uses Android's built-in [HttpURLConnection] with a 5-second timeout and 256 KB read cap.
 * - Returns `null` cleanly whenever offline, rate-limited, or HTML structure is incomplete so
 *   the caller seamlessly falls back to cached Vedabase verses or the verified offline catalog.
 */
class VedabaseVerseService(
    private val httpGet: (String) -> String? = ::defaultHttpGet
) {

    suspend fun fetchLiveVerse(ref: VedabaseVerseRef): DevotionalVerse? = withContext(Dispatchers.IO) {
        val html = runCatching { httpGet(ref.vedabaseUrl) }.getOrNull() ?: return@withContext null
        parseVedabaseVerseHtml(html, ref)
    }

    companion object {
        // Real vedabase.io class markers for IAST Sanskrit verse text & Srila Prabhupada translation
        private val VERSE_TEXT_REGEX = Regex(
            pattern = """class="[^"]*(?:av-verse_text|r-verse-text)[^"]*"[^>]*>(.*?)</div>""",
            options = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        private val TRANSLATION_BLOCK_REGEX = Regex(
            pattern = """class="[^"]*(?:av-translation|r-translation)[^"]*"[^>]*>(.*?)</div>""",
            options = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        private val META_DESC_REGEX = Regex(
            pattern = """<meta\s+name="description"\s+content="([^"]+)"""",
            options = setOf(RegexOption.IGNORE_CASE)
        )
        private val BR_TAG_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
        private val BLOCK_END_REGEX = Regex("""</(?:p|div|li|h[1-6])>""", RegexOption.IGNORE_CASE)
        private val ANY_TAG_REGEX = Regex("""<[^>]+>""")
        private val MULTI_SPACES_REGEX = Regex("""[ \t]+""")
        private val MULTI_NEWLINES_REGEX = Regex("""\n{3,}""")
        private val NUMERIC_ENTITY_REGEX = Regex("""&#(\d+);""")
        private val HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")

        /**
         * Pure, unit-testable HTML extractor for canonical `vedabase.io` verse pages.
         * Extracts the IAST Sanskrit shloka and Srila Prabhupada's English translation.
         * Returns `null` if either the translation is missing/too short or HTML is malformed.
         */
        fun parseVedabaseVerseHtml(html: String, ref: VedabaseVerseRef): DevotionalVerse? {
            if (html.isBlank()) return null

            val rawVerseBlock = VERSE_TEXT_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
            val cleanedSanskrit = cleanHtmlFragment(rawVerseBlock, preserveLineBreaks = true)
                .removePrefix("Verse text")
                .removePrefix("Text")
                .trim()
                .take(420)

            val rawTranslationBlock = TRANSLATION_BLOCK_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
            var cleanedTranslation = cleanHtmlFragment(rawTranslationBlock, preserveLineBreaks = false)
                .replace(Regex("""^Translation\s*[:\-]?\s*""", RegexOption.IGNORE_CASE), "")
                .trim()

            // Fallback to Vedabase's clean <meta name="description"> if block markup shifts
            if (cleanedTranslation.length < 24) {
                val meta = META_DESC_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
                val decodedMeta = decodeHtmlEntities(meta).trim()
                if (decodedMeta.length >= 24 && !decodedMeta.contains("Vedabase", ignoreCase = true)) {
                    cleanedTranslation = decodedMeta
                }
            }

            if (cleanedTranslation.length < 20) return null
            if (cleanedTranslation.length > 700) {
                cleanedTranslation = cleanedTranslation.take(697).trimEnd() + "…"
            }

            return DevotionalVerse(
                id = ref.id,
                citation = ref.citation,
                vedabaseUrl = ref.vedabaseUrl,
                pillar = ref.pillar,
                sanskritIast = cleanedSanskrit,
                englishTranslation = cleanedTranslation,
                fromLiveVedabase = true
            )
        }

        private fun cleanHtmlFragment(raw: String, preserveLineBreaks: Boolean): String {
            if (raw.isBlank()) return ""
            val withBreaks = if (preserveLineBreaks) {
                raw.replace(BR_TAG_REGEX, "\n")
                    .replace(BLOCK_END_REGEX, "\n")
            } else {
                raw.replace(BR_TAG_REGEX, " ")
                    .replace(BLOCK_END_REGEX, " ")
            }
            val stripped = withBreaks.replace(ANY_TAG_REGEX, "")
            val decoded = decodeHtmlEntities(stripped)
            return if (preserveLineBreaks) {
                decoded.lines()
                    .map { it.replace(MULTI_SPACES_REGEX, " ").trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n")
                    .replace(MULTI_NEWLINES_REGEX, "\n\n")
            } else {
                decoded.replace('\n', ' ')
                    .replace(MULTI_SPACES_REGEX, " ")
                    .trim()
            }
        }

        private fun decodeHtmlEntities(input: String): String {
            var out = input
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replace("&mdash;", "—")
                .replace("&ndash;", "–")
                .replace("&lsquo;", "‘")
                .replace("&rsquo;", "’")
                .replace("&ldquo;", "“")
                .replace("&rdquo;", "”")
            out = NUMERIC_ENTITY_REGEX.replace(out) { m ->
                val cp = m.groupValues[1].toIntOrNull()
                if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
            }
            out = HEX_ENTITY_REGEX.replace(out) { m ->
                val cp = m.groupValues[1].toIntOrNull(16)
                if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
            }
            return out
        }

        private fun defaultHttpGet(urlStr: String): String? {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                    )
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                }
                if (conn.responseCode !in 200..299) return null
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8), 8 * 1024).use { reader ->
                    val sb = StringBuilder(32 * 1024)
                    val buf = CharArray(4096)
                    var total = 0
                    while (total < 256_000) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        sb.append(buf, 0, n)
                        total += n
                    }
                    sb.toString()
                }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }
}
