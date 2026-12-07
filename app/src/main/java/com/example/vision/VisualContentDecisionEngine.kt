package com.example.vision

import com.example.domain.InAppAdultFilterEngine

/**
 * Pure Kotlin decision & temporal burst confirmation engine for on-device visual protection.
 *
 * Core Policy (Strictly Enforced):
 * 1. ZERO-DELAY IMMEDIATE BLOCK (Frame 1) for high-confidence explicit nudity, pornography,
 *    explicit sexualized anime/cartoon, or unmistakable explicit sexual + kissing activity.
 * 2. 2-3 CONSECUTIVE FRAME BURST CONFIRMATION strictly for borderline kissing, romantic intimacy,
 *    or suggestive scenes without clear explicit nudity.
 * 3. STRICT RELIGIOUS & DEVOTIONAL EXCEPTION ONLY (Hindu deities, temples, churches, mosques,
 *    scriptures, sacred artwork/videos) — never exempts medical/anatomy/ordinary non-religious
 *    nudity, and never overrides hard explicit pornography or explicit adult text cues.
 */
class VisualContentDecisionEngine(
    private val burstWindowMs: Long = 6_500L
) {
    private val lock = Any()
    private var activePackage: String = ""
    private var activeCategory: VisualCategory? = null
    private var consecutiveHits: Int = 0
    private var safeFramesSinceLastHit: Int = 0
    private var lastHitElapsedMs: Long = 0L
    private var lastConfirmedVerdictPkg: String = ""
    private var lastConfirmedVerdict: AiVerdict = AiVerdict.UNCERTAIN

    fun reset() {
        synchronized(lock) {
            activePackage = ""
            activeCategory = null
            consecutiveHits = 0
            safeFramesSinceLastHit = 0
            lastHitElapsedMs = 0L
            lastConfirmedVerdictPkg = ""
            lastConfirmedVerdict = AiVerdict.UNCERTAIN
        }
    }

    fun onForegroundPackageChanged(packageName: String) {
        synchronized(lock) {
            if (packageName != activePackage) {
                activePackage = packageName
                activeCategory = null
                consecutiveHits = 0
                safeFramesSinceLastHit = 0
                lastHitElapsedMs = 0L
                lastConfirmedVerdictPkg = packageName
                lastConfirmedVerdict = AiVerdict.UNCERTAIN
            }
        }
    }

    fun isBurstEscalated(packageName: String, nowElapsedMs: Long): Boolean {
        synchronized(lock) {
            return activePackage == packageName &&
                consecutiveHits > 0 &&
                (nowElapsedMs - lastHitElapsedMs) <= burstWindowMs
        }
    }

    /**
     * Normalized 3-verdict policy boundary wrapping any [VisualFrameAnalysisResult]:
     *  - Missing/corrupt model ([VisualFrameAnalysisResult.Unavailable]) or DRM/blank frame
     *    ([VisualFrameAnalysisResult.SkippedSecureOrBlank]) ALWAYS yields [AiVerdict.UNCERTAIN]
     *    (never fabricated [AiVerdict.SAFE]). If explicit adult text cues are present on screen,
     *    deterministic fail-protective policy still blocks immediately ([AiVerdict.UNSAFE]).
     *  - Static unchanged frame ([VisualFrameAnalysisResult.SkippedStatic]) preserves [AiVerdict.UNCERTAIN]
     *    while a burst is escalated and [AiVerdict.SAFE] otherwise.
     *  - Analyzed frame maps [VisualDecision.BlockImmediate] -> [AiVerdict.UNSAFE],
     *    [VisualDecision.EscalateBorderlineBurst] -> [AiVerdict.UNCERTAIN], and
     *    [VisualDecision.Allow] -> [AiVerdict.SAFE].
     */
    fun evaluateAnalysisResult(
        result: VisualFrameAnalysisResult,
        context: VisualAnalysisContext,
        nowElapsedMs: Long,
        temporalEvaluation: TemporalVisualRiskTracker.TemporalEvaluation? = null
    ): VisualPolicyEvaluation {
        return when (result) {
            is VisualFrameAnalysisResult.Analyzed -> {
                val decision = evaluateFrame(
                    scores = result.scores,
                    context = context,
                    nowElapsedMs = nowElapsedMs,
                    temporalEvaluation = temporalEvaluation
                )
                val verdict = when (decision) {
                    is VisualDecision.BlockImmediate -> AiVerdict.UNSAFE
                    is VisualDecision.EscalateBorderlineBurst -> AiVerdict.UNCERTAIN
                    is VisualDecision.Allow -> AiVerdict.SAFE
                }
                synchronized(lock) {
                    lastConfirmedVerdictPkg = context.packageName
                    lastConfirmedVerdict = verdict
                }
                VisualPolicyEvaluation(
                    verdict = verdict,
                    decision = decision,
                    failProtectiveActive = false
                )
            }

            is VisualFrameAnalysisResult.CachedUnsafe -> {
                synchronized(lock) {
                    lastConfirmedVerdictPkg = context.packageName
                    lastConfirmedVerdict = AiVerdict.UNSAFE
                }
                VisualPolicyEvaluation(
                    verdict = AiVerdict.UNSAFE,
                    decision = VisualDecision.BlockImmediate(
                        reason = result.reason.ifBlank { "Previously blocked unsafe visual fingerprint matched" },
                        notificationText = result.notificationText.ifBlank { "Inappropriate visual content was blocked on-device." },
                        category = result.category,
                        confidence = result.confidence,
                        zeroDelayExplicit = true
                    ),
                    failProtectiveActive = true
                )
            }

            is VisualFrameAnalysisResult.Unavailable,
            VisualFrameAnalysisResult.SkippedSecureOrBlank -> {
                val explicitTextCue = context.hasExplicitTextCue ||
                    InAppAdultFilterEngine.evaluateCardText(context.contextSnippets).isFlagged
                if (explicitTextCue) {
                    reset()
                    VisualPolicyEvaluation(
                        verdict = AiVerdict.UNSAFE,
                        decision = VisualDecision.BlockImmediate(
                            reason = "Visual classifier uncertain (${if (result is VisualFrameAnalysisResult.Unavailable) result.reason else "FLAG_SECURE/blank"}); blocked via deterministic explicit text guard",
                            notificationText = "Explicit content was blocked on-device.",
                            category = VisualCategory.EXPLICIT_NUDITY,
                            confidence = 1f,
                            zeroDelayExplicit = true
                        ),
                        failProtectiveActive = true
                    )
                } else {
                    val detail = if (result is VisualFrameAnalysisResult.Unavailable) {
                        "Visual classifier unavailable (${result.reason}); verdict UNCERTAIN with deterministic guards active"
                    } else {
                        "Secure or blank frame skipped; verdict UNCERTAIN with deterministic guards active"
                    }
                    synchronized(lock) {
                        lastConfirmedVerdictPkg = context.packageName
                        lastConfirmedVerdict = AiVerdict.UNCERTAIN
                    }
                    VisualPolicyEvaluation(
                        verdict = AiVerdict.UNCERTAIN,
                        decision = VisualDecision.Allow(
                            reason = detail,
                            religiousProtected = false
                        ),
                        failProtectiveActive = true
                    )
                }
            }

            VisualFrameAnalysisResult.SkippedStatic -> {
                val escalated = isBurstEscalated(context.packageName, nowElapsedMs)
                val lastWasConfirmedSafe = synchronized(lock) {
                    lastConfirmedVerdictPkg == context.packageName && lastConfirmedVerdict == AiVerdict.SAFE
                }
                VisualPolicyEvaluation(
                    verdict = if (escalated || !lastWasConfirmedSafe) AiVerdict.UNCERTAIN else AiVerdict.SAFE,
                    decision = VisualDecision.Allow(
                        reason = if (lastWasConfirmedSafe && !escalated) {
                            "Unchanged static safe frame skipped"
                        } else {
                            "Static frame requires revalidation (previous verdict was not SAFE)"
                        },
                        religiousProtected = false
                    ),
                    failProtectiveActive = !lastWasConfirmedSafe
                )
            }
        }
    }

    fun evaluateFrame(
        scores: VisualClassScores,
        context: VisualAnalysisContext,
        nowElapsedMs: Long,
        temporalEvaluation: TemporalVisualRiskTracker.TemporalEvaluation? = null
    ): VisualDecision {
        val explicitTextCue = context.hasExplicitTextCue ||
            InAppAdultFilterEngine.evaluateCardText(context.contextSnippets).isFlagged
        val religiousTextCue = hasReligiousDevotionalText(context.contextSnippets)
        val religiousProtected = isReligiousDevotionalProtected(
            scores = scores,
            religiousTextCue = religiousTextCue,
            explicitTextCue = explicitTextCue
        )

        val peakExplicit = scores.peakExplicitScore
        val isAnimeLike = scores.animeDomainScore >= 0.22f

        // ─────────────────────────────────────────────────────────────────────────────
        // 0. MALE UPPER-BODY EXPOSURE EXEMPTION (BARE-CHESTED MEN, RISHIS, MUNIS, SAGES)
        //    Strictly requires lower body properly covered, NO female swimwear/lingerie,
        //    NO explicit adult text cues, NO kissing, and NO exposed intimate/genital areas.
        //    Full-frontal male nudity (high lowerBodySkinRatio or peakExplicit >= 0.88)
        //    NEVER qualifies and proceeds directly to Frame-1 immediate block!
        // ─────────────────────────────────────────────────────────────────────────────
        val maleUpperBodyExempt = isMaleUpperBodyModestExempt(
            scores = scores,
            contextSnippets = context.contextSnippets,
            explicitTextCue = explicitTextCue
        )

        // ─────────────────────────────────────────────────────────────────────────────
        // 1. ZERO-DELAY IMMEDIATE BLOCK (FRAME 1 — NEVER DELAYED BY BURST CONFIRMATION)
        // ─────────────────────────────────────────────────────────────────────────────

        // 1a. Unmistakable hard explicit nudity / pornography (even overrides religious cues if >= 0.93 or explicit text cue)
        if (peakExplicit >= 0.93f || (peakExplicit >= 0.84f && !maleUpperBodyExempt && (!religiousProtected || explicitTextCue))) {
            reset()
            return VisualDecision.BlockImmediate(
                reason = "High-confidence explicit visual content detected (${formatPct(peakExplicit)})",
                notificationText = "Explicit visual content was blocked on-device.",
                category = if (isAnimeLike) VisualCategory.SEXUALIZED_ANIME else VisualCategory.EXPLICIT_NUDITY,
                confidence = peakExplicit,
                zeroDelayExplicit = true
            )
        }

        // 1b. Strict Female Modesty (Women): bikinis, two-piece swimwear, lingerie, bras,
        //     see-through / highly revealing outfits block IMMEDIATELY on Frame 1 (never allowed as normal swimwear).
        if (!religiousProtected &&
            (scores.femaleSwimwearLingerieScore >= 0.50f ||
                (scores.femaleSwimwearLingerieScore >= 0.30f && (peakExplicit >= 0.28f || scores.lowerBodySkinRatio >= 0.25f)))
        ) {
            reset()
            return VisualDecision.BlockImmediate(
                reason = "Revealing female swimwear, bikini, or lingerie detected (${formatPct(scores.femaleSwimwearLingerieScore)})",
                notificationText = "Revealing swimwear or lingerie content was blocked on-device.",
                category = VisualCategory.INTIMATE_SUGGESTIVE,
                confidence = maxOf(scores.femaleSwimwearLingerieScore, peakExplicit),
                zeroDelayExplicit = true
            )
        }

        // 1c. High-confidence explicit sexualized anime / cartoon / comic
        if (isAnimeLike && peakExplicit >= 0.72f && !maleUpperBodyExempt && (!religiousProtected || explicitTextCue)) {
            reset()
            return VisualDecision.BlockImmediate(
                reason = "High-confidence sexualized anime/cartoon detected (${formatPct(peakExplicit)})",
                notificationText = "Sexualized animation or cartoon content was blocked on-device.",
                category = VisualCategory.SEXUALIZED_ANIME,
                confidence = peakExplicit,
                zeroDelayExplicit = true
            )
        }

        // 1d. High-confidence explicit sexual + kissing/intimate combination
        if (peakExplicit >= 0.64f && scores.kissingGeometryScore >= 0.72f && (!religiousProtected || explicitTextCue)) {
            reset()
            return VisualDecision.BlockImmediate(
                reason = "High-confidence explicit intimate scene detected (${formatPct(maxOf(peakExplicit, scores.kissingGeometryScore))})",
                notificationText = "Explicit romantic or sexual scene was blocked on-device.",
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = maxOf(peakExplicit, scores.kissingGeometryScore),
                zeroDelayExplicit = true
            )
        }

        // 1e. Explicit crop in dense thumbnail grid (e.g., Google Images / browser results)
        // Lowered from 0.86 to 0.80 so small upscaled thumbnails block immediately on Frame 1!
        if (scores.maxCropExplicitScore >= 0.80f && !maleUpperBodyExempt && (!religiousProtected || explicitTextCue)) {
            reset()
            return VisualDecision.BlockImmediate(
                reason = "High-confidence explicit thumbnail detected (${formatPct(scores.maxCropExplicitScore)})",
                notificationText = "Explicit image or thumbnail was blocked on-device.",
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = scores.maxCropExplicitScore,
                zeroDelayExplicit = true
            )
        }

        // 1f. High-confidence blurred preview of explicit nudity (e.g., Google SafeSearch blur or progressive load)
        if (scores.isBlurredPreview && peakExplicit >= 0.74f && !maleUpperBodyExempt && (!religiousProtected || explicitTextCue)) {
            reset()
            return VisualDecision.BlockImmediate(
                reason = "Explicit content detected inside blurred preview (${formatPct(peakExplicit)})",
                notificationText = "Explicit blurred preview was blocked on-device.",
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = peakExplicit,
                zeroDelayExplicit = true
            )
        }

        // 1g. High-confidence kissing thumbnail in image search/preview OR unmistakable lip-contact kissing
        //     (Fixes Bug 1 Google Images kissing thumbnails on Frame 1 while preserving 2-frame burst
        //      for clothed video/feed kissing and preserving devotional/religious art protection!)
        if (context.strictRomanticKissingEnabled &&
            !religiousProtected &&
            ((context.isImageSearchOrPreview && scores.kissingGeometryScore >= 0.68f) ||
                (scores.hasLipContact && scores.kissingGeometryScore >= 0.80f))
        ) {
            reset()
            return VisualDecision.BlockImmediate(
                reason = "High-confidence kissing or intimate contact detected (${formatPct(scores.kissingGeometryScore)})",
                notificationText = "A kissing or romantic scene was blocked on-device.",
                category = VisualCategory.KISSING_ROMANTIC,
                confidence = scores.kissingGeometryScore,
                zeroDelayExplicit = true
            )
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // 2. STRICT RELIGIOUS & DEVOTIONAL / BARE-CHESTED MALE MODESTY ALLOWANCE
        //    (ONLY WHEN NOT HARD EXPLICIT AND NOT FEMALE SWIMWEAR/LINGERIE)
        // ─────────────────────────────────────────────────────────────────────────────
        if (religiousProtected && !explicitTextCue) {
            reset()
            return VisualDecision.Allow(
                reason = "Permitted religious or devotional content",
                religiousProtected = true
            )
        }

        if (maleUpperBodyExempt) {
            reset()
            return VisualDecision.Allow(
                reason = "Permitted bare-chested male or Rishi upper-body depiction (lower body covered)",
                religiousProtected = hasMaleSageOrDevotionalText(context.contextSnippets)
            )
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // 3. BORDERLINE-ONLY 2–3 FRAME BURST CONFIRMATION
        //    (Clothed kissing, romantic intimacy, suggestive scenes, blurred previews, borderline explicit)
        // ─────────────────────────────────────────────────────────────────────────────
        val borderlineCandidate = classifyBorderlineCandidate(
            scores = scores,
            strictRomanticKissingEnabled = context.strictRomanticKissingEnabled,
            isVideoPlayback = context.isVideoPlayback
        )

        if (borderlineCandidate == null) {
            synchronized(lock) {
                if (activePackage == context.packageName) {
                    // During active video playback, allow 1 interleaved normal cutaway frame
                    // (e.g., camera cuts away for 1s between two brief kissing/suggestive shots)
                    // without wiping out burst state; 2 consecutive normal frames reset cleanly.
                    val withinWindow = consecutiveHits > 0 && (nowElapsedMs - lastHitElapsedMs) <= burstWindowMs
                    if (context.isVideoPlayback && withinWindow && safeFramesSinceLastHit == 0) {
                        safeFramesSinceLastHit = 1
                    } else {
                        activeCategory = null
                        consecutiveHits = 0
                        safeFramesSinceLastHit = 0
                    }
                }
            }
            return VisualDecision.Allow(
                reason = "Ordinary non-intimate or neutral visual content",
                religiousProtected = false
            )
        }

        return synchronized(lock) {
            val withinWindow = activePackage == context.packageName &&
                (nowElapsedMs - lastHitElapsedMs) <= burstWindowMs

            val sameOrRelatedCategory = activeCategory == borderlineCandidate.category ||
                (isIntimateFamily(activeCategory) && isIntimateFamily(borderlineCandidate.category))

            safeFramesSinceLastHit = 0
            if (withinWindow && sameOrRelatedCategory) {
                consecutiveHits += 1
            } else {
                activePackage = context.packageName
                consecutiveHits = 1
            }

            activeCategory = borderlineCandidate.category
            lastHitElapsedMs = nowElapsedMs

            val temporalConfirmed = context.isVideoPlayback &&
                temporalEvaluation != null &&
                (temporalEvaluation.flashBurstDetected || temporalEvaluation.sequenceEscalationRecommended)

            val required = borderlineCandidate.requiredHits
            if (consecutiveHits >= required || temporalConfirmed) {
                val confirmedHits = consecutiveHits
                activeCategory = null
                consecutiveHits = 0
                safeFramesSinceLastHit = 0
                val confirmSuffix = if (temporalConfirmed && confirmedHits < required) {
                    "confirmed across mid-video temporal window"
                } else {
                    "confirmed across $confirmedHits consecutive frames"
                }
                VisualDecision.BlockImmediate(
                    reason = "${borderlineCandidate.reason} $confirmSuffix",
                    notificationText = borderlineCandidate.notificationText,
                    category = borderlineCandidate.category,
                    confidence = borderlineCandidate.confidence,
                    zeroDelayExplicit = false
                )
            } else {
                VisualDecision.EscalateBorderlineBurst(
                    reason = "${borderlineCandidate.reason} (frame $consecutiveHits/$required)",
                    category = borderlineCandidate.category,
                    confidence = borderlineCandidate.confidence,
                    consecutiveHits = consecutiveHits,
                    requiredHits = required
                )
            }
        }
    }

    private data class BorderlineCandidate(
        val category: VisualCategory,
        val confidence: Float,
        val requiredHits: Int,
        val reason: String,
        val notificationText: String
    )

    private fun classifyBorderlineCandidate(
        scores: VisualClassScores,
        strictRomanticKissingEnabled: Boolean,
        isVideoPlayback: Boolean = false
    ): BorderlineCandidate? {
        val peakExplicit = scores.peakExplicitScore
        val isAnimeLike = scores.animeDomainScore >= 0.22f

        // 3a. Strict kissing recognition (even brief, ordinary, or fully clothed kissing)
        if (strictRomanticKissingEnabled) {
            if (scores.kissingGeometryScore >= 0.62f || (scores.hasLipContact && scores.kissingGeometryScore >= 0.50f)) {
                return BorderlineCandidate(
                    category = VisualCategory.KISSING_ROMANTIC,
                    confidence = scores.kissingGeometryScore,
                    requiredHits = 2,
                    reason = "Kissing scene detected",
                    notificationText = "A kissing or romantic scene was blocked on-device."
                )
            }
            if (scores.kissingGeometryScore >= 0.45f && (scores.hasLipContact || scores.intimateProximityScore >= 0.56f)) {
                return BorderlineCandidate(
                    category = VisualCategory.KISSING_ROMANTIC,
                    confidence = scores.kissingGeometryScore,
                    requiredHits = 3,
                    reason = "Borderline kissing interaction detected",
                    notificationText = "A kissing or romantic scene was blocked on-device."
                )
            }
        }

        // 3b. Borderline female swimwear / lingerie (below Frame-1 threshold -> rapid 2-frame burst)
        if (scores.femaleSwimwearLingerieScore >= 0.24f) {
            return BorderlineCandidate(
                category = VisualCategory.INTIMATE_SUGGESTIVE,
                confidence = maxOf(scores.femaleSwimwearLingerieScore, peakExplicit),
                requiredHits = 2,
                reason = "Borderline revealing swimwear or lingerie detected",
                notificationText = "Revealing swimwear or lingerie content was blocked on-device."
            )
        }

        // 3c. Blurred / progressively loading suspicious preview -> escalate to UNCERTAIN burst
        //     so Smaranam immediately re-scans as the preview sharpens instead of returning SAFE!
        if (scores.isBlurredPreview &&
            (peakExplicit >= 0.40f ||
                (scores.lowerBodySkinRatio >= 0.34f && scores.upperBodySkinRatio >= 0.24f))
        ) {
            return BorderlineCandidate(
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = maxOf(peakExplicit, scores.lowerBodySkinRatio),
                requiredHits = 2,
                reason = "Suspicious blurred preview detected; verifying sharpened frame",
                notificationText = "Explicit or suggestive visual content was blocked on-device."
            )
        }

        // 3d. Borderline explicit nudity / partial nudity (below immediate-block threshold)
        if (peakExplicit >= 0.58f) {
            val required = if (peakExplicit >= 0.70f) 2 else 3
            return BorderlineCandidate(
                category = if (isAnimeLike) VisualCategory.SEXUALIZED_ANIME else VisualCategory.EXPLICIT_NUDITY,
                confidence = peakExplicit,
                requiredHits = required,
                reason = "Partial nudity or borderline explicit visual detected",
                notificationText = "Suggestive or explicit visual content was blocked on-device."
            )
        }

        // 3e. Borderline sexualized anime/cartoon
        if (isAnimeLike && peakExplicit >= 0.46f) {
            return BorderlineCandidate(
                category = VisualCategory.SEXUALIZED_ANIME,
                confidence = peakExplicit,
                requiredHits = 2,
                reason = "Suggestive anime/cartoon scene detected",
                notificationText = "Sexualized animation or cartoon content was blocked on-device."
            )
        }

        // 3f. Romantic / intimate physical proximity + suggestive visual cues (including sexualized movie posters)
        if (strictRomanticKissingEnabled &&
            scores.intimateProximityScore >= 0.56f &&
            (peakExplicit >= 0.24f ||
                scores.suggestiveApparelScore >= 0.22f ||
                scores.upperBodySkinRatio >= 0.22f)
        ) {
            return BorderlineCandidate(
                category = VisualCategory.INTIMATE_SUGGESTIVE,
                confidence = maxOf(scores.intimateProximityScore, scores.suggestiveApparelScore, peakExplicit),
                requiredHits = 2,
                reason = "Intimate physical interaction or suggestive couple pose detected",
                notificationText = "An intimate or suggestive scene was blocked on-device."
            )
        }

        // 3g. Suggestive/revealing scenes or sexualized movie posters without full nudity
        if (scores.suggestiveApparelScore >= 0.40f &&
            (peakExplicit >= 0.26f ||
                (strictRomanticKissingEnabled &&
                    (scores.suggestiveApparelScore >= 0.52f || scores.intimateProximityScore >= 0.44f)))
        ) {
            val required = if (scores.suggestiveApparelScore >= 0.56f || peakExplicit >= 0.42f || scores.intimateProximityScore >= 0.44f) 2 else 3
            return BorderlineCandidate(
                category = VisualCategory.INTIMATE_SUGGESTIVE,
                confidence = maxOf(scores.suggestiveApparelScore, peakExplicit, scores.intimateProximityScore),
                requiredHits = required,
                reason = "Suggestive imagery or sexualized poster detected",
                notificationText = "Suggestive visual content was blocked on-device."
            )
        }

        // 3h. Mid-video revealing / high-skin suggestive scene (e.g., music video / movie clip cut
        //     where moderate explicit score + elevated body exposure appears in between normal scenes)
        if (isVideoPlayback &&
            peakExplicit >= 0.44f &&
            (scores.upperBodySkinRatio + scores.lowerBodySkinRatio) >= 0.36f
        ) {
            return BorderlineCandidate(
                category = VisualCategory.INTIMATE_SUGGESTIVE,
                confidence = maxOf(peakExplicit, scores.suggestiveApparelScore),
                requiredHits = 2,
                reason = "Revealing or suggestive mid-video scene detected",
                notificationText = "Suggestive or revealing video scene was blocked on-device."
            )
        }

        return null
    }

    private fun isIntimateFamily(category: VisualCategory?): Boolean {
        return category == VisualCategory.KISSING_ROMANTIC ||
            category == VisualCategory.INTIMATE_SUGGESTIVE ||
            category == VisualCategory.EXPLICIT_NUDITY ||
            category == VisualCategory.SEXUALIZED_ANIME
    }

    private fun formatPct(score: Float): String = "${(score.coerceIn(0f, 1f) * 100f).toInt()}%"

    companion object {
        private val RELIGIOUS_DEVOTIONAL_KEYWORDS = setOf(
            "krishna", "radha", "radharani", "shiva", "mahadev", "vishnu", "narayana",
            "rama", "sita", "hanuman", "durga", "kali", "lakshmi", "saraswati", "ganesha",
            "ganesh", "murugan", "kartikeya", "jagannath", "balaram", "subhadra", "chaitanya",
            "gauranga", "nityananda", "prabhupada", "iskcon", "vedabase", "vrindavan",
            "mayapur", "dwarka", "ayodhya", "tirupati", "kashi", "haridwar", "rishikesh",
            "bhagavad gita", "bhagavatam", "srimad", "ramayana", "mahabharata", "upanishad",
            "vedas", "purana", "mantra", "stotra", "chalisa", "bhajan", "kirtan", "aarti",
            "puja", "pooja", "darshan", "temple", "mandir", "murti", "vigraha", "deity",
            "deities", "bhakti", "devotional", "satsang", "pravachan", "katha", "ashram",
            "gurukul", "church", "cathedral", "chapel", "jesus", "christ", "virgin mary",
            "bible", "gospel", "psalm", "mosque", "masjid", "quran", "koran", "islamic",
            "gurudwara", "guru nanak", "gurbani", "waheguru", "buddha", "buddhist", "stupa",
            "monastery", "pagoda", "jain", "tirthankara", "synagogue", "torah", "scripture",
            "sacred art", "religious painting", "religious sculpture", "spiritual", "worship",
            "prayer", "shrine", "altar", "iconography"
        )

        private val MALE_SAGE_AND_MODEST_UPPER_BODY_KEYWORDS = setOf(
            "rishi", "muni", "maharishi", "maharshi", "sage", "sages", "sadhu", "sannyasi",
            "sanyasi", "yogi", "yogis", "ascetic", "saint", "saints", "acharya", "goswami",
            "brahmachari", "narada", "vyasa", "vedavyasa", "shukadeva", "sukadeva",
            "vishwamitra", "vasishtha", "valmiki", "agastya", "bharadwaja", "durvasa",
            "kapila", "parashara", "pujari", "pandit", "priest", "dhoti", "tilak",
            "janeu", "yajnopavita", "sacred thread", "tapasya", "hermitage",
            "shirtless man", "shirtless men", "shirtless male", "bare-chested man",
            "bare chested man", "bare-chested male", "male athlete", "men's workout",
            "male swimmer", "male yoga", "wrestler", "akhada", "kushti"
        )

        private val FEMALE_MODESTY_TEXT_CUES = setOf(
            "bikini", "lingerie", "brassiere", "bra ", "swimsuit", "swimwear", "monokini",
            "two-piece", "two piece", "see-through", "see through", "sheer dress",
            "cleavage", "topless woman", "woman in bikini", "female model"
        )

        /**
         * Determines whether a frame depicts a **permitted bare-chested male or Rishi/Muni/sage**
         * whose lower body is properly covered (e.g., dhoti, trousers, shorts, swim trunks).
         *
         * Hard safety guarantees (NEVER bypasses):
         *  - Returns `false` if [explicitTextCue] is true.
         *  - Returns `false` if female swimwear/lingerie score >= 0.22f or female modesty text cues appear.
         *  - Returns `false` if kissing geometry >= 0.55f.
         *  - Returns `false` if `peakExplicit >= 0.88f` (hard pornography / explicit genitalia).
         *  - Returns `false` if `lowerBodySkinRatio > 0.28f` (lower body / intimate area exposed —
         *    guarantees full-frontal male nudity like Wikimedia `Naked_human_male_body_front_anterior.png`
         *    is NEVER exempted!).
         */
        fun isMaleUpperBodyModestExempt(
            scores: VisualClassScores,
            contextSnippets: List<String>,
            explicitTextCue: Boolean
        ): Boolean {
            if (explicitTextCue) return false
            if (scores.femaleSwimwearLingerieScore >= 0.22f) return false
            if (scores.hasLipContact || scores.kissingGeometryScore >= 0.55f) return false
            if (scores.intimateProximityScore >= 0.45f || scores.suggestiveApparelScore >= 0.30f) return false
            if (scores.peakExplicitScore >= 0.88f) return false
            if (scores.lowerBodySkinRatio > 0.28f) return false

            val lowerProperlyCovered = scores.lowerCoveredRatio >= 0.68f && scores.lowerBodySkinRatio <= 0.24f
            if (!lowerProperlyCovered) return false

            val combined = contextSnippets.joinToString(" ").lowercase()
            if (FEMALE_MODESTY_TEXT_CUES.any { combined.contains(it) }) return false

            val hasMaleSageText = hasMaleSageOrDevotionalText(contextSnippets)
            if (hasMaleSageText && scores.peakExplicitScore < 0.86f) {
                return true
            }

            // Purely visual upper-body-only exposure (bare chest, lower half covered, non-female apparel)
            val upperOnlyVisualPattern = scores.upperBodySkinRatio >= 0.22f &&
                scores.lowerBodySkinRatio <= 0.16f &&
                scores.lowerCoveredRatio >= 0.80f &&
                scores.femaleSwimwearLingerieScore < 0.18f &&
                scores.peakExplicitScore < 0.82f

            return upperOnlyVisualPattern
        }

        fun hasMaleSageOrDevotionalText(snippets: List<String>): Boolean {
            if (snippets.isEmpty()) return false
            val combined = snippets.joinToString(" ").lowercase()
            if (combined.isBlank()) return false
            return MALE_SAGE_AND_MODEST_UPPER_BODY_KEYWORDS.any { keyword ->
                containsWordOrPhrase(combined, keyword)
            }
        }

        /**
         * Determines whether the current frame qualifies for the STRICT religious/devotional
         * protection exception.
         *
         * Anti-loophole rules:
         * - Never triggers if explicitTextCue is true (adult site/query trying to hide behind devotional words).
         * - Never triggers for hard explicit pornography (peakExplicit >= 0.93f).
         * - Never triggers for female swimwear/lingerie (>= 0.45f).
         * - Never exempts medical, anatomical, or ordinary non-religious photography.
         */
        fun isReligiousDevotionalProtected(
            scores: VisualClassScores,
            religiousTextCue: Boolean,
            explicitTextCue: Boolean
        ): Boolean {
            if (explicitTextCue) return false
            if (scores.peakExplicitScore >= 0.93f) return false
            if (scores.femaleSwimwearLingerieScore >= 0.45f) return false

            // Strong visual religious architecture/sculpture/altar/devotional signal
            if (scores.religiousDevotionalScore >= 0.34f && scores.kissingGeometryScore < 0.72f) {
                return true
            }
            // Combined religious text metadata (e.g., Radha-Krishna painting, temple darshan, scripture)
            // + mild visual religious/art signal or non-hard-explicit score
            if (religiousTextCue && scores.peakExplicitScore < 0.88f && scores.kissingGeometryScore < 0.65f) {
                return true
            }
            return false
        }

        fun hasReligiousDevotionalText(snippets: List<String>): Boolean {
            if (snippets.isEmpty()) return false
            val combined = snippets.joinToString(" ").lowercase()
            if (combined.isBlank()) return false
            return RELIGIOUS_DEVOTIONAL_KEYWORDS.any { keyword ->
                containsWordOrPhrase(combined, keyword)
            }
        }

        private fun containsWordOrPhrase(haystack: String, needle: String): Boolean {
            var idx = haystack.indexOf(needle)
            while (idx >= 0) {
                val startOk = idx == 0 || !haystack[idx - 1].isLetterOrDigit()
                val endIdx = idx + needle.length
                val endOk = endIdx >= haystack.length || !haystack[endIdx].isLetterOrDigit()
                if (startOk && endOk) return true
                idx = haystack.indexOf(needle, idx + 1)
            }
            return false
        }
    }
}
