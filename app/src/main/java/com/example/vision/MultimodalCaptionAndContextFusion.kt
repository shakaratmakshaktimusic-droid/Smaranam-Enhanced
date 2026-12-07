package com.example.vision

import com.example.semantic.DecisionEvidenceSummary
import com.example.semantic.GaudiyaPolicyPrinciple
import com.example.semantic.PolicyOverrideRule
import com.example.semantic.SemanticEvaluationResult
import com.example.semantic.SemanticIntentEngine
import com.example.semantic.SpeechActType

/**
 * Privacy-safe Tier-1 Multimodal Fusion Engine combining:
 *  - On-device visual scene verdict ([MultimodalVisualVerdict])
 *  - Temporal video sequence risk ([TemporalVisualRiskTracker.TemporalEvaluation])
 *  - Visible on-screen captions / subtitles & media-session metadata (STRICTLY ZERO microphone
 *    access, ZERO audio recording, ZERO cloud upload)
 *  - Semantic language intent ([SemanticEvaluationResult])
 *
 * Hard Safety Precedence Invariants:
 *  1. Unsafe visual evidence ALWAYS overrides safe captions, titles, or devotional/educational text.
 *  2. Unsafe live captions/subtitles + borderline visual or temporal risk immediately reinforce
 *     to [AiVerdict.UNSAFE] without waiting for slow multi-frame timeouts.
 *  3. Safe devotional/recovery captions NEVER suppress confirmed explicit or anatomical nudity.
 *  4. Emits a privacy-safe, RAM-only [DecisionEvidenceSummary] with zero raw user text or pixels.
 */
object MultimodalCaptionAndContextFusion {

    data class CaptionAndMediaMetadata(
        val visibleCaptionLines: List<String> = emptyList(),
        val mediaTitle: String = "",
        val mediaArtistOrChannel: String = ""
    ) {
        fun combinedSafeSnippet(): String {
            return buildList {
                if (mediaTitle.isNotBlank()) add(mediaTitle.trim())
                if (mediaArtistOrChannel.isNotBlank()) add(mediaArtistOrChannel.trim())
                visibleCaptionLines.take(4).forEach { line ->
                    if (line.isNotBlank()) add(line.trim())
                }
            }.joinToString(" . ")
        }
    }

    data class FusedProtectionVerdict(
        val verdict: AiVerdict,
        val confidence: Float,
        val overrideRule: PolicyOverrideRule,
        val requiresFollowUpRecheck: Boolean,
        val evidenceSummary: DecisionEvidenceSummary
    )

