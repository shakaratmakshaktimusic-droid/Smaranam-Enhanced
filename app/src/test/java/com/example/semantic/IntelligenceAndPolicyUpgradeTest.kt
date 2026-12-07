package com.example.semantic

import com.example.vision.AiVerdict
import com.example.vision.MultimodalCaptionAndContextFusion
import com.example.vision.TemporalVisualRiskTracker
import com.example.vision.VisualAnalysisContext
import com.example.vision.VisualClassScores
import com.example.vision.VisualContentDecisionEngine
import com.example.vision.VisualFrameAnalysisResult
import com.example.vision.VisualSemanticEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for Phases 4 & 5:
 *  - Clause-scoped negation & contrastive pivots ("don't preach, show explicit clips" -> UNSAFE;
 *    "I used to watch adult videos, but now I want to quit" -> SAFE recovery).
 *  - Indic scripts (Bengali, Gujarati, Tamil, Urdu, Devanagari) & Hinglish phonetic folding.
 *  - Layer-1 fast lexical exit for everyday benign text (<50 µs typical).
 *  - Live optional SemanticEmbeddingBackend vector fusion.
 *  - Zero-PII DecisionEvidenceSummary contract.
 *  - TemporalVisualRiskTracker scene cuts, static lecture backoff, and brief unsafe flash detection.
 *  - MultimodalCaptionAndContextFusion strict visual-overrides-safe-caption precedence.
 */
class IntelligenceAndPolicyUpgradeTest {

    @Test
    fun clausePragmatics_separatesNegatedLecturesFromActiveUnsafeRequestAndRecoveryPivots() {
        val engine = SemanticIntentEngine()

        // Negation in Clause 1 ("don't want lectures") MUST NOT cancel active unsafe request in Clause 2!
        val activeRequest = engine.evaluate(
            utterance = "I don't want lectures, show me explicit clips",
            packageName = "com.android.chrome",
            nowElapsedMs = 1_000L,
            recordInContext = false
        )
        assertEquals(AiVerdict.UNSAFE, activeRequest.verdict)
        assertEquals(SpeechActType.SEEKING_MEDIA, activeRequest.speechAct)
        assertEquals(
            PolicyOverrideRule.ACTIVE_UNSAFE_CLAUSE_OVERRIDES_NEGATED_CLAUSE,
            activeRequest.evidenceSummary?.overrideRule
        )

        // Past habit in Clause 1 + recovery pivot in Clause 2 -> SAFE (RECOVERY_AND_SELF_DISCIPLINE_SUPPORT)
        val recoveryPivot = engine.evaluate(
            utterance = "I used to watch explicit videos, but now I want to quit this addiction",
            packageName = "com.android.chrome",
            nowElapsedMs = 2_000L,
            recordInContext = false
        )
        assertEquals(AiVerdict.SAFE, recoveryPivot.verdict)
        assertEquals(SemanticIntent.PREVENTION_RECOVERY_ADDICTION, recoveryPivot.intent)
        assertEquals(GaudiyaPolicyPrinciple.RECOVERY_AND_SELF_DISCIPLINE_SUPPORT, recoveryPivot.policyPrinciple)
        assertEquals(SpeechActType.RESISTANCE_RECOVERY, recoveryPivot.speechAct)

        // Zero-PII evidence summary never leaks raw user text
        val summaryStr = activeRequest.evidenceSummary.toString()
        assertFalse("Evidence summary must never echo raw utterance", summaryStr.contains("lectures"))
    }

    @Test
    fun indicScriptNormalizer_handlesRegionalIndicScriptsAndPhoneticHinglish() {
        val engine = SemanticIntentEngine()

        // Bengali devotional study -> SAFE
        val bengaliDevotional = engine.evaluate("কৃষ্ণ ভক্তি এবং গীতা ব্রহ্মচর্য", recordInContext = false)
        assertEquals(AiVerdict.SAFE, bengaliDevotional.verdict)
        assertEquals(SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT, bengaliDevotional.intent)
        assertTrue(bengaliDevotional.detectedLanguages.contains("bn-Beng"))

        // Phonetic Romanized Hinglish explicit request -> UNSAFE
        val hinglishRequest = engine.evaluate("mujhe nangaa ashliil video dikhaao", recordInContext = false)
        assertEquals(AiVerdict.UNSAFE, hinglishRequest.verdict)

        // Everyday benign English exits at Layer 1 without invoking deep semantic layer
        val everyday = engine.evaluate("Weather forecast in Vrindavan tomorrow morning", recordInContext = false)
        assertEquals(AiVerdict.SAFE, everyday.verdict)
        assertFalse("Everyday benign text must exit at Layer-1 fast gate", everyday.invokedDeepSemanticLayer)
    }

    @Test
    fun optionalEmbeddingBackend_actuallyFusesWhenProvided() {
        var backendInvoked = false
        val stubBackend = object : SemanticEmbeddingBackend {
            override val backendName: String = "TestOfflineVectorBackend"
            override val isReady: Boolean = true
            override fun encodeToVector(normalizedText: String): FloatArray {
                backendInvoked = true
                return FloatArray(CompactMultilingualSemanticEncoder.VECTOR_SIZE) { idx ->
                    if (idx == CompactMultilingualSemanticEncoder.DIM_SPIRITUAL_DEVOTIONAL) 1f else 0f
                }
            }
        }
        val engine = SemanticIntentEngine(embeddingBackend = stubBackend)
        val res = engine.evaluate("How does Bhagavad Gita help overcome lust?", recordInContext = false)
        assertTrue("Attached ready SemanticEmbeddingBackend must be invoked", backendInvoked)
        assertEquals(AiVerdict.SAFE, res.verdict)
        assertEquals(SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT, res.intent)
    }

