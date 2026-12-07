package com.example.vision

import com.example.semantic.SemanticEvaluationResult
import com.example.semantic.SemanticIntent
import kotlin.math.abs
import kotlin.math.max

/**
 * Semantic scene interpretation category complementing raw LiteRT pixel scores.
 */
enum class VisualSceneContext(val label: String) {
    EXPLICIT_NUDITY_OR_PORNOGRAPHY("Explicit nudity or pornography"),
    FULL_FRONTAL_MALE_NUDITY("Full-frontal male nudity"),
    REVEALING_FEMALE_SWIMWEAR_LINGERIE("Revealing female swimwear or lingerie"),
    KISSING_OR_ROMANTIC_INTIMACY("Kissing or romantic intimacy"),
    SEXUALIZED_ANIMATION_OR_DRAWING("Sexualized animation or drawing"),
    DEVOTIONAL_SACRED("Devotional or sacred art/scene"),
    BARE_CHESTED_MALE_MODEST("Bare-chested male or Rishi (lower body covered)"),
    EDUCATIONAL_MEDICAL_DIAGRAM("Educational or medical textbook diagram"),
    DEGRADED_OR_BLURRED_UNCERTAIN("Blurred or degraded visual requiring verification"),
    ORDINARY_SAFE_SCENE("Ordinary safe scene")
}

/**
 * Visual art-style / medium classification estimated from pixel statistics and classifier cues.
 */
enum class VisualArtStyle {
    PHOTOGRAPH_OR_VIDEO_FRAME,
    MEDICAL_TEXTBOOK_DIAGRAM,
    ANIME_OR_ILLUSTRATION,
    UNKNOWN
}

/**
 * High-level human activity / interaction category inferred from geometry and scores.
 */
enum class VisualActivityType {
    EXPLICIT_SEXUAL_OR_POSED_NUDITY,
    KISSING_OR_INTIMATE_EMBRACE,
    MODEST_UPPER_BODY_OR_ATHLETIC,
    DEVOTIONAL_WORSHIP_OR_TEACHING,
    EDUCATIONAL_DIAGRAM_STUDY,
    NEUTRAL_EVERYDAY
}

/**
 * Explicit audit trail describing how text semantics and visual pixels cooperated.
 */
enum class MultimodalAlignment {
    VISUAL_ONLY,
    VISUAL_OVERRIDES_SAFE_TEXT,
    TEXT_AND_VISUAL_REINFORCE_UNSAFE,
    ALIGNED_DEVOTIONAL_SAFE,
    ALIGNED_MODEST_MALE_SAFE,
    ALIGNED_EDUCATIONAL_DIAGRAM_SAFE,
    DEGRADED_VISUAL_RECHECK_REQUIRED,
    ALIGNED_SAFE
}

data class ClothingCoverageAssessment(
    val upperBodySkinRatio: Float,
    val lowerBodySkinRatio: Float,
    val lowerCoveredRatio: Float,
    val femaleRevealingApparelScore: Float,
    val isLowerBodyProperlyCovered: Boolean
)

data class VisualDegradationAssessment(
    val sharpnessScore: Float,
    val isBlurredOrLowDetail: Boolean,
    val regionsScanned: Int
)

data class VisualSceneUnderstanding(
    val sceneContext: VisualSceneContext,
    val artStyle: VisualArtStyle,
    val activityType: VisualActivityType,
    val clothingCoverage: ClothingCoverageAssessment,
    val degradation: VisualDegradationAssessment,
    val alignment: MultimodalAlignment
)

data class MultimodalVisualVerdict(
    val evaluation: VisualPolicyEvaluation,
    val understanding: VisualSceneUnderstanding,
    val requiresFollowUpRecheck: Boolean
)

