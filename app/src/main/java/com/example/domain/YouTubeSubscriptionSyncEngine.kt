package com.example.domain

/**
 * Pure Kotlin engine supporting automatic YouTube Subscription syncing for YouTube Study Mode:
 *  1. Google Takeout `subscriptions.csv` RFC-4180 parser (exact permanent UC... Channel IDs)
 *  2. Accessibility Subscriptions-list & Live "Subscribed" row candidate extractor
 *  3. Strict Mode guard ensuring auto-syncing pauses whenever a Locked Mode session is active
 */
object YouTubeSubscriptionSyncEngine {

    const val GUIDED_SCAN_DURATION_MS: Long = 3L * 60L * 1_000L
    const val MAX_CSV_IMPORT_ROWS: Int = 1500

    data class TakeoutSubscriptionRow(
        val channelId: String,
        val channelUrl: String,
        val title: String
    )

    data class CsvImportSummary(
        val validRows: List<TakeoutSubscriptionRow>,
        val skippedMalformed: Int
    )

    data class SubscriptionCaptureCandidate(
        val channelId: String? = null,
        val handle: String? = null,
        val title: String? = null
    ) {
        val lookupKey: String
            get() = when {
                !channelId.isNullOrBlank() -> "cid:${channelId.trim()}"
                !handle.isNullOrBlank() -> "h:${YouTubeStudyEngine.normalizeHandle(handle)}"
                else -> "t:${YouTubeStudyEngine.normalizeChannelTitle(title)}"
            }
    }

    data class SubscriptionSyncUiState(
        val isGuidedScanActive: Boolean = false,
        val guidedScanExpiresAtMs: Long = 0L,
        val capturedCandidates: Int = 0,
        val verifiedAddedCount: Int = 0,
        val alreadyApprovedCount: Int = 0,
        val inFlightResolutions: Int = 0,
        val lastSyncedChannelTitle: String = "",
        val lastStatusNote: String = ""
    )

    /**
     * Hard anti-bypass invariant: automatic subscription syncing (both Guided Scan and
     * Live "Subscribed" detection) MUST pause during active Locked Mode sessions.
     */
    fun canAutoSyncSubscriptions(isStrictModeActive: Boolean): Boolean = !isStrictModeActive

    /**
     * Parses a Google Takeout `subscriptions.csv` file cleanly in pure Kotlin:
     *  - Handles UTF-8 BOM, CRLF/LF line endings, RFC-4180 quoted fields, commas inside titles,
     *    and escaped double quotes (`""`).
     *  - Auto-detects header columns (`Channel Id`, `Channel Url`, `Channel Title`) or falls back
     *    to standard positional columns `(0, 1, 2)`.
     *  - Strictly validates permanent 24-char `UC...` Channel IDs and deduplicates by Channel ID.
     */
    fun parseTakeoutSubscriptionsCsv(csvContent: String): CsvImportSummary {
        if (csvContent.isBlank()) return CsvImportSummary(emptyList(), 0)
        val cleaned = csvContent.removePrefix("\uFEFF")
        val lines = parseCsvRecords(cleaned)
        if (lines.isEmpty()) return CsvImportSummary(emptyList(), 0)

        var idCol = 0
        var urlCol = 1
        var titleCol = 2
        var startIdx = 0

        val firstRow = lines.first().map { it.trim().lowercase() }
        val looksLikeHeader = firstRow.any {
            it == "channel id" || it == "channel_id" || it == "channelid" ||
                it == "channel title" || it == "channel_title" || it == "channel url"
        }
        if (looksLikeHeader) {
            firstRow.indexOfFirst { it == "channel id" || it == "channel_id" || it == "channelid" }
                .takeIf { it >= 0 }?.let { idCol = it }
            firstRow.indexOfFirst { it == "channel url" || it == "channel_url" || it == "channelurl" }
                .takeIf { it >= 0 }?.let { urlCol = it }
            firstRow.indexOfFirst { it == "channel title" || it == "channel_title" || it == "title" || it == "name" }
                .takeIf { it >= 0 }?.let { titleCol = it }
            startIdx = 1
        }

        val deduped = LinkedHashMap<String, TakeoutSubscriptionRow>()
        var skipped = 0

        for (i in startIdx until lines.size) {
            if (deduped.size >= MAX_CSV_IMPORT_ROWS) break
            val row = lines[i]
            if (row.all { it.isBlank() }) continue

            val rawId = row.getOrNull(idCol)?.trim().orEmpty()
            val rawUrl = row.getOrNull(urlCol)?.trim().orEmpty()
            val rawTitle = row.getOrNull(titleCol)?.trim().orEmpty()

            val resolvedId = when {
                YouTubeStudyEngine.isValidPermanentChannelId(rawId) -> rawId
                else -> YouTubeStudyEngine.parseYouTubeUrl(rawUrl)?.channelId
            }

            if (resolvedId == null || !YouTubeStudyEngine.isValidPermanentChannelId(resolvedId)) {
                skipped++
                continue
            }

            val finalUrl = rawUrl.ifBlank { "https://www.youtube.com/channel/$resolvedId" }
            val finalTitle = rawTitle.ifBlank { resolvedId }
            if (resolvedId !in deduped) {
                deduped[resolvedId] = TakeoutSubscriptionRow(
                    channelId = resolvedId,
                    channelUrl = finalUrl,
                    title = finalTitle
                )
            }
        }

        return CsvImportSummary(
            validRows = deduped.values.toList(),
            skippedMalformed = skipped
        )
    }