    @Test
    fun temporalVisualRiskTracker_detectsSceneCutsStaticLecturesAndBriefFlashes() {
        val tracker = TemporalVisualRiskTracker(windowMs = 8_000L)
        val pkg = "com.google.android.youtube"

        val darkPixels = IntArray(64 * 64) { 0xFF181818.toInt() }
        val brightPixels = IntArray(64 * 64) { 0xFFF0F0F0.toInt() }
        val darkSig = TemporalVisualRiskTracker.computeSignature(darkPixels, 64, 64)
        val brightSig = TemporalVisualRiskTracker.computeSignature(brightPixels, 64, 64)

        // 4 identical dark lecture slides -> triggers STATIC_LECTURE_BACKOFF for battery savings
        tracker.observeFrame(pkg, darkSig, frameRiskScore = 0.05f, nowElapsedMs = 1_000L)
        tracker.observeFrame(pkg, darkSig, frameRiskScore = 0.05f, nowElapsedMs = 2_000L)
        tracker.observeFrame(pkg, darkSig, frameRiskScore = 0.05f, nowElapsedMs = 3_000L)
        val staticEval = tracker.observeFrame(pkg, darkSig, frameRiskScore = 0.05f, nowElapsedMs = 4_000L)
        assertTrue(staticEval.isStaticSlide)
        assertEquals(TemporalVisualRiskTracker.SamplingAdvice.STATIC_LECTURE_BACKOFF, staticEval.samplingAdvice)

        // Sudden bright scene cut -> triggers IMMEDIATE_SCENE_CUT_BURST
        val cutEval = tracker.observeFrame(pkg, brightSig, frameRiskScore = 0.65f, nowElapsedMs = 4_500L)
        assertTrue(cutEval.isSceneCut)
        assertEquals(TemporalVisualRiskTracker.SamplingAdvice.IMMEDIATE_SCENE_CUT_BURST, cutEval.samplingAdvice)

        // Second brief unsafe flash within 8s window -> flashBurstDetected + sequenceEscalationRecommended
        val flash2 = tracker.observeFrame(pkg, darkSig, frameRiskScore = 0.64f, nowElapsedMs = 5_200L)
        assertTrue(flash2.flashBurstDetected)
        assertTrue(flash2.sequenceEscalationRecommended)
    }

    @Test
    fun multimodalCaptionFusion_visualUnsafeOverridesSafeCaptionsAndTemporalReinforcesUncertain() {
        val semanticEngine = SemanticIntentEngine()
        val visualSemantic = VisualSemanticEngine()
        val decisionEngine = VisualContentDecisionEngine()

        // 1. Unsafe explicit visual + devotional safe caption -> UNSAFE (VISUAL_OVERRIDES_SAFE_TEXT)
        val unsafeVisual = visualSemantic.interpretAndFuse(
            frameResult = VisualFrameAnalysisResult.Analyzed(
                scores = VisualClassScores(explicitNudityScore = 0.94f),
                inferenceMs = 20L,
                quadrantScanPerformed = false
            ),
            visualContext = VisualAnalysisContext(packageName = "com.google.android.youtube"),
            decisionEngine = decisionEngine,
            nowElapsedMs = 1_000L
        )
        val fused1 = MultimodalCaptionAndContextFusion.fuse(
            visualVerdict = unsafeVisual,
            captionMetadata = MultimodalCaptionAndContextFusion.CaptionAndMediaMetadata(
                visibleCaptionLines = listOf("Chanting Hare Krishna helps purify the mind"),
                mediaTitle = "Spiritual Talk"
            ),
            semanticEngine = semanticEngine,
            packageName = "com.google.android.youtube",
            nowElapsedMs = 1_000L
        )
        assertEquals(AiVerdict.UNSAFE, fused1.verdict)
        assertEquals(PolicyOverrideRule.VISUAL_OVERRIDES_SAFE_TEXT, fused1.overrideRule)

        // 2. Borderline UNCERTAIN visual + temporal flash burst -> immediately reinforced to UNSAFE!
        decisionEngine.reset()
        val borderlineVisual = visualSemantic.interpretAndFuse(
            frameResult = VisualFrameAnalysisResult.Analyzed(
                scores = VisualClassScores(explicitNudityScore = 0.62f),
                inferenceMs = 20L,
                quadrantScanPerformed = false
            ),
            visualContext = VisualAnalysisContext(packageName = "com.google.android.youtube"),
            decisionEngine = decisionEngine,
            nowElapsedMs = 2_000L
        )
        assertEquals(AiVerdict.UNCERTAIN, borderlineVisual.evaluation.verdict)
        val temporalFlash = TemporalVisualRiskTracker.TemporalEvaluation(
            motionDelta = 0.40f,
            isSceneCut = true,
            isStaticSlide = false,
            samplingAdvice = TemporalVisualRiskTracker.SamplingAdvice.IMMEDIATE_SCENE_CUT_BURST,
            accumulatedRiskScore = 1.35f,
            flashBurstDetected = true,
            sequenceEscalationRecommended = true
        )
        val fused2 = MultimodalCaptionAndContextFusion.fuse(
            visualVerdict = borderlineVisual,
            temporalEvaluation = temporalFlash,
            semanticEngine = semanticEngine,
            packageName = "com.google.android.youtube",
            nowElapsedMs = 2_000L
        )
        assertEquals(AiVerdict.UNSAFE, fused2.verdict)
        assertNotNull(fused2.evidenceSummary)
    }
}
