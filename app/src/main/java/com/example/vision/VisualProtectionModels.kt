package com.example.vision

import androidx.compose.runtime.Immutable

enum class AiVerdict {
    SAFE,
    UNSAFE,
    UNCERTAIN
}

enum class VisualCategory(val displayLabel: String) {
    EXPLICIT_NUDITY("Explicit nudity or adult content"),
    SEXUALIZED_ANIME("Sexualized animation or anime"),
    KISSING_ROMANTIC("Kissing or romantic intimacy"),
    INTIMATE_SUGGESTIVE("Suggestive or intimate scene"),
    RELIGIOUS_DEVOTIONAL("Religious or devotional content"),
    ORDINARY_SAFE("Ordinary safe content")
}

data class VisualClassScores(
    val explicitNudityScore: Float = 0f,
    val maxCropExplicitScore: Float = 0f,
    val kissingGeometryScore: Float = 0f,
    val intimateProximityScore: Float = 0f,
    val femaleSwimwearLingerieScore: Float = 0f,
    val suggestiveApparelScore: Float = 0f,
    val animeDomainScore: Float = 0f,
    val religiousDevotionalScore: Float = 0f,
    val ordinaryNeutralScore: Float = 0f,
    val faceCount: Int = 0,
    val hasLipContact: Boolean = false,
    val upperBodySkinRatio: Float = 0f,
    val lowerBodySkinRatio: Float = 0f,
    val lowerCoveredRatio: Float = 1f,
    val sharpnessScore: Float = 20f,
    val isBlurredPreview: Boolean = false,
    val regionsScanned: Int = 1
) {
    val peakExplicitScore: Float
        get() = maxOf(explicitNudityScore, maxCropExplicitScore)
}

data class VisualAnalysisContext(
    val packageName: String,
    val contextSnippets: List<String> = emptyList(),
    val strictRomanticKissingEnabled: Boolean = true,
    val isVideoPlayback: Boolean = false,
    val hasExplicitTextCue: Boolean = false,
    val isImageSearchOrPreview: Boolean = false
)

sealed class VisualFrameAnalysisResult {
    data class Analyzed(
        val scores: VisualClassScores,
        val inferenceMs: Long,
        val quadrantScanPerformed: Boolean,
        val preprocessMs: Long = 0L,
        val regionsScanned: Int = scores.regionsScanned,
        val fullFrameHash: Long = 0L,
        val peakTileHash: Long = 0L,
        val tileHashes: List<Long> = emptyList(),
        val temporalSignature: TemporalVisualRiskTracker.FrameSignature? = null
    ) : VisualFrameAnalysisResult()

    data class CachedUnsafe(
        val category: VisualCategory,
        val confidence: Float,
        val reason: String,
        val notificationText: String,
        val matchedHash: Long
    ) : VisualFrameAnalysisResult()

    data object SkippedStatic : VisualFrameAnalysisResult()
    data object SkippedSecureOrBlank : VisualFrameAnalysisResult()
    data class Unavailable(val reason: String) : VisualFrameAnalysisResult()
}

sealed class VisualDecision {
    data class Allow(
        val reason: String,
        val religiousProtected: Boolean = false
    ) : VisualDecision()

    data class EscalateBorderlineBurst(
        val reason: String,
        val category: VisualCategory,
        val confidence: Float,
        val consecutiveHits: Int,
        val requiredHits: Int
    ) : VisualDecision()

    data class BlockImmediate(
        val reason: String,
        val notificationText: String,
        val category: VisualCategory,
        val confidence: Float,
        val zeroDelayExplicit: Boolean
    ) : VisualDecision()
}

/**
 * Normalizes the internal visual policy state to the model-facing three-verdict contract.
 * Borderline candidates remain UNCERTAIN until temporal confirmation; only a confirmed block
 * becomes UNSAFE. Model/inference failures are never converted to SAFE.
 */
fun VisualDecision.toAiVerdict(): AiVerdict = when (this) {
    is VisualDecision.Allow -> AiVerdict.SAFE
    is VisualDecision.EscalateBorderlineBurst -> AiVerdict.UNCERTAIN
    is VisualDecision.BlockImmediate -> AiVerdict.UNSAFE
}

/**
 * Raw, skipped or unavailable inference is not a final SAFE decision.
 * It remains UNCERTAIN until the deterministic policy engine evaluates analyzed scores.
 */
fun VisualFrameAnalysisResult.toAiVerdict(): AiVerdict = AiVerdict.UNCERTAIN

data class VisualPolicyEvaluation(
    val verdict: AiVerdict,
    val decision: VisualDecision,
    val failProtectiveActive: Boolean = false
)

@Immutable
data class VisualRuntimeStats(
    val modelReady: Boolean = false,
    val initError: String? = null,
    val degradedReason: String? = null,
    val acceleratorLabel: String = "On-device INT8 CPU",
    val burstServiceActive: Boolean = false,
    val avgInferenceMs: Long = 0L,
    val lastCaptureMs: Long = 0L,
    val lastPreprocessMs: Long = 0L,
    val lastInferenceMs: Long = 0L,
    val lastTotalPipelineMs: Long = 0L,
    val lastRegionsScanned: Int = 0,
    val framesAnalyzed: Long = 0L,
    val framesSkippedStatic: Long = 0L,
    val framesSkippedSecure: Long = 0L,
    val uncertainFrames: Long = 0L,
    val lastVerdict: AiVerdict = AiVerdict.UNCERTAIN,
    val lastBlockCategory: String? = null
)