    /**
     * Parses RFC-4180 CSV content into logical records (preserving quoted commas & escaped quotes).
     */
    private fun parseCsvRecords(content: String): List<List<String>> {
        val records = ArrayList<List<String>>()
        val currentRow = ArrayList<String>(4)
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val n = content.length

        while (i < n) {
            val ch = content[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < n && content[i + 1] == '"') {
                        field.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < n && content[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        field.setLength(0)
                        records.add(currentRow.toList())
                        currentRow.clear()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        records.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            records.add(currentRow.toList())
        }
        return records
    }

    private val NON_CHANNEL_UI_LABELS = setOf(
        "all", "all subscriptions", "subscriptions", "manage", "subscribed", "subscribe",
        "most relevant", "new activity", "a-z", "a–z", "sort", "sort by", "filter",
        "home", "shorts", "you", "library", "history", "videos", "live", "posts",
        "continue watching", "today", "unwatched", "notifications", "all notifications",
        "personalized", "none", "unsubscribe", "search", "cast", "more options",
        "navigate up", "back", "close", "done", "cancel", "ok", "settings", "youtube"
    )

    private val METADATA_NOISE_REGEX = Regex(
        pattern = "^(?:\\d+(?:[.,]\\d+)?\\s*(?:(?:[kmb]|lakh|lakhs|crore|crores|thousand|million|billion)\\b\\s*)?(?:subscribers?|subs?|videos?|views?|watching(?:\\s+now)?)?|\\d{1,2}:\\d{2}(?::\\d{2})?|\\d+\\s*(?:sec|secs|seconds?|min|mins|minutes?|hr|hrs|hours?|days?|weeks?|months?|years?)\\s*ago|live|new|shorts)$",
        option = RegexOption.IGNORE_CASE
    )

    private val TRAILING_SUBSCRIBER_OR_VIDEO_COUNT_REGEX = Regex(
        pattern = "(?:[\\s,·•\\-|–—]+|\\b)\\d+(?:[.,]\\d+)?\\s*(?:[kmb]|lakh|lakhs|crore|crores|thousand|million|billion)?\\s*(?:subscribers?|subs?|videos?)\\.?$",
        option = RegexOption.IGNORE_CASE
    )

    private val VIDEO_CARD_NOISE_REGEX = Regex(
        pattern = "(?:\\b\\d+(?:[.,]\\d+)?\\s*[kmb]?\\s*views\\b|\\bwatching\\s+now\\b|\\b\\d+\\s+(?:seconds?|minutes?|hours?|days?|weeks?|months?|years?)\\s+ago\\b|\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\b)",
        option = RegexOption.IGNORE_CASE
    )

    /**
     * Extracts a clean channel candidate from the text/description tokens of a single row
     * inside YouTube's "Subscriptions → All" list or a channel header with a "Subscribed" button.
     */
    fun extractSubscribedChannelFromRowText(rawTokens: List<String>): SubscriptionCaptureCandidate? {
        if (rawTokens.isEmpty()) return null
        var foundCid: String? = null
        var foundHandle: String? = null
        var foundTitle: String? = null

        for (raw in rawTokens) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue

            if (foundCid == null && YouTubeStudyEngine.isValidPermanentChannelId(trimmed)) {
                foundCid = trimmed
                continue
            }
            val parsedUrl = YouTubeStudyEngine.parseYouTubeUrl(trimmed)
            if (parsedUrl != null) {
                if (foundCid == null && !parsedUrl.channelId.isNullOrBlank()) {
                    foundCid = parsedUrl.channelId
                }
                if (foundHandle == null && !parsedUrl.handle.isNullOrBlank()) {
                    foundHandle = parsedUrl.handle
                }
            }

            if (foundHandle == null && (trimmed.startsWith("@") ||
                    trimmed.contains("youtube.com/@", ignoreCase = true))) {
                val h = YouTubeStudyEngine.normalizeHandle(trimmed)
                if (h.isNotEmpty()) {
                    foundHandle = h
                    continue
                }
            }

            if (foundTitle == null) {
                val candidate = cleanCandidateTitle(trimmed)
                if (candidate != null) {
                    foundTitle = candidate
                }
            }
        }

        if (foundCid == null && foundHandle == null && foundTitle == null) return null
        return SubscriptionCaptureCandidate(
            channelId = foundCid,
            handle = foundHandle,
            title = foundTitle
        )
    }

    fun cleanCandidateTitle(raw: String): String? {
        val initialTrim = raw.trim().replace("\u200B", "").replace("\u00A0", " ")
        if (initialTrim.isEmpty()) return null
        // Reject tokens that clearly belong to video feed cards rather than subscription rows
        if (VIDEO_CARD_NOISE_REGEX.containsMatchIn(initialTrim)) return null

        var cleaned = initialTrim
            .replace(Regex("^(?:go to channel|unsubscribe from)\\s+", RegexOption.IGNORE_CASE), "")
            .replace("· Subscribed", "", ignoreCase = true)
            .replace(", Subscribed", "", ignoreCase = true)
            .replace("Subscribed", "", ignoreCase = true)
            .replace("Verified", "", ignoreCase = true)
            .replace("Official Artist Channel", "", ignoreCase = true)
            .trim()
            .trim(',', '·', '•', '-', '—', '.')
            .trim()

        // Strip trailing subscriber/video counts joined by bullets or spaces
        // (e.g. "3Blue1Brown · 6.5M subscribers" or "ISKCON Desire Tree 1.24M subscribers")
        val segments = cleaned.split(" · ", " • ", "\n")
            .map { it.replace(TRAILING_SUBSCRIBER_OR_VIDEO_COUNT_REGEX, "").trim() }
            .filter { it.isNotEmpty() && !METADATA_NOISE_REGEX.matches(it) }
        cleaned = segments.firstOrNull().orEmpty()
            .replace(TRAILING_SUBSCRIBER_OR_VIDEO_COUNT_REGEX, "")
            .trim()
            .trimEnd('.', ',', '·', '•', '-', '—')
            .trim()

        if (cleaned.length !in 2..72) return null
        val lower = cleaned.lowercase()
        if (lower in NON_CHANNEL_UI_LABELS) return null
        if (METADATA_NOISE_REGEX.matches(cleaned)) return null
        if (YouTubeStudyEngine.isLikelyMetricOrTimestamp(cleaned)) return null
        if (lower.startsWith("http://") || lower.startsWith("https://")) return null
        if (lower.contains("notification") && lower.contains("preference")) return null
        if (lower.startsWith("current setting is")) return null
        if (lower == "unsubscribe from" || lower.startsWith("play video")) return null
        return cleaned
    }

    /**
     * Filters out candidates that already exist in the user's approved channels allowlist
     * (by UC... channel ID, @handle, or normalized title) and deduplicates the batch.
     */
    fun filterNewCandidates(
        candidates: List<SubscriptionCaptureCandidate>,
        approved: YouTubeStudyEngine.ApprovedChannelSnapshot
    ): List<SubscriptionCaptureCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val seenKeys = HashSet<String>(candidates.size * 2)
        val out = ArrayList<SubscriptionCaptureCandidate>(candidates.size)
        for (c in candidates) {
            if (approved.matchesAttribution(c.channelId, c.handle, c.title)) continue
            val key = c.lookupKey
            if (key.length <= 3) continue
            if (seenKeys.add(key)) {
                out.add(c)
            }
        }
        return out
    }
}
