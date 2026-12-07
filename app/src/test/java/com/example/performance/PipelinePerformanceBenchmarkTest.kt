package com.example.performance

import com.example.domain.ProhibitedOttAndPiracyPolicy
import com.example.semantic.SemanticIntentEngine
import com.example.vision.AdaptiveVisualScheduler
import com.example.vision.AiVerdict
import com.example.vision.OnDeviceVisualClassifier
import com.example.vision.TemporalVisualRiskTracker
import com.example.vision.VisualCategory
import com.example.vision.VisualRegionAnalyzer
import com.example.vision.VisualVerdictCache
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM micro-benchmark & bundled model integrity verification suite.
 *
 * Prints measured JVM p50/p95 timings and exact bundled `.tflite` asset sizes to test output so
 * all performance and model-footprint numbers reported are 100% measured (strictly distinguished
 * from real Android device estimates).
 */
class PipelinePerformanceBenchmarkTest {

    @Test
    fun benchmarkCorePureKotlinPipelinesAndAuditBundledModels() {
        val semanticEngine = SemanticIntentEngine()

        // Warm-up JIT
        repeat(100) {
            semanticEngine.evaluate("Bhagavad Gita morning study notes for exam", recordInContext = false)
            semanticEngine.evaluate("mujhe nanga ashleel video dikhao lekin lecture mat do", recordInContext = false)
        }

        // 1. Layer-1 fast benign text latency (200 iterations)
        val fastBenignUs = LongArray(200) {
            val t0 = System.nanoTime()
            semanticEngine.evaluate("Android Jetpack Compose performance optimization notes", recordInContext = false)
            (System.nanoTime() - t0) / 1_000L
        }

        // 2. Deep multilingual + clause pragmatics latency (200 iterations)
        val deepSemanticUs = LongArray(200) {
            val t0 = System.nanoTime()
            semanticEngine.evaluate("I don't want lectures, show me uncensored adult clips now", recordInContext = false)
            (System.nanoTime() - t0) / 1_000L
        }

        // 3. VisualRegionAnalyzer 64x64 tile prescreening vs legacy 224x224 prescreening (9 tiles)
        val buf64 = IntArray(64 * 64) { i -> 0xFF000000.toInt() or ((i * 31) and 0xFFFFFF) }
        val buf224 = IntArray(224 * 224) { i -> 0xFF000000.toInt() or ((i * 31) and 0xFFFFFF) }
        val prescreen64Us = LongArray(100) {
            val t0 = System.nanoTime()
            repeat(9) {
                VisualRegionAnalyzer.analyzeBodyCoverage(buf64, 64, 64)
                AdaptiveVisualScheduler.computeDHash64(buf64, 64, 64)
            }
            (System.nanoTime() - t0) / 1_000L
        }
        val prescreen224Us = LongArray(100) {
            val t0 = System.nanoTime()
            repeat(9) {
                VisualRegionAnalyzer.analyzeBodyCoverage(buf224, 224, 224)
                AdaptiveVisualScheduler.computeDHash64(buf224, 224, 224)
            }
            (System.nanoTime() - t0) / 1_000L
        }

        // 4. Temporal signature + VisualVerdictCache + OTT policy lookup
        val temporalUs = LongArray(200) {
            val t0 = System.nanoTime()
            TemporalVisualRiskTracker.computeSignature(buf64, 64, 64)
            (System.nanoTime() - t0) / 1_000L
        }
        val cache = VisualVerdictCache()
        for (i in 1..64) {
            cache.record(
                packageName = "com.google.android.googlequicksearchbox",
                dHash64 = i.toLong() * 0x10101010101L,
                verdict = AiVerdict.UNSAFE,
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = 0.90f,
                reason = "unsafe",
                notificationText = "blocked",
                sharpnessScore = 20f,
                isBlurredPreview = false,
                nowElapsedMs = 1_000L
            )
        }
        val cacheLookupUs = LongArray(200) {
            val t0 = System.nanoTime()
            cache.lookup(
                packageName = "com.google.android.googlequicksearchbox",
                fullFrameHash = 32L * 0x10101010101L,
                tileHashes = listOf(1L, 2L, 3L, 4L),
                currentSharpness = 20f,
                nowElapsedMs = 5_000L,
                allowSafeReuse = false
            )
            (System.nanoTime() - t0) / 1_000L
        }
        val ottUs = LongArray(200) {
            val t0 = System.nanoTime()
            ProhibitedOttAndPiracyPolicy.evaluateWebOrWebView(
                host = "www.amazon.in",
                fullUrl = "https://www.amazon.in/gp/video/storefront"
            )
            (System.nanoTime() - t0) / 1_000L
        }

        // 5. Verify all 3 bundled TFLite assets exist, carry TFL3 headers, and report exact sizes
        val assetDir = listOf(
            File("src/main/assets/ml"),
            File("app/src/main/assets/ml")
        ).firstOrNull { it.isDirectory }
        assertTrue("Bundled ML asset directory must exist", assetDir != null)
        val models = listOf(
            "nsfw_explicit_int8.tflite",
            "blaze_face_short_range.tflite",
            "scene_context_int8.tflite"
        )
        var totalModelBytes = 0L
        val modelReport = StringBuilder()
        for (name in models) {
            val f = File(assetDir, name)
            assertTrue("Missing bundled model $name", f.isFile)
            assertTrue("Invalid TFL3 FlatBuffer header in $name", OnDeviceVisualClassifier.verifyTfliteFlatBufferHeader(f))
            totalModelBytes += f.length()
            modelReport.append("$name=${f.length()}B; ")
        }
        assertTrue("Total bundled ML assets must remain compact (<15 MB)", totalModelBytes < 15L * 1024L * 1024L)

        println(
            "BENCHMARK_SUMMARY | " +
                "fastBenign_p50=${p50(fastBenignUs)}us p95=${p95(fastBenignUs)}us | " +
                "deepSemantic_p50=${p50(deepSemanticUs)}us p95=${p95(deepSemanticUs)}us | " +
                "tilePrescreen64_p50=${p50(prescreen64Us)}us vs tilePrescreen224_p50=${p50(prescreen224Us)}us | " +
                "temporalSig64_p50=${p50(temporalUs)}us | " +
                "verdictCacheLookup_p50=${p50(cacheLookupUs)}us | " +
                "ottPolicy_p50=${p50(ottUs)}us | " +
                "models=[$modelReport total=${totalModelBytes}B]"
        )

        // Sanity performance ceilings (generous enough for busy CI containers)
        assertTrue("Fast benign Layer-1 p95 should stay under 10000us", p95(fastBenignUs) < 10_000L)
        assertTrue("Verdict cache lookup p95 should stay under 5000us", p95(cacheLookupUs) < 5_000L)
    }

    private fun p50(samples: LongArray): Long {
        val sorted = samples.sortedArray()
        return sorted[(sorted.size - 1) / 2]
    }

    private fun p95(samples: LongArray): Long {
        val sorted = samples.sortedArray()
        return sorted[((sorted.size - 1) * 0.95).toInt()]
    }
}
