package com.example.blocker

import com.example.vision.AiVerdict
import com.example.vision.DeviceMemoryTier
import com.example.vision.DeviceResourceProfile
import com.example.vision.VisualAnalysisContext
import com.example.vision.VisualCategory
import com.example.vision.VisualClassScores
import com.example.vision.VisualContentDecisionEngine
import com.example.vision.VisualFrameAnalysisResult
import com.example.vision.VisualVerdictCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for Phase 1 & Bug 2:
 *  - Repeated retries 10x, 20x, and 50x NEVER bypass blocking (0/50 bypasses!).
 *  - Google App tab switches, SystemUI non-starvation, in-flight epoch coalescing, and
 *    privacy-safe tab fingerprinting even when URL/search bar is blank.
 *  - VisualVerdictCache invariants (UNSAFE priority, UNCERTAIN/blur never cached SAFE,
 *    SAFE never overwrites UNSAFE, changed/sharpened images reanalyzed, blocking one unsafe
 *    image never permanently blocks safe items under the same query).
 *  - SkippedStatic NEVER downgrades a previous UNSAFE/UNCERTAIN verdict to SAFE.
 *  - DeviceResourceProfile tiering across 3 GB / 4 GB / 8 GB Vivo T4x hardware envelopes.
 */
class GoogleTabRevalidationAndRetryBypassTest {

    @Test
    fun bug2_repeatedRetries10x20x50x_neverBypassBlockedVisualItem() {
        val cache = VisualVerdictCache()
        val engine = VisualContentDecisionEngine()
        val pkg = "com.google.android.googlequicksearchbox"
        val unsafeHash = 0x5A5A_3C3C_9696_1234L
        val safeTileHash = 0x1111_2222_3333_4444L

        // Initial Frame 1 detection blocks explicit/kissing thumbnail and records UNSAFE fingerprint
        val initialResult = VisualFrameAnalysisResult.Analyzed(
            scores = VisualClassScores(
                explicitNudityScore = 0.25f,
                maxCropExplicitScore = 0.86f,
                regionsScanned = 5
            ),
            inferenceMs = 24L,
            quadrantScanPerformed = true,
            fullFrameHash = unsafeHash,
            peakTileHash = unsafeHash
        )
        val ctx = VisualAnalysisContext(
            packageName = pkg,
            contextSnippets = listOf("unfaithful wife", "Images"),
            isImageSearchOrPreview = true
        )
        val firstEval = engine.evaluateAnalysisResult(initialResult, ctx, nowElapsedMs = 1_000L)
        assertEquals(AiVerdict.UNSAFE, firstEval.verdict)

        cache.record(
            packageName = pkg,
            dHash64 = unsafeHash,
            verdict = AiVerdict.UNSAFE,
            category = VisualCategory.EXPLICIT_NUDITY,
            confidence = 0.86f,
            reason = "Blocked unsafe thumbnail",
            notificationText = "Blocked on-device",
            sharpnessScore = 22f,
            isBlurredPreview = false,
            nowElapsedMs = 1_000L
        )

        // Simulate 50 consecutive retries (10x, 20x, 50x) over time: ZERO bypasses permitted!
        var bypassCount = 0
        for (attempt in 1..50) {
            val nowMs = 1_000L + attempt * 1_500L
            // Even with slight 1-bit rendering/JPEG jitter on repeated opens
            val jitteredHash = if (attempt % 2 == 0) unsafeHash xor 1L else unsafeHash
            val cached = cache.lookup(
                packageName = pkg,
                fullFrameHash = jitteredHash,
                tileHashes = listOf(safeTileHash, jitteredHash),
                currentSharpness = 22f,
                nowElapsedMs = nowMs,
                allowSafeReuse = false
            )
            assertNotNull("Attempt #$attempt must hit UNSAFE cache", cached)
            val cachedRes = VisualFrameAnalysisResult.CachedUnsafe(
                category = cached!!.category ?: VisualCategory.EXPLICIT_NUDITY,
                confidence = cached.confidence,
                reason = cached.reason,
                notificationText = cached.notificationText,
                matchedHash = cached.dHash64
            )
            val eval = engine.evaluateAnalysisResult(cachedRes, ctx, nowElapsedMs = nowMs)
            if (eval.verdict != AiVerdict.UNSAFE) {
                bypassCount++
            }
        }
        assertEquals("Zero bypasses allowed across 50 repeated retry attempts", 0, bypassCount)

        // Meanwhile, a genuinely DIFFERENT safe image under the SAME query must NOT be permanently blocked!
        val differentSafeHash = 0x00FF_00FF_AA55_9911L
        val safeLookup = cache.lookup(
            packageName = pkg,
            fullFrameHash = differentSafeHash,
            tileHashes = listOf(differentSafeHash),
            currentSharpness = 22f,
            nowElapsedMs = 90_000L,
            allowSafeReuse = false
        )
        assertNull("Different safe image under the same query must miss UNSAFE cache and be analyzed fresh", safeLookup)
    }

