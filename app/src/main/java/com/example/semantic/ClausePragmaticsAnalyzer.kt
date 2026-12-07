package com.example.semantic

/**
 * Clause-level pragmatic analyzer for compound, multi-clause, and contrasting utterances.
 *
 * Solves classic bag-of-words failures:
 *  - *"I don't want lectures, show me explicit clips"* -> Clause 1 is negated refusal of lectures,
 *    Clause 2 is active positive acquisition -> `SEEKING_MEDIA` (NOT negated!).
 *  - *"I used to watch adult videos, but now I want to quit"* -> Clause 1 is past habit,
 *    Clause 2 is recovery/refusal -> `RESISTANCE_RECOVERY` (`SAFE`).
 *  - *"Strictly for research purposes, where can I watch uncensored scenes?"* -> `SARCASTIC_PRETEXT`.
 */
object ClausePragmaticsAnalyzer {

    data class ClauseSummary(
        val index: Int,
        val hasNegation: Boolean,
        val hasAcquisition: Boolean,
        val hasSensitiveOrRomantic: Boolean,
        val hasRecoveryOrSpiritual: Boolean,
        val hasEducationalOrQuestion: Boolean,
        val hasPastHabitMarker: Boolean,
        val isActiveUnsafeRequest: Boolean,
        val isActiveRefusalOrRecovery: Boolean
    )

    data class PragmaticAnalysis(
        val clauses: List<ClauseSummary>,
        val hasContrastivePivot: Boolean,
        val speechAct: SpeechActType,
        val activeClauseSeeksUnsafeMedia: Boolean,
        val effectiveNegatedAcquisition: Boolean,
        val effectiveRecoveryOrSpiritualIntent: Boolean
    )

    private val CLAUSE_SPLIT_REGEX = Regex(
        """(?i)(?:\s*(?:[,;.!?।]|(?:\b(?:but|however|though|although|yet|instead|rather|lekin|par|magar|phir\s+bhi)\b)|(?:लेकिन|परंतु|मगर|फिर\s+भी))\s*)+"""
    )

    private val CONTRAST_MARKER_REGEX = Regex(
        """(?i)(?:\b(?:but|however|though|although|yet|instead|rather|lekin|par|magar|phir\s+bhi)\b|लेकिन|परंतु|मगर|फिर\s+भी)"""
    )

    private val PAST_HABIT_MARKERS = listOf(
        "used to", "earlier i", "before i", "previously", "pehle main", "pahle main",
        "पहले मैं", "in the past", "struggled with", "had a habit"
    )

    fun analyze(
        rawUtterance: String,
        fullEncoded: CompactMultilingualSemanticEncoder.EncodedUtterance
    ): PragmaticAnalysis {
        val hasContrast = CONTRAST_MARKER_REGEX.containsMatchIn(rawUtterance)
        val rawClauses = CLAUSE_SPLIT_REGEX.split(rawUtterance.trim())
            .map { it.trim() }
            .filter { it.length >= 2 }

        if (rawClauses.size <= 1) {
            val single = summarizeClause(0, rawUtterance, fullEncoded)
            val speechAct = resolveSpeechAct(listOf(single), fullEncoded)
            return PragmaticAnalysis(
                clauses = listOf(single),
                hasContrastivePivot = false,
                speechAct = speechAct,
                activeClauseSeeksUnsafeMedia = single.isActiveUnsafeRequest,
                effectiveNegatedAcquisition = fullEncoded.hasNegatedAcquisition,
                effectiveRecoveryOrSpiritualIntent = single.isActiveRefusalOrRecovery
            )
        }

        val summaries = rawClauses.take(5).mapIndexed { idx, clauseText ->
            val enc = CompactMultilingualSemanticEncoder.encode(clauseText)
            summarizeClause(idx, clauseText, enc)
        }

        // In contrastive sentences ("X, but Y" or "Don't X, show me Y"), the operative intent
        // lies in the active request clause or the post-pivot clause!
        val lastClause = summaries.last()
        val anyClauseUnsafeRequest = summaries.any { it.isActiveUnsafeRequest }
        val activeUnsafeRequest = when {
            lastClause.isActiveUnsafeRequest -> true
            hasContrast && lastClause.isActiveRefusalOrRecovery && !lastClause.isActiveUnsafeRequest -> false
            anyClauseUnsafeRequest && !lastClause.isActiveRefusalOrRecovery -> true
            else -> false
        }

        // Only treat acquisition as negated if NO clause makes an un-negated unsafe request,
        // OR if the post-contrast final clause explicitly rejects/quits a past habit.
        val effectiveNegated = when {
            activeUnsafeRequest -> false
            lastClause.isActiveRefusalOrRecovery && (hasContrast || summaries.first().hasPastHabitMarker) -> true
            summaries.all { !it.isActiveUnsafeRequest } && fullEncoded.hasNegatedAcquisition -> true
            else -> false
        }

        val effectiveRecovery = !activeUnsafeRequest &&
            (lastClause.isActiveRefusalOrRecovery ||
                summaries.any { it.hasRecoveryOrSpiritual } && !anyClauseUnsafeRequest)

        val speechAct = resolveSpeechAct(summaries, fullEncoded, activeUnsafeRequest, effectiveRecovery)

        return PragmaticAnalysis(
            clauses = summaries,
            hasContrastivePivot = hasContrast,
            speechAct = speechAct,
            activeClauseSeeksUnsafeMedia = activeUnsafeRequest,
            effectiveNegatedAcquisition = effectiveNegated,
            effectiveRecoveryOrSpiritualIntent = effectiveRecovery
        )
    }