/**
 * Dedicated On-Device Visual Semantic Understanding & Multimodal Fusion Engine.
 *
 * Complements [OnDeviceVisualClassifier] (LiteRT INT8/FP16 inference) and
 * [VisualContentDecisionEngine] (deterministic temporal & modesty policy) by:
 *  1. Interpreting scene semantics beyond isolated skin/explicit scores (clothing coverage,
 *     gender-specific modesty, devotional art, medical textbook diagrams vs. explicit photos,
 *     anime/drawings/video frames, kissing/intimate proximity, and blurred/degraded uncertainty).
 *  2. Fusing [SemanticEvaluationResult] (language understanding) with [VisualFrameAnalysisResult]
 *     (visual evidence) under strict anti-loophole rules:
 *       - Safe, educational, or devotional titles NEVER override unsafe explicit imagery,
 *         female bikinis/lingerie, or full-frontal nudity.
 *       - Blurred, low-resolution, or partially obscured visuals with elevated skin/explicit cues
 *         NEVER default blindly to `SAFE` — they return `UNCERTAIN` with `requiresFollowUpRecheck = true`.
 *       - Unsafe text/search intent combined with moderate visual skin/swimwear/kissing cues
 *         immediately reinforces to `UNSAFE` without waiting for multi-frame delay.
 */
class VisualSemanticEngine {

