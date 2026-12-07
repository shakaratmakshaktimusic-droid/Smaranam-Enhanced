package com.example.assistant

import com.example.domain.DevotionalVerse
import com.example.domain.KrishnaSmaranamCatalog
import com.example.domain.ScriptureFilter
import java.text.Normalizer

/** Deterministic offline retrieval over pre-verified scripture passages. */
class ScriptureKnowledgeEngine(
    private val catalog: List<DevotionalVerse> = KrishnaSmaranamCatalog.VERIFIED_OFFLINE_VERSES
) {
    data class Match(val verse: DevotionalVerse, val score: Int, val matchedTerms: List<String>)

    fun search(query: String, limit: Int = DEFAULT_LIMIT): List<Match> {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isBlank()) return emptyList()
        val filter = detectBook(normalizedQuery)
        val referenceNumbers = NUMBER_REGEX.findAll(normalizedQuery).map { it.value }.toList()
        val terms = tokenize(normalizedQuery).filterNot { it in BOOK_AND_STOP_WORDS }.distinct()

        return catalog.asSequence()
            .filter { filter == null || filter.matches(it.id) }
            .mapNotNull { verse ->
                val citationNumbers = NUMBER_REGEX.findAll(normalize(verse.citation)).map { it.value }.toList()
                val exactReference = referenceNumbers.isNotEmpty() &&
                    citationNumbers.takeLast(referenceNumbers.size) == referenceNumbers
                if (referenceNumbers.isNotEmpty() && !exactReference) return@mapNotNull null

                val citation = normalize(verse.citation)
                val translation = normalize(verse.englishTranslation)
                val sanskrit = normalize(verse.sanskritIast)
                val pillar = normalize(verse.pillar.label)
                val searchable = "$citation $translation $sanskrit $pillar"
                val matched = terms.filter { containsToken(searchable, it) }
                val score = (if (exactReference) 100 else 0) + matched.sumOf { term ->
                    when {
                        containsToken(citation, term) -> 12
                        containsToken(pillar, term) -> 5
                        containsToken(translation, term) -> 4
                        containsToken(sanskrit, term) -> 2
                        else -> 0
                    }
                } + if (terms.isEmpty() && filter != null) 1 else 0
                if (score <= 0) null else Match(verse, score, matched)
            }
            .sortedWith(compareByDescending<Match> { it.score }.thenBy { it.verse.citation })
            .take(limit.coerceIn(1, MAX_LIMIT))
            .toList()
    }

    /** Returns only stored text and source metadata; it does not invent commentary or quotes. */
    fun formatVerifiedResults(matches: List<Match>): String {
        if (matches.isEmpty()) {
            return "I couldn't find a matching passage in my currently available offline verified scripture catalog. I won't invent a quotation or citation. Try a specific book and verse reference, or a different topic."
        }
        return buildString {
            appendLine("I found these passages in the offline verified scripture catalog:")
            matches.forEachIndexed { index, match ->
                val verse = match.verse
                appendLine()
                appendLine("${index + 1}. ${verse.citation}")
                if (verse.sanskritIast.isNotBlank()) appendLine("IAST: ${verse.sanskritIast}")
                appendLine("Translation: ${verse.englishTranslation}")
                appendLine("Source: ${verse.vedabaseUrl}")
            }
            appendLine()
            append("These are retrieved passages, not a newly generated scriptural quotation or authoritative commentary.")
        }
    }

    /** Formats one canonical passage fetched from a curated Vedabase reference. */
    fun formatRetrievedVerse(verse: com.example.domain.DevotionalVerse): String = buildString {
        appendLine("Retrieved from the verified Vedabase reference catalog:")
        appendLine()
        appendLine(verse.citation)
        if (verse.sanskritIast.isNotBlank()) appendLine("IAST: ${verse.sanskritIast}")
        appendLine("Translation: ${verse.englishTranslation}")
        appendLine("Source: ${verse.vedabaseUrl}")
        appendLine()
        append("This passage was fetched from the canonical source. Please open the source for full context and commentary.")
    }

    private fun detectBook(query: String): ScriptureFilter? {
        val tokens = TOKEN_REGEX.findAll(query).map { it.value }.toSet()
        return when {
            query.contains("bhagavad gita") || query.contains("bhagavadgita") ||
                query == "gita" || query.startsWith("gita ") || "bg" in tokens -> ScriptureFilter.GITA
            query.contains("srimad bhagavatam") || query.contains("bhagavatam") ||
                query.contains("bhagavat") || "sb" in tokens -> ScriptureFilter.BHAGAVATAM
            query.contains("chaitanya charitamrita") || query.contains("caitanya caritamrta") ||
                query.contains("caitanya charitamrita") || "cc" in tokens -> ScriptureFilter.CHAITANYA
            query.contains("upadesamrita") || query.contains("upadesamrta") ||
                "noi" in tokens -> ScriptureFilter.UPADESAMRITA
            else -> null
        }
    }

    /**
     * Resolves exact requests only against the curated 108-reference allowlist. This lets the
     * assistant fetch an exact canonical passage online without accepting arbitrary URLs or
     * inventing citations. Topic search remains limited to passages whose text is verified
     * and actually present in the offline catalog.
     */
    fun findCanonicalReference(query: String): com.example.domain.VedabaseVerseRef? {
        val normalized = normalize(query)
        val book = detectBook(normalized) ?: return null
        val requestedNumbers = NUMBER_REGEX.findAll(normalized).map { it.value }.toList()
        if (requestedNumbers.isEmpty()) return null
        return com.example.domain.KrishnaSmaranamCatalog.VEDABASE_108_REFS
            .asSequence()
            .filter { book.matches(it.id) }
            .firstOrNull { reference ->
                val citationNumbers = NUMBER_REGEX.findAll(normalize(reference.citation))
                    .map { it.value }.toList()
                citationNumbers == requestedNumbers
            }
    }

    private fun tokenize(value: String): List<String> = TOKEN_REGEX.findAll(value).map { it.value }.toList()
    private fun containsToken(text: String, token: String): Boolean =
        TOKEN_REGEX.findAll(text).any { it.value == token }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
            .replace(DIACRITICS_REGEX, "")
            .replace("krsna", "krishna")
            .replace("caitanya", "chaitanya")
            .replace("visnu", "vishnu")
            .replace(NON_ALPHANUMERIC_REGEX, " ")
            .trim()
            .replace(MULTI_SPACE_REGEX, " ")

    companion object {
        const val DEFAULT_LIMIT = 3
        const val MAX_LIMIT = 5
        private val TOKEN_REGEX = Regex("[a-z0-9]+")
        private val NUMBER_REGEX = Regex("\\d+")
        private val DIACRITICS_REGEX = Regex("\\p{Mn}+")
        private val NON_ALPHANUMERIC_REGEX = Regex("[^a-z0-9]+")
        private val MULTI_SPACE_REGEX = Regex("\\s+")
        private val BOOK_AND_STOP_WORDS = setOf(
            "bhagavad", "gita", "bhagavatam", "srimad", "bhagavat",
            "chaitanya", "caitanya", "charitamrita", "caritamrta",
            "upadesamrita", "upadesamrta", "scripture", "scriptures",
            "verse", "verses", "shloka", "show", "find", "tell", "me",
            "about", "the", "of", "in", "from", "what", "is", "are",
            "does", "teach", "teaches", "according", "to"
        )
    }
}