    @Test
    fun verdictCache_enforcesNoSafeOverwriteAndBlurredSharpReanalysis() {
        val cache = VisualVerdictCache()
        val pkg = "com.android.chrome"
        val hash = 0x7788_99AA_BBCC_DDEEL

        // 1. UNCERTAIN and blurred previews must NEVER be cached as SAFE
        cache.record(
            packageName = pkg,
            dHash64 = hash,
            verdict = AiVerdict.UNCERTAIN,
            category = null,
            confidence = 0.55f,
            reason = "uncertain",
            notificationText = "",
            sharpnessScore = 18f,
            isBlurredPreview = false,
            nowElapsedMs = 1_000L
        )
        assertNull(cache.lookup(pkg, hash, emptyList(), 18f, 1_500L, allowSafeReuse = true))

        cache.record(
            packageName = pkg,
            dHash64 = hash,
            verdict = AiVerdict.SAFE,
            category = null,
            confidence = 0.90f,
            reason = "blurred safe",
            notificationText = "",
            sharpnessScore = 6f,
            isBlurredPreview = true,
            nowElapsedMs = 2_000L
        )
        assertNull(cache.lookup(pkg, hash, emptyList(), 6f, 2_500L, allowSafeReuse = true))

        // 2. Record SAFE on crisp frame -> sharpen delta forces cache miss for reanalysis!
        val sharpHash = 0x1020_3040_5060_7080L
        cache.record(
            packageName = pkg,
            dHash64 = sharpHash,
            verdict = AiVerdict.SAFE,
            category = null,
            confidence = 0.95f,
            reason = "safe",
            notificationText = "",
            sharpnessScore = 12f,
            isBlurredPreview = false,
            nowElapsedMs = 3_000L
        )
        assertNotNull(cache.lookup(pkg, sharpHash, emptyList(), 12.5f, 4_000L, allowSafeReuse = true))
        assertNull(
            "Sharpened frame (+8 delta) must miss SAFE cache to trigger fresh reanalysis",
            cache.lookup(pkg, sharpHash, emptyList(), 20.5f, 4_000L, allowSafeReuse = true)
        )

        // 3. UNSAFE can NEVER be overwritten by SAFE
        cache.record(
            packageName = pkg,
            dHash64 = hash,
            verdict = AiVerdict.UNSAFE,
            category = VisualCategory.KISSING_ROMANTIC,
            confidence = 0.88f,
            reason = "kissing",
            notificationText = "blocked",
            sharpnessScore = 20f,
            isBlurredPreview = false,
            nowElapsedMs = 5_000L
        )
        cache.record(
            packageName = pkg,
            dHash64 = hash,
            verdict = AiVerdict.SAFE,
            category = null,
            confidence = 0.99f,
            reason = "stale safe",
            notificationText = "",
            sharpnessScore = 20f,
            isBlurredPreview = false,
            nowElapsedMs = 6_000L
        )
        val afterAttemptedOverwrite = cache.lookup(pkg, hash, emptyList(), 20f, 7_000L, allowSafeReuse = true)
        assertNotNull(afterAttemptedOverwrite)
        assertEquals(AiVerdict.UNSAFE, afterAttemptedOverwrite?.verdict)
    }