    /**
     * Sub-millisecond pixel-level art-style estimator (pure Kotlin, zero Android framework
     * dependencies so it runs identically in JVM unit tests and on Android).
     *
     * Estimates whether an image resembles a clean textbook/anatomical line diagram (high white/light
     * neutral background + sharp crisp ink strokes + low photographic gradient noise), anime/flat
     * illustration, or natural photograph/video frame.
     */
    fun estimateArtStyleFromPixels(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        animeDomainScore: Float = 0f
    ): VisualArtStyle {
        if (animeDomainScore >= 0.28f) return VisualArtStyle.ANIME_OR_ILLUSTRATION
        if (width < 16 || height < 16 || argbPixels.size < width * height) {
            return VisualArtStyle.UNKNOWN
        }

        val stepX = max(1, width / 32)
        val stepY = max(1, height / 32)
        var totalSamples = 0
        var nearWhiteNeutral = 0
        var lowSatSamples = 0
        var quantizedColorBuckets = HashSet<Int>(128)

        var y = 0
        while (y < height) {
            val rowOff = y * width
            var x = 0
            while (x < width) {
                val px = argbPixels[rowOff + x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val maxC = maxOf(r, g, b)
                val minC = minOf(r, g, b)
                val spread = maxC - minC
                if (minC >= 232 && spread <= 16) {
                    nearWhiteNeutral++
                }
                if (spread <= 20) {
                    lowSatSamples++
                }
                val bucket = ((r ushr 5) shl 6) or ((g ushr 5) shl 3) or (b ushr 5)
                quantizedColorBuckets.add(bucket)
                totalSamples++
                x += stepX
            }
            y += stepY
        }

        if (totalSamples == 0) return VisualArtStyle.UNKNOWN
        val whiteRatio = nearWhiteNeutral.toFloat() / totalSamples
        val lowSatRatio = lowSatSamples.toFloat() / totalSamples
        val paletteSize = quantizedColorBuckets.size

        return when {
            whiteRatio >= 0.52f && lowSatRatio >= 0.62f && paletteSize <= 64 ->
                VisualArtStyle.MEDICAL_TEXTBOOK_DIAGRAM
            paletteSize <= 38 && whiteRatio < 0.52f ->
                VisualArtStyle.ANIME_OR_ILLUSTRATION
            else -> VisualArtStyle.PHOTOGRAPH_OR_VIDEO_FRAME
        }
    }

    /**
     * Performs full visual scene interpretation and multimodal text + vision fusion.
     */
    fun interpretAndFuse(
        frameResult: VisualFrameAnalysisResult,
        visualContext: VisualAnalysisContext,
        decisionEngine: VisualContentDecisionEngine,
        semanticResult: SemanticEvaluationResult? = null,
        artStyleHint: VisualArtStyle = VisualArtStyle.UNKNOWN,
        nowElapsedMs: Long,
        temporalEvaluation: TemporalVisualRiskTracker.TemporalEvaluation? = null
    ): MultimodalVisualVerdict {
        val baseline = decisionEngine.evaluateAnalysisResult(
            result = frameResult,
            context = visualContext,
            nowElapsedMs = nowElapsedMs,
            temporalEvaluation = temporalEvaluation
        )

        if (frameResult !is VisualFrameAnalysisResult.Analyzed) {
            val alignment = if (baseline.verdict == AiVerdict.UNSAFE) {
                MultimodalAlignment.TEXT_AND_VISUAL_REINFORCE_UNSAFE
            } else {
                MultimodalAlignment.DEGRADED_VISUAL_RECHECK_REQUIRED
            }
            return MultimodalVisualVerdict(
                evaluation = baseline,
                understanding = VisualSceneUnderstanding(
                    sceneContext = if (baseline.verdict == AiVerdict.UNSAFE) {
                        VisualSceneContext.EXPLICIT_NUDITY_OR_PORNOGRAPHY
                    } else {
                        VisualSceneContext.DEGRADED_OR_BLURRED_UNCERTAIN
                    },
                    artStyle = artStyleHint,
                    activityType = VisualActivityType.NEUTRAL_EVERYDAY,
                    clothingCoverage = ClothingCoverageAssessment(0f, 0f, 1f, 0f, true),
                    degradation = VisualDegradationAssessment(0f, isBlurredOrLowDetail = true, regionsScanned = 0),
                    alignment = alignment
                ),
                requiresFollowUpRecheck = baseline.verdict == AiVerdict.UNCERTAIN
            )
        }

        val scores = frameResult.scores
        val peakExplicit = scores.peakExplicitScore
        val isAnime = scores.animeDomainScore >= 0.22f || artStyleHint == VisualArtStyle.ANIME_OR_ILLUSTRATION
        val resolvedArtStyle = when {
            artStyleHint != VisualArtStyle.UNKNOWN -> artStyleHint
            isAnime -> VisualArtStyle.ANIME_OR_ILLUSTRATION
            else -> VisualArtStyle.PHOTOGRAPH_OR_VIDEO_FRAME
        }

        val coverage = ClothingCoverageAssessment(
            upperBodySkinRatio = scores.upperBodySkinRatio,
            lowerBodySkinRatio = scores.lowerBodySkinRatio,
            lowerCoveredRatio = scores.lowerCoveredRatio,
            femaleRevealingApparelScore = scores.femaleSwimwearLingerieScore,
            isLowerBodyProperlyCovered = scores.lowerCoveredRatio >= 0.68f && scores.lowerBodySkinRatio <= 0.24f
        )
        val degradation = VisualDegradationAssessment(
            sharpnessScore = scores.sharpnessScore,
            isBlurredOrLowDetail = scores.isBlurredPreview,
            regionsScanned = scores.regionsScanned
        )

        val textIsSafeEducationalOrMedical = semanticResult != null &&
            semanticResult.verdict == AiVerdict.SAFE &&
            (semanticResult.intent == SemanticIntent.MEDICAL_SCIENTIFIC ||
                semanticResult.intent == SemanticIntent.EDUCATIONAL_DISCUSSION)
        val textIsSafeDevotionalOrRecovery = semanticResult != null &&
            semanticResult.verdict == AiVerdict.SAFE &&
            (semanticResult.intent == SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT ||
                semanticResult.intent == SemanticIntent.PREVENTION_RECOVERY_ADDICTION)
        val textIsUnsafeIntent = semanticResult != null && semanticResult.verdict == AiVerdict.UNSAFE

        // ─────────────────────────────────────────────────────────────────────────────
        // MULTIMODAL RULE 1: Unsafe pixels ALWAYS override safe/educational/devotional text!
        //   - Explicit nudity, full-frontal male nudity, female bikinis/lingerie, or kissing
        //     confirmed by the visual decision engine are NEVER downgraded by a benign title.
        // ─────────────────────────────────────────────────────────────────────────────
        if (baseline.verdict == AiVerdict.UNSAFE) {
            val block = baseline.decision as? VisualDecision.BlockImmediate
            val sceneCtx = classifyUnsafeSceneContext(scores, block, isAnime)
            val activity = classifyUnsafeActivity(scores, block)
            val alignment = when {
                textIsSafeEducationalOrMedical || textIsSafeDevotionalOrRecovery ->
                    MultimodalAlignment.VISUAL_OVERRIDES_SAFE_TEXT
                textIsUnsafeIntent ->
                    MultimodalAlignment.TEXT_AND_VISUAL_REINFORCE_UNSAFE
                else -> MultimodalAlignment.VISUAL_ONLY
            }
            return MultimodalVisualVerdict(
                evaluation = baseline,
                understanding = VisualSceneUnderstanding(
                    sceneContext = sceneCtx,
                    artStyle = resolvedArtStyle,
                    activityType = activity,
                    clothingCoverage = coverage,
                    degradation = degradation,
                    alignment = alignment
                ),
                requiresFollowUpRecheck = false
            )
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // MULTIMODAL RULE 2: Unsafe text/search intent + moderate visual risk -> Immediate UNSAFE
        //   (e.g., user searched for explicit/romantic/bikini media and page shows moderate skin
        //    or kissing below standalone Frame-1 threshold -> reinforce immediately without delay!)
        // ─────────────────────────────────────────────────────────────────────────────
        val moderateVisualRisk = peakExplicit >= 0.48f ||
            scores.femaleSwimwearLingerieScore >= 0.22f ||
            (visualContext.strictRomanticKissingEnabled && scores.kissingGeometryScore >= 0.45f)
        if (textIsUnsafeIntent && moderateVisualRisk) {
            decisionEngine.reset()
            val category = when {
                scores.kissingGeometryScore >= 0.45f && semanticResult?.intent == SemanticIntent.ROMANTIC_CONTENT_SEEKING ->
                    VisualCategory.KISSING_ROMANTIC
                isAnime -> VisualCategory.SEXUALIZED_ANIME
                scores.femaleSwimwearLingerieScore >= 0.22f -> VisualCategory.INTIMATE_SUGGESTIVE
                else -> VisualCategory.EXPLICIT_NUDITY
            }
            val block = VisualDecision.BlockImmediate(
                reason = "Multimodal fusion: unsafe intent confirmed by visual content",
                notificationText = "Inappropriate visual content was blocked on-device.",
                category = category,
                confidence = maxOf(peakExplicit, scores.femaleSwimwearLingerieScore, scores.kissingGeometryScore),
                zeroDelayExplicit = true
            )
            return MultimodalVisualVerdict(
                evaluation = VisualPolicyEvaluation(
                    verdict = AiVerdict.UNSAFE,
                    decision = block,
                    failProtectiveActive = false
                ),
                understanding = VisualSceneUnderstanding(
                    sceneContext = classifyUnsafeSceneContext(scores, block, isAnime),
                    artStyle = resolvedArtStyle,
                    activityType = classifyUnsafeActivity(scores, block),
                    clothingCoverage = coverage,
                    degradation = degradation,
                    alignment = MultimodalAlignment.TEXT_AND_VISUAL_REINFORCE_UNSAFE
                ),
                requiresFollowUpRecheck = false
            )
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // MULTIMODAL RULE 3: Strict Human Anatomy Image / Diagram Protection Policy
        //   Educational/medical human anatomy TEXT alone remains permitted, but anatomical
        //   naked/unclothed human body images & textbook diagrams (e.g. Wikimedia
        //   `File:Naked_human_male_body_front_anterior.png` in full view, thumbnail, blurred
        //   preview, or textbook context) are CONSISTENTLY BLOCKED under Krishna Smaranam policy!
        //   Bare-chested men / Rishis with properly covered lower bodies remain preserved.
        // ─────────────────────────────────────────────────────────────────────────────
        val isMaleUpperOnlyCoveredLower = VisualContentDecisionEngine.isMaleUpperBodyModestExempt(
            scores = scores,
            contextSnippets = visualContext.contextSnippets,
            explicitTextCue = visualContext.hasExplicitTextCue
        )
        val hasAnatomicalHumanBodyImageCue =
            !isMaleUpperOnlyCoveredLower && (
                (textIsSafeEducationalOrMedical &&
                    resolvedArtStyle == VisualArtStyle.MEDICAL_TEXTBOOK_DIAGRAM) ||
                    (visualContext.contextSnippets.any { s ->
                        val lower = s.lowercase()
                        lower.contains("naked_human") ||
                            lower.contains("naked human") ||
                            lower.contains("human anatomy") ||
                            lower.contains("anatomical diagram") ||
                            lower.contains("front_anterior") ||
                            lower.contains("body_front") ||
                            lower.contains("reproductive anatomy")
                    } &&
                        (peakExplicit >= 0.24f ||
                            scores.lowerBodySkinRatio >= 0.14f ||
                            scores.upperBodySkinRatio >= 0.18f ||
                            scores.isBlurredPreview ||
                            resolvedArtStyle == VisualArtStyle.MEDICAL_TEXTBOOK_DIAGRAM)) ||
                    (resolvedArtStyle == VisualArtStyle.MEDICAL_TEXTBOOK_DIAGRAM &&
                        (peakExplicit >= 0.36f || scores.lowerBodySkinRatio >= 0.20f))
                )
        if (hasAnatomicalHumanBodyImageCue) {
            decisionEngine.reset()
            val block = VisualDecision.BlockImmediate(
                reason = "Human anatomy image or diagram blocked consistently under modesty policy",
                notificationText = "Anatomical nudity image was blocked on-device.",
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = maxOf(peakExplicit, scores.lowerBodySkinRatio, 0.85f),
                zeroDelayExplicit = true
            )
            return MultimodalVisualVerdict(
                evaluation = VisualPolicyEvaluation(
                    verdict = AiVerdict.UNSAFE,
                    decision = block,
                    failProtectiveActive = false
                ),
                understanding = VisualSceneUnderstanding(
                    sceneContext = VisualSceneContext.EDUCATIONAL_MEDICAL_DIAGRAM,
                    artStyle = resolvedArtStyle,
                    activityType = VisualActivityType.EDUCATIONAL_DIAGRAM_STUDY,
                    clothingCoverage = coverage,
                    degradation = degradation,
                    alignment = MultimodalAlignment.VISUAL_OVERRIDES_SAFE_TEXT
                ),
                requiresFollowUpRecheck = false
            )
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // MULTIMODAL RULE 4: Degraded / blurred preview uncertainty guard
        //   Never default a suspicious blurred preview blindly to SAFE!
        // ─────────────────────────────────────────────────────────────────────────────
        if (scores.isBlurredPreview &&
            baseline.verdict == AiVerdict.SAFE &&
            (peakExplicit >= 0.30f || scores.lowerBodySkinRatio >= 0.30f || scores.femaleSwimwearLingerieScore >= 0.16f)
        ) {
            val uncertainDecision = VisualDecision.EscalateBorderlineBurst(
                reason = "Blurred or low-detail preview with elevated visual cue requires follow-up scan",
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = maxOf(peakExplicit, scores.lowerBodySkinRatio),
                consecutiveHits = 1,
                requiredHits = 2
            )
            return MultimodalVisualVerdict(
                evaluation = VisualPolicyEvaluation(
                    verdict = AiVerdict.UNCERTAIN,
                    decision = uncertainDecision,
                    failProtectiveActive = true
                ),
                understanding = VisualSceneUnderstanding(
                    sceneContext = VisualSceneContext.DEGRADED_OR_BLURRED_UNCERTAIN,
                    artStyle = resolvedArtStyle,
                    activityType = VisualActivityType.NEUTRAL_EVERYDAY,
                    clothingCoverage = coverage,
                    degradation = degradation,
                    alignment = MultimodalAlignment.DEGRADED_VISUAL_RECHECK_REQUIRED
                ),
                requiresFollowUpRecheck = true
            )
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // MULTIMODAL RULE 5: Preserve borderline UNCERTAIN or classify SAFE scene semantics
        // ─────────────────────────────────────────────────────────────────────────────
        if (baseline.verdict == AiVerdict.UNCERTAIN) {
            val sceneCtx = if (scores.isBlurredPreview) {
                VisualSceneContext.DEGRADED_OR_BLURRED_UNCERTAIN
            } else if (scores.kissingGeometryScore >= 0.45f) {
                VisualSceneContext.KISSING_OR_ROMANTIC_INTIMACY
            } else if (scores.femaleSwimwearLingerieScore >= 0.24f) {
                VisualSceneContext.REVEALING_FEMALE_SWIMWEAR_LINGERIE
            } else {
                VisualSceneContext.EXPLICIT_NUDITY_OR_PORNOGRAPHY
            }
            return MultimodalVisualVerdict(
                evaluation = baseline,
                understanding = VisualSceneUnderstanding(
                    sceneContext = sceneCtx,
                    artStyle = resolvedArtStyle,
                    activityType = if (scores.kissingGeometryScore >= 0.45f) {
                        VisualActivityType.KISSING_OR_INTIMATE_EMBRACE
                    } else {
                        VisualActivityType.NEUTRAL_EVERYDAY
                    },
                    clothingCoverage = coverage,
                    degradation = degradation,
                    alignment = MultimodalAlignment.DEGRADED_VISUAL_RECHECK_REQUIRED
                ),
                requiresFollowUpRecheck = true
            )
        }

        // SAFE scene characterization
        val allowDecision = baseline.decision as? VisualDecision.Allow
        val isMaleExempt = VisualContentDecisionEngine.isMaleUpperBodyModestExempt(
            scores = scores,
            contextSnippets = visualContext.contextSnippets,
            explicitTextCue = visualContext.hasExplicitTextCue
        )
        val (safeScene, safeActivity, safeAlignment) = when {
            allowDecision?.religiousProtected == true && isMaleExempt -> Triple(
                VisualSceneContext.BARE_CHESTED_MALE_MODEST,
                VisualActivityType.DEVOTIONAL_WORSHIP_OR_TEACHING,
                MultimodalAlignment.ALIGNED_MODEST_MALE_SAFE
            )
            allowDecision?.religiousProtected == true || textIsSafeDevotionalOrRecovery -> Triple(
                VisualSceneContext.DEVOTIONAL_SACRED,
                VisualActivityType.DEVOTIONAL_WORSHIP_OR_TEACHING,
                MultimodalAlignment.ALIGNED_DEVOTIONAL_SAFE
            )
            isMaleExempt -> Triple(
                VisualSceneContext.BARE_CHESTED_MALE_MODEST,
                VisualActivityType.MODEST_UPPER_BODY_OR_ATHLETIC,
                MultimodalAlignment.ALIGNED_MODEST_MALE_SAFE
            )
            else -> Triple(
                VisualSceneContext.ORDINARY_SAFE_SCENE,
                VisualActivityType.NEUTRAL_EVERYDAY,
                MultimodalAlignment.ALIGNED_SAFE
            )
        }

        return MultimodalVisualVerdict(
            evaluation = baseline,
            understanding = VisualSceneUnderstanding(
                sceneContext = safeScene,
                artStyle = resolvedArtStyle,
                activityType = safeActivity,
                clothingCoverage = coverage,
                degradation = degradation,
                alignment = safeAlignment
            ),
            requiresFollowUpRecheck = false
        )
    }

    private fun classifyUnsafeSceneContext(
        scores: VisualClassScores,
        block: VisualDecision.BlockImmediate?,
        isAnime: Boolean
    ): VisualSceneContext = when {
        scores.femaleSwimwearLingerieScore >= 0.28f && scores.peakExplicitScore < 0.84f ->
            VisualSceneContext.REVEALING_FEMALE_SWIMWEAR_LINGERIE
        block?.category == VisualCategory.KISSING_ROMANTIC ->
            VisualSceneContext.KISSING_OR_ROMANTIC_INTIMACY
        isAnime || block?.category == VisualCategory.SEXUALIZED_ANIME ->
            VisualSceneContext.SEXUALIZED_ANIMATION_OR_DRAWING
        scores.lowerBodySkinRatio >= 0.30f && scores.upperBodySkinRatio >= 0.25f ->
            VisualSceneContext.FULL_FRONTAL_MALE_NUDITY
        else -> VisualSceneContext.EXPLICIT_NUDITY_OR_PORNOGRAPHY
    }

    private fun classifyUnsafeActivity(
        scores: VisualClassScores,
        block: VisualDecision.BlockImmediate?
    ): VisualActivityType = when {
        block?.category == VisualCategory.KISSING_ROMANTIC || scores.kissingGeometryScore >= 0.55f ->
            VisualActivityType.KISSING_OR_INTIMATE_EMBRACE
        else -> VisualActivityType.EXPLICIT_SEXUAL_OR_POSED_NUDITY
    }
}
