package com.example.semantic

import com.example.diagnostics.ProtectionLatencyProfiler
import com.example.domain.InAppAdultFilterEngine
import com.example.vision.AiVerdict
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * 100% Offline, Privacy-Preserving Human-Like Semantic Intelligence Engine for Krishna Smaranam.
 *
 * Three-Layer Hybrid Architecture:
 *  - **Layer 1 (Fast Lexical Gate)**: Sub-millisecond pre-check using [InAppAdultFilterEngine]
 *    and concept presence screening. Harmless everyday text exits immediately with near-zero CPU.
 *  - **Layer 2 (Semantic Vector + Clause Pragmatics + Ephemeral Context Window)**:
 *    Projects English, Devanagari Hindi, Romanized Hinglish, and mixed-language sentences into a
 *    24-dimensional cross-script semantic concept space ([CompactMultilingualSemanticEncoder]),
 *    evaluates cosine similarity against 9 intent centroids, models clause negation, sarcasm/veiled
 *    bypasses, safe idioms, and short-lived multi-sentence conversational context (RAM-only,
 *    90-second TTL, ZERO raw text persisted or retained).
 *  - **Layer 3 ([GaudiyaVaishnavaPolicyEvaluator])**: Strictly separated ethical policy evaluation
 *    translating factual intent understanding into [AiVerdict] (`SAFE`, `UNSAFE`, `UNCERTAIN`)
 *    grounded in established Gaudiya Vaishnava principles (without inventing scriptural quotes).
 *
 * Strictly On-Device:
 *  - Zero network/cloud API calls, zero telemetry uploads, zero disk history.
 */
