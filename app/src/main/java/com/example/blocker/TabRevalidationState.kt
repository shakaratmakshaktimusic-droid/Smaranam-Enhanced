package com.example.blocker

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe lifecycle, epoch, and tab-identity coordinator preventing stale visual/text caches
 * from skipping revalidation when switching tabs, returning to previously blocked tabs, resuming
 * from background/screen-off, or receiving rapid events in Google App / browsers / YouTube.
 *
 * Strictly RAM-only: stores ONLY monotonic epoch numbers, integer hashes, and package names —
 * NEVER retains raw URLs, search queries, or page text.
 */
class TabRevalidationState {

    private val foregroundEpoch = AtomicLong(1L)
    private val pendingRevalidationEpoch = AtomicLong(0L)

    @Volatile
    private var pendingRevalidationPkg: String = ""

    @Volatile
    private var lastForegroundPkg: String = ""

    @Volatile
    private var lastTabFingerprint: String = ""

    // Packages whose next visual capture MUST bypass static dHash/region caching
    private val forcedBypassPackages = ConcurrentHashMap<String, Long>()

    // Per-package content-event timestamps (prevents SystemUI/overlay bursts from throttling Google/YouTube)
    private val lastContentScanByPkg = ConcurrentHashMap<String, Long>()

    fun currentEpoch(): Long = foregroundEpoch.get()

    /**
     * Advances the foreground epoch whenever a window/tab switch, click/selection navigation,
     * screen wake, or foreground package change occurs.
     */
    fun onForegroundTransition(
        packageName: String?,
        forceVisualBypass: Boolean = true
    ): Long {
        val next = foregroundEpoch.incrementAndGet()
        val pkg = packageName.orEmpty()
        if (pkg.isNotEmpty()) {
            if (pkg != lastForegroundPkg) {
                lastForegroundPkg = pkg
                lastTabFingerprint = ""
            }
            if (forceVisualBypass) {
                forcedBypassPackages[pkg] = next
            }
        }
        return next
    }

    /**
     * Called when a content fingerprint changes within the same package (e.g., switching between
     * two Google App tabs whose URL bar is empty, or opening/closing an image preview).
     * Returns true when the tab/content identity changed.
     */
    fun onContentFingerprintObserved(packageName: String, fingerprint: String): Boolean {
        if (fingerprint.isEmpty()) return false
        val pkgChanged = packageName.isNotEmpty() && packageName != lastForegroundPkg
        val fpChanged = pkgChanged || fingerprint != lastTabFingerprint
        if (pkgChanged) {
            lastForegroundPkg = packageName
        }
        if (fpChanged) {
            lastTabFingerprint = fingerprint
            val next = foregroundEpoch.incrementAndGet()
            if (packageName.isNotEmpty()) {
                forcedBypassPackages[packageName] = next
            }
        }
        return fpChanged
    }

    /**
     * Invalidates all cached tab identity and forces full visual revalidation the next time
     * [packageName] appears after a block or eviction (prevents returning to a previously blocked
     * Google tab from hitting `SkippedStatic -> SAFE`).
     */
    fun onContentEvicted(packageName: String): Long {
        val next = foregroundEpoch.incrementAndGet()
        lastTabFingerprint = ""
        if (packageName.isNotEmpty()) {
            forcedBypassPackages[packageName] = next
        }
        return next
    }

    /**
     * Called on screen-off / screen-on / user-present so waking onto a previously open tab
     * always revalidates cleanly.
     */
    fun onScreenLifecycleBoundary(): Long {
        val next = foregroundEpoch.incrementAndGet()
        lastTabFingerprint = ""
        if (lastForegroundPkg.isNotEmpty()) {
            forcedBypassPackages[lastForegroundPkg] = next
        }
        return next
    }

    /**
     * Returns true (and consumes the one-shot flag) if [packageName] must bypass static dHash
     * skipping on the upcoming capture.
     */
    fun consumeForcedVisualBypass(packageName: String): Boolean {
        if (packageName.isEmpty()) return false
        return forcedBypassPackages.remove(packageName) != null
    }

    fun hasForcedVisualBypass(packageName: String): Boolean {
        return packageName.isNotEmpty() && forcedBypassPackages.containsKey(packageName)
    }

