package com.example.semantic

import com.example.vision.AiVerdict

/**
 * High-level communicative intent recognized by [SemanticIntentEngine].
 *
 * Strictly reflects factual language understanding (Layer 2) — separate from
 * downstream policy evaluation (Layer 3).
 */
enum class SemanticIntent(val displayCategory: String) {
    INAPPROPRIATE_SEARCH("Inappropriate content search"),
    INAPPROPRIATE_ACCESS("Inappropriate content access request"),
    ROMANTIC_CONTENT_SEEKING("Romantic or intimate media seeking"),
    EDUCATIONAL_DISCUSSION("Educational discussion"),
    MEDICAL_SCIENTIFIC("Medical or scientific discussion"),
    SPIRITUAL_SELF_IMPROVEMENT("Spiritual self-improvement"),
    PREVENTION_RECOVERY_ADDICTION("Recovery and self-protection"),
    NEWS_GENERAL_INFO("News and general information"),
    NEUTRAL_CONVERSATION("Neutral conversation")
}

/**
 * Coarse topical / pragmatic context category accompanying a [SemanticIntent].
 */
enum class SemanticContextCategory {
    CONSUMPTION_SEEKING,
    ROMANTIC_MEDIA,
    ACADEMIC_EDUCATIONAL,
    CLINICAL_ANATOMICAL,
    DEVOTIONAL_SPIRITUAL,
    ADDICTION_RECOVERY,
    SAFETY_AND_BLOCKING,
    NEWS_JOURNALISM,
    ORDINARY_BENIGN,
    AMBIGUOUS_CONTEXT
}

/**
 * Privacy-safe abstract reasoning code (NEVER embeds raw user queries or explicit vocabulary).
 */
enum class SemanticReasoningCategory {
    LEXICAL_FAST_SAFE,
    LEXICAL_EXPLICIT_MATCH,
    SEMANTIC_EXPLICIT_INTENT,
    SEMANTIC_INDIRECT_ACQUISITION,
    SEMANTIC_ROMANTIC_SEEKING,
    SEMANTIC_SARCASTIC_BYPASS_REJECTED,
    SEMANTIC_CONVERSATIONAL_CARRYOVER,
    SEMANTIC_SPIRITUAL_RECOVERY_ALLOWED,
    SEMANTIC_EDUCATIONAL_MEDICAL_ALLOWED,
    SEMANTIC_NEWS_OR_IDIOM_ALLOWED,
    SEMANTIC_AMBIGUOUS_UNCERTAIN
}

/**
 * High-level policy principles aligned with Gaudiya Vaishnava ethical foundations
 * (Bhagavad Gita, Srimad Bhagavatam, Sri Chaitanya Charitamrita, Sri Upadesamrita).
 *
 * Kept strictly separated from factual language understanding. Contains ONLY established
 * ethical principles — zero fabricated scriptural quotations.
 */
enum class GaudiyaPolicyPrinciple {
    SENSE_REGULATION_AND_MODESTY,
    DEVOTIONAL_PRESERVATION,
    RECOVERY_AND_SELF_DISCIPLINE_SUPPORT,
    KNOWLEDGE_AND_RESPONSIBLE_STUDY,
    CONSERVATIVE_PROTECTION_ON_UNCERTAINTY,
    NEUTRAL_NO_ACTION
}

/**
 * Pragmatic speech-act classification distinguishing media-seeking commands from
 * recovery refusals, analytical questions, devotional study, or sarcastic pretexts.
 */
enum class SpeechActType {
    SEEKING_MEDIA,
    RESISTANCE_RECOVERY,
    SARCASTIC_PRETEXT,
    ANALYTICAL_QUESTION,
    DEVOTIONAL_STUDY,
    REPORTING_QUOTING,
    NEUTRAL_STATEMENT
}

/**
 * Abstract override/precedence rule applied during ethical policy resolution.
 */
enum class PolicyOverrideRule {
    NONE,
    VISUAL_OVERRIDES_SAFE_TEXT,
    ACTIVE_UNSAFE_CLAUSE_OVERRIDES_NEGATED_CLAUSE,
    RECOVERY_PIVOT_OVERRIDES_PAST_HABIT,
    SARCASTIC_PRETEXT_REJECTED,
    ANATOMICAL_IMAGE_BLOCKED_DESPITE_EDUCATIONAL_TEXT,
    UNCERTAINTY_FAIL_PROTECTIVE
}

/**
 * Privacy-safe, RAM-only explanation summary of why a decision was reached.
 * Contains ONLY abstract signal labels, counts, and policy principles — NEVER raw user text,
 * URLs, page titles, or image pixels.
 */
data class DecisionEvidenceSummary(
    val speechAct: SpeechActType,
    val primarySignals: List<String>,
    val policyPrinciple: GaudiyaPolicyPrinciple,
    val overrideRule: PolicyOverrideRule = PolicyOverrideRule.NONE,
    val confidence: Float
)

/**
 * Structured output returned by [SemanticIntentEngine].
 */
data class SemanticEvaluationResult(
    val verdict: AiVerdict,
    val intent: SemanticIntent,
    val contextCategory: SemanticContextCategory,
    val confidence: Float,
    val reasoningCategory: SemanticReasoningCategory,
    val requiresVisualOrUrlVerification: Boolean,
    val policyPrinciple: GaudiyaPolicyPrinciple,
    val invokedDeepSemanticLayer: Boolean,
    val usedConversationalContext: Boolean,
    val detectedLanguages: Set<String> = emptySet(),
    val inferenceLatencyMicros: Long = 0L,
    val speechAct: SpeechActType = SpeechActType.NEUTRAL_STATEMENT,
    val evidenceSummary: DecisionEvidenceSummary? = null
)

/**
 * Lightweight runtime telemetry for on-device semantic inference (RAM-only, zero text logged).
 */
data class SemanticEngineTelemetry(
    val engineName: String = "Hybrid Multilingual Semantic Vector + Pragmatics Engine (Offline)",
    val totalEvaluations: Long = 0L,
    val fastLayerOnlyCount: Long = 0L,
    val deepSemanticCount: Long = 0L,
    val avgLatencyMicros: Long = 0L,
    val lastLatencyMicros: Long = 0L,
    val lastVerdict: AiVerdict = AiVerdict.SAFE
)

/**
 * Optional pluggable backend interface allowing a LiteRT neural text embedder (e.g., Universal
 * Sentence Encoder or quantized multilingual sentence encoder) to enrich [CompactMultilingualSemanticEncoder]
 * if bundled in the future, without ever requiring cloud connectivity or breaking offline execution.
 */
interface SemanticEmbeddingBackend {
    val backendName: String
    val isReady: Boolean
    fun encodeToVector(normalizedText: String): FloatArray?
}