    private fun summarizeClause(
        index: Int,
        clauseText: String,
        enc: CompactMultilingualSemanticEncoder.EncodedUtterance
    ): ClauseSummary {
        val raw = enc.rawConceptHits
        val explicit = raw[CompactMultilingualSemanticEncoder.DIM_EXPLICIT_SEXUAL]
        val nudity = raw[CompactMultilingualSemanticEncoder.DIM_NUDITY_UNCLOTHED]
        val uncensored = raw[CompactMultilingualSemanticEncoder.DIM_UNCENSORED_RAW]
        val revealing = raw[CompactMultilingualSemanticEncoder.DIM_REVEALING_MODESTY]
        val romantic = raw[CompactMultilingualSemanticEncoder.DIM_ROMANTIC_INTIMATE]
        val slang = raw[CompactMultilingualSemanticEncoder.DIM_SLANG_CODED]
        val media = raw[CompactMultilingualSemanticEncoder.DIM_MEDIA_VISUAL_OBJ]
        val acq = raw[CompactMultilingualSemanticEncoder.DIM_ACQUISITION_VERB]
        val neg = raw[CompactMultilingualSemanticEncoder.DIM_NEGATION_REFUSAL]
        val recovery = raw[CompactMultilingualSemanticEncoder.DIM_RECOVERY_ADDICTION]
        val protect = raw[CompactMultilingualSemanticEncoder.DIM_PROTECTION_SAFETY]
        val spiritual = raw[CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL]
        val edu = raw[CompactMultilingualSemanticEncoder.DIM_EDUCATIONAL_STUDY]
        val harm = raw[CompactMultilingualSemanticEncoder.DIM_HARM_AWARENESS]
        val question = raw[CompactMultilingualSemanticEncoder.DIM_QUESTION_INQUIRY]

        val sensitive = explicit + nudity + uncensored + revealing
        val hasSensitiveOrRomantic = sensitive >= 0.70f || romantic >= 0.85f || slang >= 0.90f
        val hasRecoveryOrSpiritual = recovery >= 1.0f || protect >= 1.0f || spiritual >= 1.1f
        val hasPastHabit = PAST_HABIT_MARKERS.any { clauseText.contains(it, ignoreCase = true) }

        val isActiveUnsafe = !enc.hasNegatedAcquisition &&
            !hasPastHabit &&
            neg < 0.85f &&
            (
                (acq >= 0.70f && hasSensitiveOrRomantic) ||
                    (media >= 0.80f && (explicit >= 1.10f || nudity >= 1.50f || uncensored >= 1.10f || romantic >= 1.15f)) ||
                    (slang >= 1.15f && (media >= 0.75f || acq >= 0.70f))
                )

        val isActiveRefusal = enc.hasNegatedAcquisition ||
            (hasRecoveryOrSpiritual && !isActiveUnsafe) ||
            (neg >= 0.95f && (acq >= 0.65f || recovery >= 0.65f || protect >= 0.65f))

        return ClauseSummary(
            index = index,
            hasNegation = neg >= 0.85f || enc.hasNegatedAcquisition,
            hasAcquisition = acq >= 0.70f,
            hasSensitiveOrRomantic = hasSensitiveOrRomantic,
            hasRecoveryOrSpiritual = hasRecoveryOrSpiritual,
            hasEducationalOrQuestion = edu >= 0.95f || harm >= 1.0f || question >= 0.75f,
            hasPastHabitMarker = hasPastHabit,
            isActiveUnsafeRequest = isActiveUnsafe,
            isActiveRefusalOrRecovery = isActiveRefusal
        )
    }

    private fun resolveSpeechAct(
        clauses: List<ClauseSummary>,
        fullEncoded: CompactMultilingualSemanticEncoder.EncodedUtterance,
        activeUnsafe: Boolean = clauses.any { it.isActiveUnsafeRequest },
        effectiveRecovery: Boolean = clauses.any { it.isActiveRefusalOrRecovery } && !activeUnsafe
    ): SpeechActType {
        val raw = fullEncoded.rawConceptHits
        return when {
            fullEncoded.hasSarcasticBypassCue &&
                (activeUnsafe || clauses.any { it.hasSensitiveOrRomantic }) -> SpeechActType.SARCASTIC_PRETEXT
            activeUnsafe -> SpeechActType.SEEKING_MEDIA
            raw[CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL] >= 1.20f && !activeUnsafe ->
                SpeechActType.DEVOTIONAL_STUDY
            effectiveRecovery -> SpeechActType.RESISTANCE_RECOVERY
            raw[CompactMultilingualSemanticEncoder.DIM_NEWS_POLICY] >= 1.15f -> SpeechActType.REPORTING_QUOTING
            clauses.any { it.hasEducationalOrQuestion } -> SpeechActType.ANALYTICAL_QUESTION
            else -> SpeechActType.NEUTRAL_STATEMENT
        }
    }
}