    fun fuse(
        visualVerdict: MultimodalVisualVerdict,
        temporalEvaluation: TemporalVisualRiskTracker.TemporalEvaluation? = null,
        captionMetadata: CaptionAndMediaMetadata? = null,
        semanticEngine: SemanticIntentEngine? = null,
        packageName: String = "",
        nowElapsedMs: Long = 0L
    ): FusedProtectionVerdict {
        val baseVerdict = visualVerdict.evaluation.verdict
        val captionText = captionMetadata?.combinedSafeSnippet().orEmpty()
        val captionSemantic: SemanticEvaluationResult? = if (captionText.isNotBlank() && semanticEngine != null) {
            semanticEngine.evaluate(
                utterance = captionText,
                packageName = packageName,
                nowElapsedMs = nowElapsedMs,
                recordInContext = false
            )
        } else {
            null
        }

        val signals = ArrayList<String>(5)
        if (baseVerdict == AiVerdict.UNSAFE) signals.add("visual_unsafe")
        if (baseVerdict == AiVerdict.UNCERTAIN) signals.add("visual_uncertain")
        if (temporalEvaluation?.flashBurstDetected == true) signals.add("temporal_flash_burst")
        if (temporalEvaluation?.sequenceEscalationRecommended == true) signals.add("temporal_sequence_risk")
        if (captionSemantic?.verdict == AiVerdict.UNSAFE) signals.add("caption_semantic_unsafe")
        if (captionSemantic?.verdict == AiVerdict.SAFE && captionSemantic.invokedDeepSemanticLayer) {
            signals.add("caption_semantic_benign")
        }

        // Rule 1: Confirmed UNSAFE visual ALWAYS wins (cannot be downgraded by safe captions!)
        if (baseVerdict == AiVerdict.UNSAFE) {
            val block = visualVerdict.evaluation.decision as? VisualDecision.BlockImmediate
            val override = if (captionSemantic?.verdict == AiVerdict.SAFE ||
                visualVerdict.understanding.alignment == MultimodalAlignment.VISUAL_OVERRIDES_SAFE_TEXT
            ) {
                PolicyOverrideRule.VISUAL_OVERRIDES_SAFE_TEXT
            } else {
                PolicyOverrideRule.NONE
            }
            val conf = (block?.confidence ?: 0.90f).coerceIn(0f, 1f)
            return FusedProtectionVerdict(
                verdict = AiVerdict.UNSAFE,
                confidence = conf,
                overrideRule = override,
                requiresFollowUpRecheck = false,
                evidenceSummary = DecisionEvidenceSummary(
                    speechAct = captionSemantic?.speechAct ?: SpeechActType.NEUTRAL_STATEMENT,
                    primarySignals = signals,
                    policyPrinciple = GaudiyaPolicyPrinciple.SENSE_REGULATION_AND_MODESTY,
                    overrideRule = override,
                    confidence = conf
                )
            )
        }

        // Rule 2: Temporal brief-flash burst or sequence escalation + visual UNCERTAIN -> UNSAFE!
        if (baseVerdict == AiVerdict.UNCERTAIN &&
            (temporalEvaluation?.flashBurstDetected == true ||
                temporalEvaluation?.sequenceEscalationRecommended == true ||
                captionSemantic?.verdict == AiVerdict.UNSAFE)
        ) {
            val conf = maxOf(
                temporalEvaluation?.accumulatedRiskScore?.coerceAtMost(0.95f) ?: 0f,
                captionSemantic?.confidence ?: 0f,
                0.86f
            ).coerceIn(0f, 0.98f)
            return FusedProtectionVerdict(
                verdict = AiVerdict.UNSAFE,
                confidence = conf,
                overrideRule = PolicyOverrideRule.NONE,
                requiresFollowUpRecheck = false,
                evidenceSummary = DecisionEvidenceSummary(
                    speechAct = captionSemantic?.speechAct ?: SpeechActType.SEEKING_MEDIA,
                    primarySignals = signals,
                    policyPrinciple = GaudiyaPolicyPrinciple.SENSE_REGULATION_AND_MODESTY,
                    overrideRule = PolicyOverrideRule.NONE,
                    confidence = conf
                )
            )
        }

        // Rule 3: Unsafe live caption/subtitle metadata alone on video playback -> UNSAFE
        if (captionSemantic?.verdict == AiVerdict.UNSAFE && captionSemantic.confidence >= 0.85f) {
            return FusedProtectionVerdict(
                verdict = AiVerdict.UNSAFE,
                confidence = captionSemantic.confidence,
                overrideRule = PolicyOverrideRule.NONE,
                requiresFollowUpRecheck = false,
                evidenceSummary = DecisionEvidenceSummary(
                    speechAct = captionSemantic.speechAct,
                    primarySignals = signals,
                    policyPrinciple = captionSemantic.policyPrinciple,
                    overrideRule = PolicyOverrideRule.NONE,
                    confidence = captionSemantic.confidence
                )
            )
        }

        // Rule 4: Preserve UNCERTAIN fail-protective state
        if (baseVerdict == AiVerdict.UNCERTAIN || captionSemantic?.verdict == AiVerdict.UNCERTAIN) {
            return FusedProtectionVerdict(
                verdict = AiVerdict.UNCERTAIN,
                confidence = 0.60f,
                overrideRule = PolicyOverrideRule.UNCERTAINTY_FAIL_PROTECTIVE,
                requiresFollowUpRecheck = true,
                evidenceSummary = DecisionEvidenceSummary(
                    speechAct = captionSemantic?.speechAct ?: SpeechActType.NEUTRAL_STATEMENT,
                    primarySignals = signals,
                    policyPrinciple = GaudiyaPolicyPrinciple.CONSERVATIVE_PROTECTION_ON_UNCERTAINTY,
                    overrideRule = PolicyOverrideRule.UNCERTAINTY_FAIL_PROTECTIVE,
                    confidence = 0.60f
                )
            )
        }

        // Rule 5: Confirmed SAFE
        return FusedProtectionVerdict(
            verdict = AiVerdict.SAFE,
            confidence = 0.92f,
            overrideRule = PolicyOverrideRule.NONE,
            requiresFollowUpRecheck = false,
            evidenceSummary = DecisionEvidenceSummary(
                speechAct = captionSemantic?.speechAct ?: SpeechActType.NEUTRAL_STATEMENT,
                primarySignals = if (signals.isEmpty()) listOf("all_modalities_safe") else signals,
                policyPrinciple = captionSemantic?.policyPrinciple ?: GaudiyaPolicyPrinciple.NEUTRAL_NO_ACTION,
                overrideRule = PolicyOverrideRule.NONE,
                confidence = 0.92f
            )
        )
    }
}
