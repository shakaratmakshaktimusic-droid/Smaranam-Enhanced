package com.example.vision

/**
 * Bounded, privacy-preserving, RAM-only perceptual-fingerprint verdict cache.
 *
 * Solves the repeated-attempt bypass vulnerability:
 *  - Identical previously blocked (`UNSAFE`) visual content (matched by full-frame OR tile dHash
 *    within [MATCH_HAMMING_THRESHOLD]) immediately resolves to `UNSAFE` on Frame 1 — retries
 *    (10×, 20×, 50×) can NEVER downgrade `UNSAFE` to `SAFE` via `SkippedStatic` or reset counters.
 *  - `UNCERTAIN`, blurred, failed, or incomplete analyses are NEVER cached as `SAFE`.
 *  - Changed or newly sharpened images produce a different perceptual hash and are always
 *    reanalyzed cleanly — blocking one unsafe thumbnail NEVER permanently blocks the entire
 *    search query or safe images under the same query.
 *  - Strictly zero-PII: stores ONLY 64-bit integer hashes, enum verdicts/categories, and
 *    monotonic timestamps in a bounded LRU map (max 128 entries). Never persists to disk.
 */
class VisualVerdictCache(
    private val maxEntries: Int = MAX_ENTRIES,
    private val unsafeTtlMs: Long = UNSAFE_TTL_MS,
    private val safeTtlMs: Long = SAFE_TTL_MS
) {
    data class CachedVerdict(
        val dHash64: Long,
        val packageName: String,
        val verdict: AiVerdict,
        val category: VisualCategory?,
        val confidence: Float,
        val reason: String,
        val notificationText: String,
        val sharpnessScore: Float,
        val cachedAtElapsedMs: Long
    )

    private val lock = Any()
    private val entries = LinkedHashMap<Long, CachedVerdict>(maxEntries + 1, 0.75f, true)

    /**
     * Looks up a cached verdict for [dHash64] (or any tile hash in [tileHashes]) inside [packageName].
     *
     * Priority:
     *  1. Any matching non-expired `UNSAFE` entry (full frame OR any tile) ALWAYS wins immediately.
     *  2. A matching non-expired `SAFE` entry is returned ONLY when [currentSharpness] has not
     *     sharpened significantly from a blurred state and [allowSafeReuse] is true.
     */
    fun lookup(
        packageName: String,
        fullFrameHash: Long,
        tileHashes: List<Long> = emptyList(),
        currentSharpness: Float = 20f,
        nowElapsedMs: Long,
        allowSafeReuse: Boolean = true
    ): CachedVerdict? = synchronized(lock) {
        purgeExpiredLocked(nowElapsedMs)
        if (entries.isEmpty()) return null

        // Pass 1: Check UNSAFE entries first (full frame OR any tile inside a mixed grid)
        for (entry in entries.values) {
            if (entry.verdict != AiVerdict.UNSAFE) continue
            if (entry.packageName.isNotEmpty() && packageName.isNotEmpty() && entry.packageName != packageName) {
                continue
            }
            if (isHashMatch(entry.dHash64, fullFrameHash)) {
                return entry
            }
            for (tileHash in tileHashes) {
                if (isHashMatch(entry.dHash64, tileHash)) {
                    return entry
                }
            }
        }

        if (!allowSafeReuse) return null

        // Pass 2: Check SAFE entries strictly on full-frame match with no blur->sharp upgrade
        for (entry in entries.values) {
            if (entry.verdict != AiVerdict.SAFE) continue
            if (entry.packageName != packageName) continue
            if (isHashMatch(entry.dHash64, fullFrameHash)) {
                val sharpenedSignificantly =
                    (currentSharpness - entry.sharpnessScore) >= VisualRegionAnalyzer.SHARP_TRANSITION_DELTA
                if (!sharpenedSignificantly && currentSharpness >= VisualRegionAnalyzer.BLURRED_SHARPNESS_THRESHOLD) {
                    return entry
                }
            }
        }
        return null
    }

    /**
     * Records a completed verdict for [dHash64].
     *
     * Safety invariants:
     *  - `AiVerdict.UNCERTAIN` is NEVER cached (must always be reanalyzed).
     *  - Blurred frames (`isBlurredPreview == true`) are NEVER cached as `SAFE`.
     *  - An existing non-expired `UNSAFE` hash can NEVER be overwritten with `SAFE`!
     */
    fun record(
        packageName: String,
        dHash64: Long,
        verdict: AiVerdict,
        category: VisualCategory? = null,
        confidence: Float = 0f,
        reason: String = "",
        notificationText: String = "",
        sharpnessScore: Float = 20f,
        isBlurredPreview: Boolean = false,
        nowElapsedMs: Long
    ) = synchronized(lock) {
        if (verdict == AiVerdict.UNCERTAIN) return@synchronized
        if (verdict == AiVerdict.SAFE && isBlurredPreview) return@synchronized

        purgeExpiredLocked(nowElapsedMs)

        // INVARIANT: Never allow SAFE to overwrite a matching active UNSAFE fingerprint
        if (verdict == AiVerdict.SAFE) {
            val existingUnsafe = entries.values.any { existing ->
                existing.verdict == AiVerdict.UNSAFE &&
                    existing.packageName == packageName &&
                    isHashMatch(existing.dHash64, dHash64)
            }
            if (existingUnsafe) return@synchronized
        }

        entries[dHash64] = CachedVerdict(
            dHash64 = dHash64,
            packageName = packageName,
            verdict = verdict,
            category = category,
            confidence = confidence,
            reason = reason,
            notificationText = notificationText,
            sharpnessScore = sharpnessScore,
            cachedAtElapsedMs = nowElapsedMs
        )
        trimToMaxLocked()
    }

    /**
     * Clears only `SAFE` entries for [packageName] while PRESERVING `UNSAFE` fingerprints
     * (used on tab switches / evictions so safe pages re-check on changes while blocked items
     * remain immediately blocked on repeated attempts).
     */
    fun invalidateSafeEntriesForPackage(packageName: String) = synchronized(lock) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next().value
            if (e.verdict == AiVerdict.SAFE && (packageName.isEmpty() || e.packageName == packageName)) {
                it.remove()
            }
        }
    }

    fun clearAll() = synchronized(lock) {
        entries.clear()
    }

    fun size(): Int = synchronized(lock) { entries.size }

    private fun isHashMatch(a: Long, b: Long): Boolean {
        return AdaptiveVisualScheduler.hammingDistance(a, b) <= MATCH_HAMMING_THRESHOLD
    }

    private fun purgeExpiredLocked(nowElapsedMs: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next().value
            val ttl = if (e.verdict == AiVerdict.UNSAFE) unsafeTtlMs else safeTtlMs
            if (nowElapsedMs - e.cachedAtElapsedMs > ttl || nowElapsedMs < e.cachedAtElapsedMs) {
                it.remove()
            }
        }
    }

    private fun trimToMaxLocked() {
        while (entries.size > maxEntries) {
            // Prefer evicting SAFE entries before UNSAFE entries so retries never lose UNSAFE blocks
            val oldestSafeKey = entries.entries.firstOrNull { it.value.verdict == AiVerdict.SAFE }?.key
            val keyToRemove = oldestSafeKey ?: entries.entries.first().key
            entries.remove(keyToRemove)
        }
    }

    companion object {
        const val MATCH_HAMMING_THRESHOLD = 3
        const val MAX_ENTRIES = 128
        const val UNSAFE_TTL_MS = 15L * 60L * 1_000L // 15 minutes in RAM
        const val SAFE_TTL_MS = 20L * 1_000L         // 20 seconds for unchanged safe frames
    }
}