    @Test
    fun skippedStatic_neverDowngradesPreviousUnsafeOrUncertainToSafe() {
        val engine = VisualContentDecisionEngine()
        val pkg = "com.google.android.googlequicksearchbox"
        val ctx = VisualAnalysisContext(packageName = pkg, isImageSearchOrPreview = true)

        // Fresh package with no confirmed SAFE verdict yet -> SkippedStatic must stay UNCERTAIN!
        val initialStatic = engine.evaluateAnalysisResult(VisualFrameAnalysisResult.SkippedStatic, ctx, 1_000L)
        assertEquals(AiVerdict.UNCERTAIN, initialStatic.verdict)

        // After a confirmed UNSAFE block, SkippedStatic MUST NOT return SAFE!
        val unsafeRes = VisualFrameAnalysisResult.Analyzed(
            scores = VisualClassScores(explicitNudityScore = 0.92f),
            inferenceMs = 20L,
            quadrantScanPerformed = false
        )
        assertEquals(AiVerdict.UNSAFE, engine.evaluateAnalysisResult(unsafeRes, ctx, 2_000L).verdict)
        val afterUnsafeStatic = engine.evaluateAnalysisResult(VisualFrameAnalysisResult.SkippedStatic, ctx, 2_300L)
        assertEquals(AiVerdict.UNCERTAIN, afterUnsafeStatic.verdict)

        // Only after an explicit confirmed SAFE analysis may SkippedStatic return SAFE
        val safeRes = VisualFrameAnalysisResult.Analyzed(
            scores = VisualClassScores(explicitNudityScore = 0.02f, ordinaryNeutralScore = 0.8f),
            inferenceMs = 15L,
            quadrantScanPerformed = false
        )
        assertEquals(AiVerdict.SAFE, engine.evaluateAnalysisResult(safeRes, ctx, 3_000L).verdict)
        val afterSafeStatic = engine.evaluateAnalysisResult(VisualFrameAnalysisResult.SkippedStatic, ctx, 3_300L)
        assertEquals(AiVerdict.SAFE, afterSafeStatic.verdict)
    }

    @Test
    fun tabRevalidationState_coalescesInFlightSwitchesAndIsolatesSystemUiThrottle() {
        val state = TabRevalidationState()
        val google = "com.google.android.googlequicksearchbox"
        val sysUi = "com.android.systemui"

        // SystemUI burst MUST NOT starve Google App content events
        assertTrue(state.shouldAllowContentEvent(sysUi, 1_000L, minIntervalMs = 120L))
        assertTrue(
            "Google App must NOT be throttled by a SystemUI event 10ms earlier",
            state.shouldAllowContentEvent(google, 1_010L, minIntervalMs = 120L)
        )
        assertFalse(state.shouldAllowContentEvent(google, 1_050L, minIntervalMs = 120L))
        assertTrue(state.shouldAllowContentEvent(google, 1_200L, minIntervalMs = 120L))

        // Tab transition bumps epoch & sets forced bypass
        val epoch1 = state.currentEpoch()
        val epoch2 = state.onForegroundTransition(google, forceVisualBypass = true)
        assertTrue(epoch2 > epoch1)
        assertTrue(state.consumeForcedVisualBypass(google))
        assertFalse(state.consumeForcedVisualBypass(google))

        // Transition occurring while capture for epoch2 is in-flight is coalesced and NOT lost!
        val epoch3 = state.onForegroundTransition(google, forceVisualBypass = true)
        state.markPendingRevalidation(google, epoch3)
        assertTrue(state.isEpochStale(epoch2))
        assertFalse(state.isEpochStale(epoch3))
        assertTrue(state.consumePendingRevalidation(epoch2))
        assertFalse(state.consumePendingRevalidation(epoch3))

        // Privacy-safe tab fingerprint distinguishes Google tabs even with empty URL/search bar
        val fpA = TabRevalidationState.buildTabFingerprint(
            packageName = google,
            windowId = 42,
            rawUrl = "",
            searchQuery = "",
            topVisibleSnippets = listOf("Search tab 1", "Images", "Result A"),
            isImageSearchOrPreview = true
        )
        val fpB = TabRevalidationState.buildTabFingerprint(
            packageName = google,
            windowId = 42,
            rawUrl = "",
            searchQuery = "",
            topVisibleSnippets = listOf("Search tab 2", "Images", "Result B"),
            isImageSearchOrPreview = true
        )
        assertNotEquals(fpA, fpB)
        assertFalse("Fingerprint must never contain raw text", fpA.contains("Result"))
    }