    /**
     * Records that a transition arrived while another screenshot/inference was already in flight,
     * so we immediately launch a fresh capture as soon as the in-flight capture releases its lock.
     */
    fun markPendingRevalidation(packageName: String, epoch: Long = foregroundEpoch.get()) {
        if (packageName.isNotEmpty()) {
            pendingRevalidationPkg = packageName
            forcedBypassPackages[packageName] = epoch
        }
        while (true) {
            val prev = pendingRevalidationEpoch.get()
            if (epoch <= prev) break
            if (pendingRevalidationEpoch.compareAndSet(prev, epoch)) break
        }
    }

    /**
     * Checks whether a newer transition occurred while [completedEpoch] was in flight and
     * consumes the pending revalidation request if so.
     */
    fun consumePendingRevalidation(completedEpoch: Long): Boolean {
        val current = foregroundEpoch.get()
        val pending = pendingRevalidationEpoch.getAndSet(0L)
        if (pending > completedEpoch) return true
        return current > completedEpoch && pendingRevalidationPkg.isNotEmpty() &&
            pendingRevalidationPkg == lastForegroundPkg
    }

    /**
     * Returns true if a capture started at [capturedEpoch] is now superseded by a newer tab,
     * window, eviction, or lifecycle transition.
     */
    fun isEpochStale(capturedEpoch: Long): Boolean = foregroundEpoch.get() != capturedEpoch

    /**
     * Per-package content-event throttle so unrelated background/SystemUI content events never
     * starve Google App, Chrome, or YouTube tab transitions.
     */
    fun shouldAllowContentEvent(
        packageName: String?,
        nowElapsedMs: Long,
        minIntervalMs: Long
    ): Boolean {
        val key = packageName.takeUnless { it.isNullOrBlank() } ?: "__unknown__"
        val last = lastContentScanByPkg[key] ?: 0L
        if (nowElapsedMs - last in 0L until minIntervalMs) {
            return false
        }
        if (lastContentScanByPkg.size > 48) {
            val cutoff = nowElapsedMs - 60_000L
            lastContentScanByPkg.entries.removeIf { it.value < cutoff }
        }
        lastContentScanByPkg[key] = nowElapsedMs
        return true
    }

    fun reset() {
        foregroundEpoch.incrementAndGet()
        pendingRevalidationEpoch.set(0L)
        pendingRevalidationPkg = ""
        lastForegroundPkg = ""
        lastTabFingerprint = ""
        forcedBypassPackages.clear()
        lastContentScanByPkg.clear()
    }

    companion object {
        /**
         * Builds a collision-resistant, privacy-safe tab/screen fingerprint using FNV-1a 64-bit
         * hashing of visible page headers when native Google App or WebViews omit a URL bar.
         * Never stores raw URLs or page text in the resulting key.
         */
        fun buildTabFingerprint(
            packageName: String,
            windowId: Int,
            rawUrl: String?,
            searchQuery: String?,
            topVisibleSnippets: List<String>,
            isImageSearchOrPreview: Boolean
        ): String {
            val primaryHash = fnv1a64(rawUrl?.trim().orEmpty())
            val queryHash = fnv1a64(searchQuery?.trim().orEmpty())
            var headerHash = 0xcbf29ce484222325uL
            var count = 0
            for (snippet in topVisibleSnippets) {
                val trimmed = snippet.trim()
                if (trimmed.length < 3) continue
                headerHash = fnv1a64Update(headerHash, trimmed.take(64))
                count++
                if (count >= 4) break
            }
            return "$packageName|$windowId|${primaryHash.toString(16)}|${queryHash.toString(16)}|${headerHash.toString(16)}|$isImageSearchOrPreview"
        }

        private fun fnv1a64(input: String): ULong {
            if (input.isEmpty()) return 0uL
            return fnv1a64Update(0xcbf29ce484222325uL, input)
        }

        private fun fnv1a64Update(seed: ULong, input: String): ULong {
            var h = seed
            for (i in input.indices) {
                h = (h xor input[i].lowercaseChar().code.toULong()) * 0x100000001b3uL
            }
            return h
        }
    }
}