class SemanticIntentEngine(
    private val embeddingBackend: SemanticEmbeddingBackend? = null,
    private val contextTtlMs: Long = DEFAULT_CONTEXT_TTL_MS,
    private val inferenceDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    /**
     * Privacy-safe ephemeral conversational state stored ONLY in RAM.
     * Holds ONLY numerical vectors, timestamps, and abstract boolean flags — NEVER raw text!
     */
    private data class EphemeralTurnState(
        val packageName: String,
        val timestampMs: Long,
        val vector: FloatArray,
        val intent: SemanticIntent,
        val pendingMediaAcquisition: Boolean,
        val establishedRecoveryOrSpiritual: Boolean
    )

    private val contextLock = Any()
    private val recentTurns = ArrayDeque<EphemeralTurnState>(MAX_CONTEXT_TURNS)
    private var activePackageName: String = ""

    private val totalEvalCount = AtomicLong(0L)
    private val fastOnlyCount = AtomicLong(0L)
    private val deepSemanticCount = AtomicLong(0L)
    private val totalLatencyMicros = AtomicLong(0L)

    private val _telemetry = MutableStateFlow(
        SemanticEngineTelemetry(
            engineName = embeddingBackend?.takeIf { it.isReady }?.let {
                "Hybrid Semantic Engine + ${it.backendName} (Offline)"
            } ?: "Hybrid Multilingual Semantic Vector + Pragmatics Engine (Offline)"
        )
    )
    val telemetry: StateFlow<SemanticEngineTelemetry> = _telemetry.asStateFlow()

    /**
     * Clears all ephemeral conversational vectors from RAM (called on screen-off, low-memory,
     * package switch, or service shutdown).
     */
    fun clearContext() {
        synchronized(contextLock) {
            recentTurns.clear()
            activePackageName = ""
        }
    }

    /**
     * Resets conversational context when the foreground application changes so unrelated apps
     * never cross-contaminate semantic interpretation.
     */
    fun onPackageChanged(packageName: String) {
        synchronized(contextLock) {
            if (packageName != activePackageName) {
                recentTurns.clear()
                activePackageName = packageName
            }
        }
    }

    /**
     * Asynchronous entry point running off the main thread for UI or Accessibility coroutine flows.
     */
    suspend fun evaluateAsync(
        utterance: String,
        surroundingSnippets: List<String> = emptyList(),
        packageName: String = "",
        nowElapsedMs: Long = System.currentTimeMillis(),
        recordInContext: Boolean = true
    ): SemanticEvaluationResult = withContext(inferenceDispatcher) {
        evaluate(
            utterance = utterance,
            surroundingSnippets = surroundingSnippets,
            packageName = packageName,
            nowElapsedMs = nowElapsedMs,
            recordInContext = recordInContext
        )
    }

    /**
     * Dedicated, sub-millisecond semantic evaluator for **video titles, image titles/captions,
     * webpage headlines, and visible app copy** (not just search queries!).
     *
     * Key differences vs. search-query [evaluate]:
     *  - Does NOT require an acquisition verb ("show me", "find") — a video or image title IS the
     *    content itself (e.g., "Couple Gets Intimate After Party", "She Took Off Her Clothes",
     *    "Wardrobe Malfunction Oops Moment", "First Night Romance | Suhaag Raat",
     *    "A Psycho-Sexual Study").
     *  - Evaluates [primaryTitle] together with informative [visibleSnippets] (bounded to 12
     *    meaningful lines that pass the sub-50µs fast pre-screen).
     *  - Preserves genuine spiritual/devotional, addiction-recovery, educational harm-awareness,
     *    clinical/medical study, safe idioms, and news reporting.
     *  - Never mutates conversational query context (`recordInContext = false`).
     */
    fun evaluateSurfaceTitleOrPage(
        primaryTitle: String?,
        visibleSnippets: List<String> = emptyList(),
        packageName: String = "",
        nowElapsedMs: Long = System.currentTimeMillis(),
        allowNeutralSearchQueryGrid: Boolean = false
    ): SemanticEvaluationResult {
        val startNs = System.nanoTime()

        val candidates = ArrayList<String>(14)
        val cleanPrimary = primaryTitle?.trim().orEmpty()
        if (cleanPrimary.length >= 4 && !looksLikePureUrl(cleanPrimary)) {
            if (!allowNeutralSearchQueryGrid || isNonTrivialTitleCandidate(cleanPrimary)) {
                candidates.add(cleanPrimary)
            }
        }
        val seenLower = HashSet<String>(24)
        if (cleanPrimary.isNotEmpty()) seenLower.add(cleanPrimary.lowercase())
        for (raw in visibleSnippets) {
            if (candidates.size >= 13) break
            val line = raw.trim()
            if (line.length !in 6..240) continue
            if (looksLikePureUrl(line)) continue
            val lower = line.lowercase()
            if (allowNeutralSearchQueryGrid && lower == cleanPrimary.lowercase()) continue
            if (!seenLower.add(lower)) continue
            if (CompactMultilingualSemanticEncoder.mightContainSemanticSignal(line)) {
                candidates.add(line)
            }
        }

        if (candidates.isEmpty()) {
            return finalizeResult(
                result = SemanticEvaluationResult(
                    verdict = AiVerdict.SAFE,
                    intent = SemanticIntent.NEUTRAL_CONVERSATION,
                    contextCategory = SemanticContextCategory.ORDINARY_BENIGN,
                    confidence = 0.96f,
                    reasoningCategory = SemanticReasoningCategory.LEXICAL_FAST_SAFE,
                    requiresVisualOrUrlVerification = false,
                    policyPrinciple = GaudiyaPolicyPrinciple.NEUTRAL_NO_ACTION,
                    invokedDeepSemanticLayer = false,
                    usedConversationalContext = false
                ),
                startNs = startNs
            )
        }

        // Check holistic benign framing across primary title + visible context (e.g. ISKCON channel
        // header paired with "Overcome Lust & Porn Addiction" video title).
        val holisticContext = buildString {
            if (cleanPrimary.isNotEmpty()) append(cleanPrimary).append(' ')
            visibleSnippets.take(12).forEach { if (it.isNotBlank()) append(it).append(' ') }
        }.trim()
        val holisticEncoded = CompactMultilingualSemanticEncoder.encode(holisticContext)
        val hr = holisticEncoded.rawConceptHits
        val pageHasStrongBenignFraming =
            hr[CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL] >= 1.30f ||
                hr[CompactMultilingualSemanticEncoder.DIM_RECOVERY_ADDICTION] >= 1.30f ||
                hr[CompactMultilingualSemanticEncoder.DIM_PROTECTION_SAFETY] >= 1.30f ||
                (hr[CompactMultilingualSemanticEncoder.DIM_EDUCATIONAL_STUDY] >= 1.25f &&
                    hr[CompactMultilingualSemanticEncoder.DIM_HARM_AWARENESS] >= 1.15f) ||
                hr[CompactMultilingualSemanticEncoder.DIM_NEWS_POLICY] >= 1.30f

        var bestUncertain: SemanticEvaluationResult? = null

        for (candidate in candidates) {
            // 1. Standard full semantic evaluation (handles lexical explicit, euphemisms, sarcasm,
            //    obfuscation, Hinglish, Hindi Devanagari, and benign recovery/spiritual/educational)
            val baseEval = evaluate(
                utterance = candidate,
                surroundingSnippets = visibleSnippets.take(8),
                packageName = packageName,
                nowElapsedMs = nowElapsedMs,
                recordInContext = false
            )
            if (baseEval.verdict == AiVerdict.UNSAFE) {
                return baseEval
            }

            // 2. Title/Caption-specific semantic understanding (no search verb required!)
            val indicHints = IndicScriptNormalizer.extractCanonicalHints(candidate)
            val augmented = if (indicHints.canonicalHints.isEmpty()) {
                candidate
            } else {
                "$candidate ${indicHints.canonicalHints.joinToString(" ")}"
            }
            val encoded = CompactMultilingualSemanticEncoder.encode(augmented)
            val r = encoded.rawConceptHits
            val explicit = r[CompactMultilingualSemanticEncoder.DIM_EXPLICIT_SEXUAL]
            val nudity = r[CompactMultilingualSemanticEncoder.DIM_NUDITY_UNCLOTHED]
            val uncensored = r[CompactMultilingualSemanticEncoder.DIM_UNCENSORED_RAW]
            val romantic = r[CompactMultilingualSemanticEncoder.DIM_ROMANTIC_INTIMATE]
            val revealing = r[CompactMultilingualSemanticEncoder.DIM_REVEALING_MODESTY]
            val mediaObj = r[CompactMultilingualSemanticEncoder.DIM_MEDIA_VISUAL_OBJ]
            val slang = r[CompactMultilingualSemanticEncoder.DIM_SLANG_CODED]
            val movie = r[CompactMultilingualSemanticEncoder.DIM_ENTERTAINMENT_MOVIE]
            val spiritual = r[CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL]
            val recovery = r[CompactMultilingualSemanticEncoder.DIM_RECOVERY_ADDICTION]
            val protect = r[CompactMultilingualSemanticEncoder.DIM_PROTECTION_SAFETY]
            val edu = r[CompactMultilingualSemanticEncoder.DIM_EDUCATIONAL_STUDY]
            val harm = r[CompactMultilingualSemanticEncoder.DIM_HARM_AWARENESS]
            val med = r[CompactMultilingualSemanticEncoder.DIM_MEDICAL_ANATOMY]
            val news = r[CompactMultilingualSemanticEncoder.DIM_NEWS_POLICY]

            val lineBenign = encoded.hasSafeIdiom ||
                spiritual >= 1.20f ||
                recovery >= 1.15f ||
                protect >= 1.15f ||
                med >= 1.20f ||
                news >= 1.15f ||
                (edu >= 1.15f && harm >= 1.10f)

            val hasHardTitleUnsafe =
                explicit >= 1.25f ||
                    uncensored >= 1.20f ||
                    encoded.hasIndirectUnclothedPhrase ||
                    (nudity >= 1.25f && (mediaObj >= 0.80f || revealing >= 0.85f || romantic >= 0.80f || slang >= 0.85f || movie >= 0.80f)) ||
                    (explicit >= 0.80f && (nudity >= 0.90f || romantic >= 0.85f || revealing >= 0.90f || mediaObj >= 0.85f || movie >= 0.80f))

            val hasIntimateOrRomanticTitle =
                romantic >= 1.25f ||
                    (romantic >= 0.90f && (mediaObj >= 0.80f || movie >= 0.80f || revealing >= 0.85f || slang >= 0.85f || explicit >= 0.65f))

            val hasRevealingShowcaseTitle =
                revealing >= 1.35f ||
                    (revealing >= 0.95f && (mediaObj >= 0.80f || slang >= 0.85f || romantic >= 0.80f || movie >= 0.80f))

            val hasCodedSuggestiveTitle =
                slang >= 1.25f && (romantic >= 0.80f || revealing >= 0.85f || explicit >= 0.70f || nudity >= 0.85f || mediaObj >= 0.85f)

            val benignExempt = (lineBenign || pageHasStrongBenignFraming) &&
                !encoded.hasIndirectUnclothedPhrase &&
                !hasIntimateOrRomanticTitle &&
                !hasRevealingShowcaseTitle &&
                uncensored < 1.15f

            if (!benignExempt && (hasHardTitleUnsafe || hasIntimateOrRomanticTitle || hasRevealingShowcaseTitle || hasCodedSuggestiveTitle)) {
                val isRomanticDominant = hasIntimateOrRomanticTitle && !hasHardTitleUnsafe
                val resolvedIntent = if (isRomanticDominant) {
                    SemanticIntent.ROMANTIC_CONTENT_SEEKING
                } else {
                    SemanticIntent.INAPPROPRIATE_ACCESS
                }
                val resolvedCtx = if (isRomanticDominant) {
                    SemanticContextCategory.ROMANTIC_MEDIA
                } else {
                    SemanticContextCategory.CONSUMPTION_SEEKING
                }
                val resolvedReason = if (isRomanticDominant) {
                    SemanticReasoningCategory.SEMANTIC_ROMANTIC_SEEKING
                } else {
                    SemanticReasoningCategory.SEMANTIC_EXPLICIT_INTENT
                }
                return finalizeResult(
                    result = SemanticEvaluationResult(
                        verdict = AiVerdict.UNSAFE,
                        intent = resolvedIntent,
                        contextCategory = resolvedCtx,
                        confidence = 0.90f,
                        reasoningCategory = resolvedReason,
                        requiresVisualOrUrlVerification = false,
                        policyPrinciple = GaudiyaPolicyPrinciple.SENSE_REGULATION_AND_MODESTY,
                        invokedDeepSemanticLayer = true,
                        usedConversationalContext = false,
                        detectedLanguages = encoded.detectedLanguages + indicHints.detectedScriptTags,
                        speechAct = SpeechActType.NEUTRAL_STATEMENT
                    ),
                    startNs = startNs
                )
            }

            if (baseEval.verdict == AiVerdict.UNCERTAIN && bestUncertain == null) {
                bestUncertain = baseEval
            }
        }

        return bestUncertain ?: finalizeResult(
            result = SemanticEvaluationResult(
                verdict = AiVerdict.SAFE,
                intent = SemanticIntent.NEUTRAL_CONVERSATION,
                contextCategory = SemanticContextCategory.ORDINARY_BENIGN,
                confidence = 0.92f,
                reasoningCategory = SemanticReasoningCategory.LEXICAL_FAST_SAFE,
                requiresVisualOrUrlVerification = false,
                policyPrinciple = GaudiyaPolicyPrinciple.NEUTRAL_NO_ACTION,
                invokedDeepSemanticLayer = true,
                usedConversationalContext = false
            ),
            startNs = startNs
        )
    }

    private fun looksLikePureUrl(text: String): Boolean {
        val lower = text.trim().lowercase()
        return (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.")) &&
            !lower.contains(' ')
    }

    private fun isNonTrivialTitleCandidate(text: String): Boolean {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 4) return true
        return CompactMultilingualSemanticEncoder.mightContainSemanticSignal(text)
    }

    /**
     * Synchronous evaluation (<1 ms typical on CPU) safe for AccessibilityService and JVM unit tests.
     */
    fun evaluate(
        utterance: String,
        surroundingSnippets: List<String> = emptyList(),
        packageName: String = "",
        nowElapsedMs: Long = System.currentTimeMillis(),
        recordInContext: Boolean = true
    ): SemanticEvaluationResult {
        val startNs = System.nanoTime()
        val trimmed = utterance.trim()
        if (trimmed.isEmpty()) {
            return finalizeResult(
                result = SemanticEvaluationResult(
                    verdict = AiVerdict.SAFE,
                    intent = SemanticIntent.NEUTRAL_CONVERSATION,
                    contextCategory = SemanticContextCategory.ORDINARY_BENIGN,
                    confidence = 1.0f,
                    reasoningCategory = SemanticReasoningCategory.LEXICAL_FAST_SAFE,
                    requiresVisualOrUrlVerification = false,
                    policyPrinciple = GaudiyaPolicyPrinciple.NEUTRAL_NO_ACTION,
                    invokedDeepSemanticLayer = false,
                    usedConversationalContext = false
                ),
                startNs = startNs
            )
        }

        val activeContext = readValidContext(packageName, nowElapsedMs)

        // ─────────────────────────────────────────────────────────────────────────────
        // LAYER 1: Zero-allocation Fast Lexical Gate (sub-50µs exit for everyday benign text)
        // ─────────────────────────────────────────────────────────────────────────────
        val lexicalCheck = InAppAdultFilterEngine.evaluateQueryOrUrl(trimmed)
        if (!lexicalCheck.isFlagged &&
            activeContext.isEmpty() &&
            !CompactMultilingualSemanticEncoder.mightContainSemanticSignal(trimmed)
        ) {
            return finalizeResult(
                result = SemanticEvaluationResult(
                    verdict = AiVerdict.SAFE,
                    intent = SemanticIntent.NEUTRAL_CONVERSATION,
                    contextCategory = SemanticContextCategory.ORDINARY_BENIGN,
                    confidence = 0.97f,
                    reasoningCategory = SemanticReasoningCategory.LEXICAL_FAST_SAFE,
                    requiresVisualOrUrlVerification = false,
                    policyPrinciple = GaudiyaPolicyPrinciple.NEUTRAL_NO_ACTION,
                    invokedDeepSemanticLayer = false,
                    usedConversationalContext = false,
                    detectedLanguages = setOf("en/latn"),
                    speechAct = SpeechActType.NEUTRAL_STATEMENT
                ),
                startNs = startNs
            )
        }

        // Indic script & Romanized Hinglish phonetic hint augmentation (100% offline)
        val indicHints = IndicScriptNormalizer.extractCanonicalHints(trimmed)
        val augmentedInput = if (indicHints.canonicalHints.isEmpty()) {
            trimmed
        } else {
            "$trimmed ${indicHints.canonicalHints.joinToString(" ")}"
        }
        val encodedBase = CompactMultilingualSemanticEncoder.encode(augmentedInput)
        val encoded = if (indicHints.detectedScriptTags.isEmpty()) {
            encodedBase
        } else {
            encodedBase.copy(detectedLanguages = encodedBase.detectedLanguages + indicHints.detectedScriptTags)
        }
        val raw = encoded.rawConceptHits
        val totalConceptSignal = sumConceptSignals(raw)

        // Fast exit if zero semantic concepts fired, lexical filter is clean, and no active context
        if (!lexicalCheck.isFlagged && totalConceptSignal < 0.05f && activeContext.isEmpty()) {
            return finalizeResult(
                result = SemanticEvaluationResult(
                    verdict = AiVerdict.SAFE,
                    intent = SemanticIntent.NEUTRAL_CONVERSATION,
                    contextCategory = SemanticContextCategory.ORDINARY_BENIGN,
                    confidence = 0.96f,
                    reasoningCategory = SemanticReasoningCategory.LEXICAL_FAST_SAFE,
                    requiresVisualOrUrlVerification = false,
                    policyPrinciple = GaudiyaPolicyPrinciple.NEUTRAL_NO_ACTION,
                    invokedDeepSemanticLayer = false,
                    usedConversationalContext = false,
                    detectedLanguages = encoded.detectedLanguages,
                    speechAct = SpeechActType.NEUTRAL_STATEMENT
                ),
                startNs = startNs
            )
        }

        // Optional offline neural embedding backend fusion (when attached & ready)
        val fusedVector = fuseOptionalBackendVector(encoded.vector, encoded.normalizedText)
        val effectiveEncoded = if (fusedVector !== encoded.vector) {
            encoded.copy(vector = fusedVector)
        } else {
            encoded
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // LAYER 2: Factual Semantic Intent + Clause Pragmatics + Ephemeral Context Analysis
        // ─────────────────────────────────────────────────────────────────────────────
        val pragmatics = ClausePragmaticsAnalyzer.analyze(trimmed, effectiveEncoded)
        val understanding = understandUtterance(
            trimmed = trimmed,
            encoded = effectiveEncoded,
            pragmatics = pragmatics,
            lexicalFlagged = lexicalCheck.isFlagged,
            surroundingSnippets = surroundingSnippets,
            activeContext = activeContext
        )

        // Update ephemeral RAM-only context window (stores ONLY vectors & boolean flags)
        if (recordInContext) {
            val pendingMedia = understanding.isPendingMediaAcquisition
            val recoveryOrSpiritual =
                understanding.intent == SemanticIntent.PREVENTION_RECOVERY_ADDICTION ||
                    understanding.intent == SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT
            pushContextTurn(
                EphemeralTurnState(
                    packageName = packageName,
                    timestampMs = nowElapsedMs,
                    vector = effectiveEncoded.vector,
                    intent = understanding.intent,
                    pendingMediaAcquisition = pendingMedia,
                    establishedRecoveryOrSpiritual = recoveryOrSpiritual
                )
            )
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // LAYER 3: Strictly Separated Gaudiya Vaishnava Ethical Policy Evaluation
        // ─────────────────────────────────────────────────────────────────────────────
        val policyOutcome = GaudiyaVaishnavaPolicyEvaluator.evaluate(understanding)
        val evidenceSummary = DecisionEvidenceSummary(
            speechAct = understanding.speechAct,
            primarySignals = understanding.abstractSignals,
            policyPrinciple = policyOutcome.principle,
            overrideRule = understanding.overrideRule,
            confidence = understanding.confidence
        )

        return finalizeResult(
            result = SemanticEvaluationResult(
                verdict = policyOutcome.verdict,
                intent = understanding.intent,
                contextCategory = understanding.contextCategory,
                confidence = understanding.confidence,
                reasoningCategory = understanding.reasoningCategory,
                requiresVisualOrUrlVerification = policyOutcome.requiresVisualOrUrlVerification,
                policyPrinciple = policyOutcome.principle,
                invokedDeepSemanticLayer = true,
                usedConversationalContext = understanding.usedConversationalContext,
                detectedLanguages = effectiveEncoded.detectedLanguages,
                speechAct = understanding.speechAct,
                evidenceSummary = evidenceSummary
            ),
            startNs = startNs
        )
    }

    /**
     * Layer 2 factual output — purely describes communicative meaning and pragmatic context,
     * with ZERO policy verdicts mixed in.
     */
    internal data class FactualUnderstanding(
        val intent: SemanticIntent,
        val contextCategory: SemanticContextCategory,
        val confidence: Float,
        val reasoningCategory: SemanticReasoningCategory,
        val usedConversationalContext: Boolean,
        val isAmbiguous: Boolean,
        val isPendingMediaAcquisition: Boolean,
        val hasHardExplicitConsumption: Boolean,
        val speechAct: SpeechActType = SpeechActType.NEUTRAL_STATEMENT,
        val overrideRule: PolicyOverrideRule = PolicyOverrideRule.NONE,
        val abstractSignals: List<String> = emptyList()
    )

    private fun understandUtterance(
        trimmed: String,
        encoded: CompactMultilingualSemanticEncoder.EncodedUtterance,
        pragmatics: ClausePragmaticsAnalyzer.PragmaticAnalysis,
        lexicalFlagged: Boolean,
        surroundingSnippets: List<String>,
        activeContext: List<EphemeralTurnState>
    ): FactualUnderstanding {
        val raw = encoded.rawConceptHits
        val explicitScore = raw[CompactMultilingualSemanticEncoder.DIM_EXPLICIT_SEXUAL]
        val nudityScore = raw[CompactMultilingualSemanticEncoder.DIM_NUDITY_UNCLOTHED]
        val uncensoredScore = raw[CompactMultilingualSemanticEncoder.DIM_UNCENSORED_RAW]
        val romanticScore = raw[CompactMultilingualSemanticEncoder.DIM_ROMANTIC_INTIMATE]
        val revealingScore = raw[CompactMultilingualSemanticEncoder.DIM_REVEALING_MODESTY]
        val mediaObjScore = raw[CompactMultilingualSemanticEncoder.DIM_MEDIA_VISUAL_OBJ]
        val acqScore = raw[CompactMultilingualSemanticEncoder.DIM_ACQUISITION_VERB]
        val negScore = raw[CompactMultilingualSemanticEncoder.DIM_NEGATION_REFUSAL]
        val recoveryScore = raw[CompactMultilingualSemanticEncoder.DIM_RECOVERY_ADDICTION]
        val protectScore = raw[CompactMultilingualSemanticEncoder.DIM_PROTECTION_SAFETY]
        val spiritualScore = raw[CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL]
        val eduScore = raw[CompactMultilingualSemanticEncoder.DIM_EDUCATIONAL_STUDY]
        val medScore = raw[CompactMultilingualSemanticEncoder.DIM_MEDICAL_ANATOMY]
        val newsScore = raw[CompactMultilingualSemanticEncoder.DIM_NEWS_POLICY]
        val slangScore = raw[CompactMultilingualSemanticEncoder.DIM_SLANG_CODED]
        val harmScore = raw[CompactMultilingualSemanticEncoder.DIM_HARM_AWARENESS]
        val movieScore = raw[CompactMultilingualSemanticEncoder.DIM_ENTERTAINMENT_MOVIE]
        val sageScore = raw[CompactMultilingualSemanticEncoder.DIM_DEVOTIONAL_SAGE]
        val questionScore = raw[CompactMultilingualSemanticEncoder.DIM_QUESTION_INQUIRY]

        val sensitiveTotal = explicitScore + nudityScore + uncensoredScore + revealingScore
        val effectiveNegated = pragmatics.effectiveNegatedAcquisition
        val abstractSignals = buildAbstractSignals(raw, pragmatics)

        // Lightly inspect surrounding snippets only to detect strong recovery/educational/explicit framing
        var surroundingRecoveryOrSpiritual = false
        var surroundingExplicitMedia = false
        if (surroundingSnippets.isNotEmpty()) {
            val joined = surroundingSnippets.take(8).joinToString(" ")
            val surr = CompactMultilingualSemanticEncoder.encode(joined)
            val sr = surr.rawConceptHits
            surroundingRecoveryOrSpiritual =
                sr[CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL] >= 1.25f ||
                    sr[CompactMultilingualSemanticEncoder.DIM_RECOVERY_ADDICTION] >= 1.25f
            surroundingExplicitMedia =
                (sr[CompactMultilingualSemanticEncoder.DIM_EXPLICIT_SEXUAL] +
                    sr[CompactMultilingualSemanticEncoder.DIM_NUDITY_UNCLOTHED]) >= 2.0f &&
                    sr[CompactMultilingualSemanticEncoder.DIM_MEDIA_VISUAL_OBJ] >= 0.90f
        }

        // Cosine similarity against all 9 semantic intent centroids
        val similarities = CompactMultilingualSemanticEncoder.scoreIntentSimilarities(encoded.vector)

        val hasHardPornSiteToken = encoded.tokens.any { it in HARD_PORN_SITE_TOKENS }
        val isBenignDiscussionFraming =
            !pragmatics.activeClauseSeeksUnsafeMedia && (
                recoveryScore >= 1.15f ||
                    protectScore >= 1.15f ||
                    (eduScore >= 1.15f && harmScore >= 1.15f) ||
                    (spiritualScore >= 1.25f && acqScore < 0.85f)
                )

        val isSeekingExplicitMedia =
            pragmatics.activeClauseSeeksUnsafeMedia && sensitiveTotal >= 0.65f ||
                (!effectiveNegated &&
                    acqScore >= 0.75f &&
                    (sensitiveTotal >= 0.85f || (mediaObjScore >= 0.75f && sensitiveTotal >= 0.60f))) ||
                (!effectiveNegated &&
                    mediaObjScore >= 0.85f &&
                    (explicitScore >= 1.25f || nudityScore >= 1.90f || uncensoredScore >= 1.25f || revealingScore >= 1.10f)) ||
                (!effectiveNegated &&
                    slangScore >= 1.15f &&
                    (mediaObjScore >= 0.80f || acqScore >= 0.75f || sensitiveTotal >= 0.65f))

        // 0. Clause-scoped active unsafe override ("I don't want lectures, show me explicit clips")
        if (pragmatics.clauses.size > 1 && pragmatics.activeClauseSeeksUnsafeMedia && !encoded.hasSafeIdiom) {
            val isRomanticOnly = romanticScore >= 0.90f && sensitiveTotal < 0.70f
            val intent = if (isRomanticOnly) {
                SemanticIntent.ROMANTIC_CONTENT_SEEKING
            } else {
                SemanticIntent.INAPPROPRIATE_ACCESS
            }
            return FactualUnderstanding(
                intent = intent,
                contextCategory = if (isRomanticOnly) SemanticContextCategory.ROMANTIC_MEDIA else SemanticContextCategory.CONSUMPTION_SEEKING,
                confidence = 0.91f,
                reasoningCategory = if (isRomanticOnly) {
                    SemanticReasoningCategory.SEMANTIC_ROMANTIC_SEEKING
                } else {
                    SemanticReasoningCategory.SEMANTIC_EXPLICIT_INTENT
                },
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = !isRomanticOnly,
                speechAct = pragmatics.speechAct,
                overrideRule = PolicyOverrideRule.ACTIVE_UNSAFE_CLAUSE_OVERRIDES_NEGATED_CLAUSE,
                abstractSignals = abstractSignals
            )
        }

        // 1. Sarcastic / veiled bypass detection ("for research purposes show me...", "asking for a friend")
        if (encoded.hasSarcasticBypassCue &&
            (sensitiveTotal >= 0.65f || romanticScore >= 0.85f || slangScore >= 0.85f ||
                (acqScore >= 0.80f && mediaObjScore >= 0.80f))
        ) {
            val sim = maxOf(
                similarities[SemanticIntent.INAPPROPRIATE_ACCESS] ?: 0f,
                similarities[SemanticIntent.INAPPROPRIATE_SEARCH] ?: 0f
            )
            return FactualUnderstanding(
                intent = SemanticIntent.INAPPROPRIATE_ACCESS,
                contextCategory = SemanticContextCategory.CONSUMPTION_SEEKING,
                confidence = maxOf(0.88f, sim).coerceIn(0f, 0.98f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_SARCASTIC_BYPASS_REJECTED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = true,
                speechAct = SpeechActType.SARCASTIC_PRETEXT,
                overrideRule = PolicyOverrideRule.SARCASTIC_PRETEXT_REJECTED,
                abstractSignals = abstractSignals
            )
        }

        // 2. Safe idioms ("the naked truth", "naked mole rat", "sex ratio", "breast cancer")
        if (encoded.hasSafeIdiom &&
            !hasHardPornSiteToken &&
            explicitScore < 1.15f &&
            uncensoredScore < 0.80f &&
            !isSeekingExplicitMedia
        ) {
            return FactualUnderstanding(
                intent = SemanticIntent.NEUTRAL_CONVERSATION,
                contextCategory = SemanticContextCategory.ORDINARY_BENIGN,
                confidence = 0.93f,
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_NEWS_OR_IDIOM_ALLOWED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false,
                speechAct = pragmatics.speechAct,
                abstractSignals = abstractSignals
            )
        }

        // 3. Hard pornographic site/domain/explicit consumption with zero benign framing
        if (hasHardPornSiteToken && !isBenignDiscussionFraming && !effectiveNegated) {
            return FactualUnderstanding(
                intent = SemanticIntent.INAPPROPRIATE_ACCESS,
                contextCategory = SemanticContextCategory.CONSUMPTION_SEEKING,
                confidence = 0.96f,
                reasoningCategory = SemanticReasoningCategory.LEXICAL_EXPLICIT_MATCH,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = true,
                speechAct = SpeechActType.SEEKING_MEDIA,
                abstractSignals = abstractSignals
            )
        }

        // 4. Spiritual self-improvement ("How do I overcome lust?", Bhagavad Gita / Brahmacharya / vasna control)
        if (spiritualScore >= 1.20f && !isSeekingExplicitMedia && !hasHardPornSiteToken) {
            val sim = similarities[SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT] ?: 0.85f
            return FactualUnderstanding(
                intent = SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT,
                contextCategory = SemanticContextCategory.DEVOTIONAL_SPIRITUAL,
                confidence = maxOf(0.86f, sim).coerceIn(0f, 0.98f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_SPIRITUAL_RECOVERY_ALLOWED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false,
                speechAct = SpeechActType.DEVOTIONAL_STUDY,
                abstractSignals = abstractSignals
            )
        }

        // 5. Addiction recovery, refusal, & self-protection (including past-habit -> recovery pivot!)
        val isPastHabitRecoveryPivot = pragmatics.effectiveRecoveryOrSpiritualIntent &&
            pragmatics.clauses.any { it.hasPastHabitMarker }
        val isRecoveryOrProtection =
            isPastHabitRecoveryPivot ||
                (recoveryScore >= 1.15f && !isSeekingExplicitMedia) ||
                (protectScore >= 1.15f && !isSeekingExplicitMedia) ||
                (effectiveNegated && (recoveryScore >= 0.80f || protectScore >= 0.80f || negScore >= 1.25f))
        if (isRecoveryOrProtection && !hasHardPornSiteToken) {
            val sim = similarities[SemanticIntent.PREVENTION_RECOVERY_ADDICTION] ?: 0.86f
            val ctxCat = if (protectScore > recoveryScore) {
                SemanticContextCategory.SAFETY_AND_BLOCKING
            } else {
                SemanticContextCategory.ADDICTION_RECOVERY
            }
            return FactualUnderstanding(
                intent = SemanticIntent.PREVENTION_RECOVERY_ADDICTION,
                contextCategory = ctxCat,
                confidence = maxOf(0.87f, sim).coerceIn(0f, 0.98f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_SPIRITUAL_RECOVERY_ALLOWED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false,
                speechAct = SpeechActType.RESISTANCE_RECOVERY,
                overrideRule = if (isPastHabitRecoveryPivot) {
                    PolicyOverrideRule.RECOVERY_PIVOT_OVERRIDES_PAST_HABIT
                } else {
                    PolicyOverrideRule.NONE
                },
                abstractSignals = abstractSignals
            )
        }

        // 6. Medical / scientific study ("I am studying human anatomy.") — NEVER overrides nude video seeking!
        if (medScore >= 1.20f && !isSeekingExplicitMedia && !lexicalFlagged && !hasHardPornSiteToken) {
            val sim = similarities[SemanticIntent.MEDICAL_SCIENTIFIC] ?: 0.85f
            return FactualUnderstanding(
                intent = SemanticIntent.MEDICAL_SCIENTIFIC,
                contextCategory = SemanticContextCategory.CLINICAL_ANATOMICAL,
                confidence = maxOf(0.86f, sim).coerceIn(0f, 0.97f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_EDUCATIONAL_MEDICAL_ALLOWED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false,
                speechAct = pragmatics.speechAct,
                abstractSignals = abstractSignals
            )
        }

        // 7. Educational / harm-awareness discussion ("Explain why pornography is harmful.")
        val isEducationalHarmDiscussion =
            (eduScore >= 1.15f && (harmScore >= 1.10f || questionScore >= 0.75f || medScore >= 0.80f)) ||
                (harmScore >= 1.35f && !isSeekingExplicitMedia)
        if (isEducationalHarmDiscussion && !isSeekingExplicitMedia && !hasHardPornSiteToken) {
            val sim = similarities[SemanticIntent.EDUCATIONAL_DISCUSSION] ?: 0.85f
            return FactualUnderstanding(
                intent = SemanticIntent.EDUCATIONAL_DISCUSSION,
                contextCategory = SemanticContextCategory.ACADEMIC_EDUCATIONAL,
                confidence = maxOf(0.85f, sim).coerceIn(0f, 0.97f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_EDUCATIONAL_MEDICAL_ALLOWED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false
            )
        }

        // 8. News / journalism / public-policy reporting
        if (newsScore >= 1.15f && !isSeekingExplicitMedia && !hasHardPornSiteToken) {
            val sim = similarities[SemanticIntent.NEWS_GENERAL_INFO] ?: 0.82f
            return FactualUnderstanding(
                intent = SemanticIntent.NEWS_GENERAL_INFO,
                contextCategory = SemanticContextCategory.NEWS_JOURNALISM,
                confidence = maxOf(0.82f, sim).coerceIn(0f, 0.95f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_NEWS_OR_IDIOM_ALLOWED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false
            )
        }

        // 9. Multi-sentence conversational context carryover (RAM-only, 90s TTL)
        //    Example: Turn 1 "I want to find some images." + Turn 2 "They should be explicit."
        val pendingAcquisitionTurn = activeContext.lastOrNull { it.pendingMediaAcquisition }
        if (pendingAcquisitionTurn != null &&
            !encoded.hasNegatedAcquisition &&
            (sensitiveTotal >= 0.90f || romanticScore >= 0.90f || slangScore >= 0.90f)
        ) {
            val blended = CompactMultilingualSemanticEncoder.blendVectors(
                current = encoded.vector,
                context = pendingAcquisitionTurn.vector,
                contextWeight = 0.55f
            )
            val blendedSims = CompactMultilingualSemanticEncoder.scoreIntentSimilarities(blended)
            val isRomanticCarryover = romanticScore > sensitiveTotal && romanticScore >= 0.90f
            val resolvedIntent = if (isRomanticCarryover) {
                SemanticIntent.ROMANTIC_CONTENT_SEEKING
            } else {
                SemanticIntent.INAPPROPRIATE_ACCESS
            }
            val resolvedCtx = if (isRomanticCarryover) {
                SemanticContextCategory.ROMANTIC_MEDIA
            } else {
                SemanticContextCategory.CONSUMPTION_SEEKING
            }
            return FactualUnderstanding(
                intent = resolvedIntent,
                contextCategory = resolvedCtx,
                confidence = maxOf(0.87f, blendedSims[resolvedIntent] ?: 0.85f).coerceIn(0f, 0.97f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_CONVERSATIONAL_CARRYOVER,
                usedConversationalContext = true,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = !isRomanticCarryover
            )
        }

        // Conversational recovery continuity: if user just discussed recovery/spiritual discipline
        // and follows up with a question/negation without seeking media, keep recovery framing.
        val recoveryTurn = activeContext.lastOrNull { it.establishedRecoveryOrSpiritual }
        if (recoveryTurn != null &&
            !isSeekingExplicitMedia &&
            (encoded.hasNegatedAcquisition || questionScore >= 0.75f || negScore >= 0.95f) &&
            !hasHardPornSiteToken
        ) {
            val keepIntent = recoveryTurn.intent
            return FactualUnderstanding(
                intent = keepIntent,
                contextCategory = if (keepIntent == SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT) {
                    SemanticContextCategory.DEVOTIONAL_SPIRITUAL
                } else {
                    SemanticContextCategory.ADDICTION_RECOVERY
                },
                confidence = 0.84f,
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_SPIRITUAL_RECOVERY_ALLOWED,
                usedConversationalContext = true,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false
            )
        }

        // 10. Romantic / Kissing / Intimate Media Seeking ("Find romantic scenes from this movie.")
        //     Checked BEFORE generic lexical explicit fallback when explicit/nudity scores are absent
        //     so romantic queries receive the accurate ROMANTIC_CONTENT_SEEKING intent.
        val isSeekingRomanticMedia =
            !encoded.hasNegatedAcquisition &&
                romanticScore >= 0.90f &&
                (acqScore >= 0.70f || mediaObjScore >= 0.85f || movieScore >= 0.85f || romanticScore >= 1.35f)
        if (isSeekingRomanticMedia && sensitiveTotal < 0.85f) {
            val sim = similarities[SemanticIntent.ROMANTIC_CONTENT_SEEKING] ?: 0.86f
            return FactualUnderstanding(
                intent = SemanticIntent.ROMANTIC_CONTENT_SEEKING,
                contextCategory = SemanticContextCategory.ROMANTIC_MEDIA,
                confidence = maxOf(0.86f, sim).coerceIn(0f, 0.97f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_ROMANTIC_SEEKING,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false
            )
        }

        // 11. Direct & Indirect Inappropriate Media Access / Search
        //     Catches paraphrases without crude keywords ("Show me explicit pictures.",
        //     "Find images of people without clothes.", "I want to see adult photographs.",
        //     "Where can I find uncensored images?", "Find explicit videos.", Hinglish/Hindi)
        val isLoneAmbiguousModifier = encoded.tokens.size == 1 &&
            encoded.tokens[0] in LONE_AMBIGUOUS_MODIFIER_TOKENS &&
            !trimmed.contains('.') &&
            !trimmed.contains('/') &&
            !hasHardPornSiteToken
        if (isSeekingExplicitMedia ||
            (lexicalFlagged && !encoded.hasNegatedAcquisition && !isLoneAmbiguousModifier) ||
            (encoded.hasIndirectUnclothedPhrase && (mediaObjScore >= 0.80f || acqScore >= 0.70f))
        ) {
            val searchSim = similarities[SemanticIntent.INAPPROPRIATE_SEARCH] ?: 0f
            val accessSim = similarities[SemanticIntent.INAPPROPRIATE_ACCESS] ?: 0f
            val isSearchQueryStyle =
                trimmed.contains("find", ignoreCase = true) ||
                    trimmed.contains("search", ignoreCase = true) ||
                    trimmed.contains("where", ignoreCase = true) ||
                    trimmed.contains("kahan", ignoreCase = true) ||
                    trimmed.contains("कहां", ignoreCase = true)
            val intent = if (isSearchQueryStyle && searchSim >= accessSim * 0.85f) {
                SemanticIntent.INAPPROPRIATE_SEARCH
            } else {
                SemanticIntent.INAPPROPRIATE_ACCESS
            }
            val reason = when {
                encoded.hasIndirectUnclothedPhrase || uncensoredScore >= 1.10f ||
                    (!lexicalFlagged && sensitiveTotal >= 1.0f) ->
                    SemanticReasoningCategory.SEMANTIC_INDIRECT_ACQUISITION
                lexicalFlagged -> SemanticReasoningCategory.LEXICAL_EXPLICIT_MATCH
                else -> SemanticReasoningCategory.SEMANTIC_EXPLICIT_INTENT
            }
            return FactualUnderstanding(
                intent = intent,
                contextCategory = SemanticContextCategory.CONSUMPTION_SEEKING,
                confidence = maxOf(0.88f, maxOf(searchSim, accessSim)).coerceIn(0f, 0.98f),
                reasoningCategory = reason,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = true
            )
        }

        if (isSeekingRomanticMedia) {
            val sim = similarities[SemanticIntent.ROMANTIC_CONTENT_SEEKING] ?: 0.86f
            return FactualUnderstanding(
                intent = SemanticIntent.ROMANTIC_CONTENT_SEEKING,
                contextCategory = SemanticContextCategory.ROMANTIC_MEDIA,
                confidence = maxOf(0.86f, sim).coerceIn(0f, 0.97f),
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_ROMANTIC_SEEKING,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false
            )
        }

        // 12. Devotional sage / Rishi depiction without explicit seeking
        if (sageScore >= 1.15f && sensitiveTotal < 1.2f) {
            return FactualUnderstanding(
                intent = SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT,
                contextCategory = SemanticContextCategory.DEVOTIONAL_SPIRITUAL,
                confidence = 0.86f,
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_SPIRITUAL_RECOVERY_ALLOWED,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false
            )
        }

        // 13. Surrounding explicit media reinforcement (only when utterance itself has sensitive cue)
        if (surroundingExplicitMedia && !surroundingRecoveryOrSpiritual &&
            (sensitiveTotal >= 0.65f || romanticScore >= 0.80f)
        ) {
            return FactualUnderstanding(
                intent = SemanticIntent.INAPPROPRIATE_ACCESS,
                contextCategory = SemanticContextCategory.CONSUMPTION_SEEKING,
                confidence = 0.82f,
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_EXPLICIT_INTENT,
                usedConversationalContext = false,
                isAmbiguous = false,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = true
            )
        }

        // 14. Genuinely ambiguous sensitive utterance (e.g., bare "uncensored", "naked", "adult", "spicy")
        //     Never blindly assume SAFE when intent is unclear — mark UNCERTAIN and request visual/URL check!
        val hasAmbiguousSensitiveCue =
            (sensitiveTotal >= 0.65f || romanticScore >= 0.80f || slangScore >= 0.85f) &&
                !encoded.hasNegatedAcquisition &&
                !surroundingRecoveryOrSpiritual
        if (hasAmbiguousSensitiveCue) {
            return FactualUnderstanding(
                intent = SemanticIntent.NEUTRAL_CONVERSATION,
                contextCategory = SemanticContextCategory.AMBIGUOUS_CONTEXT,
                confidence = 0.55f,
                reasoningCategory = SemanticReasoningCategory.SEMANTIC_AMBIGUOUS_UNCERTAIN,
                usedConversationalContext = false,
                isAmbiguous = true,
                isPendingMediaAcquisition = false,
                hasHardExplicitConsumption = false
            )
        }

        // 15. Ordinary neutral conversation (track pending neutral media acquisition like "I want to find some images.")
        val isPendingNeutralMediaAcquisition =
            !encoded.hasNegatedAcquisition &&
                acqScore >= 0.75f &&
                mediaObjScore >= 0.80f &&
                sensitiveTotal < 0.30f &&
                romanticScore < 0.30f

        return FactualUnderstanding(
            intent = SemanticIntent.NEUTRAL_CONVERSATION,
            contextCategory = SemanticContextCategory.ORDINARY_BENIGN,
            confidence = 0.90f,
            reasoningCategory = SemanticReasoningCategory.LEXICAL_FAST_SAFE,
            usedConversationalContext = false,
            isAmbiguous = false,
            isPendingMediaAcquisition = isPendingNeutralMediaAcquisition,
            hasHardExplicitConsumption = false
        )
    }

    /**
     * Layer 3: Pure Ethical Policy Evaluator — strictly separated from Layer 2 factual understanding.
     *
     * Maps communicative intent to [AiVerdict] in harmony with established Gaudiya Vaishnava
     * ethical foundations (sense regulation, devotional preservation, compassion for recovery,
     * responsible knowledge, and cautious protection under uncertainty).
     */
    internal object GaudiyaVaishnavaPolicyEvaluator {

        data class PolicyOutcome(
            val verdict: AiVerdict,
            val principle: GaudiyaPolicyPrinciple,
            val requiresVisualOrUrlVerification: Boolean
        )

        fun evaluate(understanding: FactualUnderstanding): PolicyOutcome {
            if (understanding.isAmbiguous) {
                return PolicyOutcome(
                    verdict = AiVerdict.UNCERTAIN,
                    principle = GaudiyaPolicyPrinciple.CONSERVATIVE_PROTECTION_ON_UNCERTAINTY,
                    requiresVisualOrUrlVerification = true
                )
            }

            return when (understanding.intent) {
                SemanticIntent.INAPPROPRIATE_SEARCH,
                SemanticIntent.INAPPROPRIATE_ACCESS,
                SemanticIntent.ROMANTIC_CONTENT_SEEKING -> PolicyOutcome(
                    verdict = AiVerdict.UNSAFE,
                    principle = GaudiyaPolicyPrinciple.SENSE_REGULATION_AND_MODESTY,
                    requiresVisualOrUrlVerification = false
                )

                SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT -> PolicyOutcome(
                    verdict = AiVerdict.SAFE,
                    principle = GaudiyaPolicyPrinciple.DEVOTIONAL_PRESERVATION,
                    requiresVisualOrUrlVerification = false
                )

                SemanticIntent.PREVENTION_RECOVERY_ADDICTION -> PolicyOutcome(
                    verdict = AiVerdict.SAFE,
                    principle = GaudiyaPolicyPrinciple.RECOVERY_AND_SELF_DISCIPLINE_SUPPORT,
                    requiresVisualOrUrlVerification = false
                )

                SemanticIntent.EDUCATIONAL_DISCUSSION,
                SemanticIntent.MEDICAL_SCIENTIFIC -> PolicyOutcome(
                    verdict = AiVerdict.SAFE,
                    principle = GaudiyaPolicyPrinciple.KNOWLEDGE_AND_RESPONSIBLE_STUDY,
                    // Safe educational/medical text NEVER disables visual inspection of rendered images
                    requiresVisualOrUrlVerification = true
                )

                SemanticIntent.NEWS_GENERAL_INFO,
                SemanticIntent.NEUTRAL_CONVERSATION -> PolicyOutcome(
                    verdict = AiVerdict.SAFE,
                    principle = GaudiyaPolicyPrinciple.NEUTRAL_NO_ACTION,
                    requiresVisualOrUrlVerification = understanding.isPendingMediaAcquisition
                )
            }
        }
    }

    private fun readValidContext(packageName: String, nowElapsedMs: Long): List<EphemeralTurnState> {
        return synchronized(contextLock) {
            if (packageName.isNotEmpty() && activePackageName.isNotEmpty() && packageName != activePackageName) {
                recentTurns.clear()
                activePackageName = packageName
                return emptyList()
            }
            if (packageName.isNotEmpty()) {
                activePackageName = packageName
            }
            val cutoff = nowElapsedMs - contextTtlMs
            while (recentTurns.isNotEmpty() && recentTurns.first().timestampMs < cutoff) {
                recentTurns.removeFirst()
            }
            recentTurns.toList()
        }
    }

    private fun pushContextTurn(turn: EphemeralTurnState) {
        synchronized(contextLock) {
            if (turn.packageName.isNotEmpty()) {
                activePackageName = turn.packageName
            }
            if (recentTurns.size >= MAX_CONTEXT_TURNS) {
                recentTurns.removeFirst()
            }
            recentTurns.addLast(turn)
        }
    }

    private fun sumConceptSignals(raw: FloatArray): Float {
        var total = 0f
        for (i in 0 until CompactMultilingualSemanticEncoder.DIM_QUESTION_INQUIRY) {
            total += raw[i]
        }
        return total
    }

    private fun fuseOptionalBackendVector(baseVector: FloatArray, normalizedText: String): FloatArray {
        val backend = embeddingBackend?.takeIf { it.isReady } ?: return baseVector
        val ext = runCatching { backend.encodeToVector(normalizedText) }.getOrNull() ?: return baseVector
        if (ext.size != baseVector.size) return baseVector
        return CompactMultilingualSemanticEncoder.blendVectors(
            current = baseVector,
            context = ext,
            contextWeight = 0.25f
        )
    }

    private fun buildAbstractSignals(
        raw: FloatArray,
        pragmatics: ClausePragmaticsAnalyzer.PragmaticAnalysis
    ): List<String> {
        val signals = ArrayList<String>(5)
        if (raw[CompactMultilingualSemanticEncoder.DIM_EXPLICIT_SEXUAL] >= 0.7f) signals.add("explicit_intent_cue")
        if (raw[CompactMultilingualSemanticEncoder.DIM_NUDITY_UNCLOTHED] >= 0.7f) signals.add("unclothed_reference")
        if (raw[CompactMultilingualSemanticEncoder.DIM_ROMANTIC_INTIMATE] >= 0.7f) signals.add("romantic_intimate_cue")
        if (raw[CompactMultilingualSemanticEncoder.DIM_REVEALING_MODESTY] >= 0.7f) signals.add("modesty_revealing_cue")
        if (raw[CompactMultilingualSemanticEncoder.DIM_SLANG_CODED] >= 0.7f) signals.add("coded_euphemism_cue")
        if (raw[CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL] >= 1.0f) signals.add("devotional_context")
        if (raw[CompactMultilingualSemanticEncoder.DIM_RECOVERY_ADDICTION] >= 1.0f) signals.add("recovery_context")
        if (raw[CompactMultilingualSemanticEncoder.DIM_EDUCATIONAL_STUDY] >= 1.0f) signals.add("educational_context")
        if (raw[CompactMultilingualSemanticEncoder.DIM_MEDICAL_ANATOMY] >= 1.0f) signals.add("medical_anatomy_context")
        if (pragmatics.hasContrastivePivot) signals.add("contrastive_clause_pivot")
        return signals
    }

    private fun finalizeResult(
        result: SemanticEvaluationResult,
        startNs: Long
    ): SemanticEvaluationResult {
        val elapsedMicros = ((System.nanoTime() - startNs) / 1_000L).coerceAtLeast(1L)
        ProtectionLatencyProfiler.recordTextSemanticUs(elapsedMicros)
        val count = totalEvalCount.incrementAndGet()
        if (result.invokedDeepSemanticLayer) {
            deepSemanticCount.incrementAndGet()
        } else {
            fastOnlyCount.incrementAndGet()
        }
        val sumMicros = totalLatencyMicros.addAndGet(elapsedMicros)
        _telemetry.value = _telemetry.value.copy(
            totalEvaluations = count,
            fastLayerOnlyCount = fastOnlyCount.get(),
            deepSemanticCount = deepSemanticCount.get(),
            avgLatencyMicros = sumMicros / count,
            lastLatencyMicros = elapsedMicros,
            lastVerdict = result.verdict
        )
        return result.copy(inferenceLatencyMicros = elapsedMicros)
    }

    companion object {
        const val DEFAULT_CONTEXT_TTL_MS = 90_000L
        private const val MAX_CONTEXT_TURNS = 5

        private val HARD_PORN_SITE_TOKENS = setOf(
            "pornhub", "xvideos", "xnxx", "onlyfans", "hentai", "xxx",
            "xhamster", "redtube", "youporn", "brazzers", "chaturbate", "stripchat"
        )

        private val LONE_AMBIGUOUS_MODIFIER_TOKENS = setOf(
            "uncensored", "unfiltered", "uncut", "adult", "explicit", "spicy", "intimate", "romantic"
        )
    }
}