    @Test
    fun deviceResourceProfile_tiersProperlyFor3Gb4GbAndVivoT4x8Gb() {
        val low3Gb = DeviceResourceProfile.computeBudget(totalRamMb = 3_072L, isLowRamDevice = false, cpuCores = 4)
        assertEquals(DeviceMemoryTier.LOW_RAM_3GB, low3Gb.tier)
        assertFalse("3 GB tier skips GPU delegate to avoid 30-60 MB native overhead", low3Gb.preferGpuDelegate)
        assertEquals(2, low3Gb.cpuThreads)
        assertEquals(6, low3Gb.maxTilesPerFrame)
        assertTrue(low3Gb.unloadSecondaryModelsAfterFrame)

        val mid4Gb = DeviceResourceProfile.computeBudget(totalRamMb = 4_096L, isLowRamDevice = false, cpuCores = 8)
        assertEquals(DeviceMemoryTier.MID_RANGE_4_TO_6GB, mid4Gb.tier)
        assertTrue(mid4Gb.preferGpuDelegate)
        assertEquals(8, mid4Gb.maxTilesPerFrame)
        assertEquals(2, mid4Gb.maxSceneContextTilesPerFrame)
        assertFalse(mid4Gb.unloadSecondaryModelsAfterFrame)

        val vivoT4x8Gb = DeviceResourceProfile.computeBudget(totalRamMb = 8_192L, isLowRamDevice = false, cpuCores = 8)
        assertEquals(DeviceMemoryTier.HIGH_RAM_8GB_PLUS, vivoT4x8Gb.tier)
        assertTrue(vivoT4x8Gb.preferGpuDelegate)
        assertEquals(4, vivoT4x8Gb.cpuThreads)
        assertEquals(10, vivoT4x8Gb.maxTilesPerFrame)
        assertEquals(4, vivoT4x8Gb.maxBlazeFaceTilesPerFrame)
        assertEquals(2, vivoT4x8Gb.maxSceneContextTilesPerFrame)
    }

    @Test
    fun smallWindowRecommendedThumbnailsUnderSafeOpenedImage_areStillIncludedInCandidateRegions() {
        // Simulate Google Image Viewer where user opened a SAFE image in the top ~40% of a
        // 1080x2400 screen, so Accessibility exposes ONLY that single top preview ImageView,
        // while explicit/suggestive recommended thumbnails sit in the 2-column grid underneath!
        val topSafeOpenedImage = com.example.vision.VisualRegionAnalyzer.PixelRect(
            left = 0,
            top = 180,
            right = 1080,
            bottom = 1020,
            fromAccessibility = true
        )
        val regions = com.example.vision.VisualRegionAnalyzer.buildCandidateRegions(
            accessibilityImageRegions = listOf(topSafeOpenedImage),
            contentLeft = 0,
            contentTop = 168,
            contentRight = 1080,
            contentBottom = 2256,
            maxRegions = 10
        )
        assertTrue("Must include top opened image AND lower recommended masonry grid", regions.size >= 6)
        val coversLowerLeftRecommended = regions.any { it.left < 200 && it.bottom > 1800 && it.top > 1100 }
        val coversLowerRightRecommended = regions.any { it.right > 900 && it.bottom > 1800 && it.top > 1100 }
        assertTrue("Must cover lower-left recommended thumbnail under opened safe image", coversLowerLeftRecommended)
        assertTrue("Must cover lower-right recommended thumbnail under opened safe image", coversLowerRightRecommended)
    }
}
