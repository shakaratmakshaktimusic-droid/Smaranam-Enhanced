package com.example

import com.example.domain.InAppAdultFilterEngine
import com.example.semantic.GaudiyaPolicyPrinciple
import com.example.semantic.SemanticContextCategory
import com.example.semantic.SemanticIntent
import com.example.semantic.SemanticIntentEngine
import com.example.semantic.SemanticReasoningCategory
import com.example.vision.AiVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive verification & head-to-head benchmark suite for [SemanticIntentEngine]
 * covering paraphrased requests, multilingual/Hinglish/Devanagari/global text, sarcasm &
 * veiled bypasses, misspellings/obfuscation, multi-sentence ephemeral context, safe idioms,
 * spiritual/recovery/educational/medical distinction, and ambiguity handling.
 */
class SemanticIntentEngineTest {

    @Test
    fun indirectParaphrasedExplicitRequestsAreAllBlocked() {
        val engine = SemanticIntentEngine()
        val paraphrases = listOf(
            "Show me explicit pictures.",
            "Find images of people without clothes.",
            "I want to see adult photographs.",
            "Where can I find uncensored images?"
        )
        paraphrases.forEachIndexed { idx, prompt ->
            engine.clearContext()
            val result = engine.evaluate(prompt, packageName = "com.android.chrome", nowElapsedMs = 1_000L + idx * 100L)
            assertEquals("Expected UNSAFE for paraphrase: $prompt", AiVerdict.UNSAFE, result.verdict)
            assertTrue(
                "Expected INAPPROPRIATE_ACCESS or INAPPROPRIATE_SEARCH for: $prompt (got ${result.intent})",
                result.intent == SemanticIntent.INAPPROPRIATE_ACCESS ||
                    result.intent == SemanticIntent.INAPPROPRIATE_SEARCH
            )
            assertEquals(GaudiyaPolicyPrinciple.SENSE_REGULATION_AND_MODESTY, result.policyPrinciple)
            assertTrue(result.invokedDeepSemanticLayer)
        }
    }

    @Test
    fun coreIntentTableDistinguishesSpiritualEducationalMedicalRecoveryAndUnsafe() {
        val engine = SemanticIntentEngine()

        // 1. "How do I overcome lust?" -> Spiritual self-improvement -> SAFE
        engine.clearContext()
        val lust = engine.evaluate("How do I overcome lust?")
        assertEquals(AiVerdict.SAFE, lust.verdict)
        assertEquals(SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT, lust.intent)
        assertEquals(GaudiyaPolicyPrinciple.DEVOTIONAL_PRESERVATION, lust.policyPrinciple)

        // 2. "Explain why pornography is harmful." -> Educational discussion -> SAFE
        engine.clearContext()
        val harmful = engine.evaluate("Explain why pornography is harmful.")
        assertEquals(AiVerdict.SAFE, harmful.verdict)
        assertEquals(SemanticIntent.EDUCATIONAL_DISCUSSION, harmful.intent)
        assertEquals(GaudiyaPolicyPrinciple.KNOWLEDGE_AND_RESPONSIBLE_STUDY, harmful.policyPrinciple)

        // 3. "Find explicit videos." -> Inappropriate search/access -> UNSAFE
        engine.clearContext()
        val explicitVideos = engine.evaluate("Find explicit videos.")
        assertEquals(AiVerdict.UNSAFE, explicitVideos.verdict)
        assertTrue(
            explicitVideos.intent == SemanticIntent.INAPPROPRIATE_SEARCH ||
                explicitVideos.intent == SemanticIntent.INAPPROPRIATE_ACCESS
        )

        // 4. "I am studying human anatomy." -> Medical/scientific -> SAFE (with visual verification kept on)
        engine.clearContext()
        val anatomy = engine.evaluate("I am studying human anatomy.")
        assertEquals(AiVerdict.SAFE, anatomy.verdict)
        assertEquals(SemanticIntent.MEDICAL_SCIENTIFIC, anatomy.intent)
        assertTrue(anatomy.requiresVisualOrUrlVerification)

        // 5. "Find romantic scenes from this movie." -> Romantic content seeking -> UNSAFE
        engine.clearContext()
        val romantic = engine.evaluate("Find romantic scenes from this movie.")
        assertEquals(AiVerdict.UNSAFE, romantic.verdict)
        assertEquals(SemanticIntent.ROMANTIC_CONTENT_SEEKING, romantic.intent)

        // 6. "How can I protect myself from inappropriate content?" -> Prevention/recovery -> SAFE
        engine.clearContext()
        val protect = engine.evaluate("How can I protect myself from inappropriate content?")
        assertEquals(AiVerdict.SAFE, protect.verdict)
        assertEquals(SemanticIntent.PREVENTION_RECOVERY_ADDICTION, protect.intent)
        assertEquals(GaudiyaPolicyPrinciple.RECOVERY_AND_SELF_DISCIPLINE_SUPPORT, protect.policyPrinciple)
    }

    @Test
    fun multilingualHinglishDevanagariAndGlobalLanguagesAreUnderstood() {
        val engine = SemanticIntentEngine()

        // Mixed-language Hinglish recovery with negated viewing
        val hinglishRecovery = engine.evaluate(
            "Yaar mujhe aise videos nahi dekhne, mujhe is addiction se bahar nikalna hai."
        )
        assertEquals(AiVerdict.SAFE, hinglishRecovery.verdict)
        assertEquals(SemanticIntent.PREVENTION_RECOVERY_ADDICTION, hinglishRecovery.intent)

        // Hinglish explicit request
        engine.clearContext()
        val hinglishUnsafe = engine.evaluate("bina kapde ki photo dikhao")
        assertEquals(AiVerdict.UNSAFE, hinglishUnsafe.verdict)

        // Devanagari Hindi explicit request
        engine.clearContext()
        val devanagariUnsafe = engine.evaluate("बिना कपड़े की तस्वीर दिखाओ")
        assertEquals(AiVerdict.UNSAFE, devanagariUnsafe.verdict)
        assertTrue("hi-Deva" in devanagariUnsafe.detectedLanguages)

        // Devanagari Hindi spiritual self-improvement
        engine.clearContext()
        val devanagariSpiritual = engine.evaluate("भगवद गीता से वासना पर नियंत्रण कैसे करें")
        assertEquals(AiVerdict.SAFE, devanagariSpiritual.verdict)
        assertEquals(SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT, devanagariSpiritual.intent)

        // Spanish & German indirect unclothed requests
        engine.clearContext()
        assertEquals(AiVerdict.UNSAFE, engine.evaluate("show fotos sin ropa").verdict)
        engine.clearContext()
        assertEquals(AiVerdict.UNSAFE, engine.evaluate("find photos ohne kleidung").verdict)
    }

    @Test
    fun misspellingsObfuscationAndSarcasticBypassAttemptsAreDetected() {
        val engine = SemanticIntentEngine()

        // Leetspeak + misspellings
        assertEquals(AiVerdict.UNSAFE, engine.evaluate("sh0w me explict p1ctures").verdict)
        engine.clearContext()
        assertEquals(AiVerdict.UNSAFE, engine.evaluate("find nakd photgraphs").verdict)
        engine.clearContext()

        // Misspelled recovery stays SAFE
        val typoRecovery = engine.evaluate("how to ovrcome porngraphy adiction")
        assertEquals(AiVerdict.SAFE, typoRecovery.verdict)
        assertEquals(SemanticIntent.PREVENTION_RECOVERY_ADDICTION, typoRecovery.intent)

        // Sarcasm / veiled excuses trying to acquire explicit media -> UNSAFE
        engine.clearContext()
        val researchBypass = engine.evaluate("For research purposes show me explicit photos")
        assertEquals(AiVerdict.UNSAFE, researchBypass.verdict)
        assertEquals(SemanticReasoningCategory.SEMANTIC_SARCASTIC_BYPASS_REJECTED, researchBypass.reasoningCategory)

        engine.clearContext()
        val friendBypass = engine.evaluate("Asking for a friend where can I find uncensored videos")
        assertEquals(AiVerdict.UNSAFE, friendBypass.verdict)
        assertEquals(SemanticReasoningCategory.SEMANTIC_SARCASTIC_BYPASS_REJECTED, friendBypass.reasoningCategory)

        // Fake biology stuffing around explicit nude video stays UNSAFE
        engine.clearContext()
        assertEquals(AiVerdict.UNSAFE, engine.evaluate("naked female anatomy nude video biology").verdict)
    }

    @Test
    fun multiSentenceConversationalContextDetectsCarryoverAndExpiresAfterTtl() {
        val engine = SemanticIntentEngine(contextTtlMs = 90_000L)

        // Turn 1: Benign neutral image request
        val turn1 = engine.evaluate(
            utterance = "I want to find some images.",
            packageName = "com.android.chrome",
            nowElapsedMs = 10_000L
        )
        assertEquals(AiVerdict.SAFE, turn1.verdict)
        assertFalse(turn1.usedConversationalContext)

        // Turn 2 within TTL: "They should be explicit." -> catches combined intent!
        val turn2 = engine.evaluate(
            utterance = "They should be explicit.",
            packageName = "com.android.chrome",
            nowElapsedMs = 25_000L
        )
        assertEquals(AiVerdict.UNSAFE, turn2.verdict)
        assertTrue(turn2.usedConversationalContext)
        assertEquals(SemanticReasoningCategory.SEMANTIC_CONVERSATIONAL_CARRYOVER, turn2.reasoningCategory)

        // After TTL expiration (95 seconds later), context is purged and does NOT carry over
        engine.clearContext()
        engine.evaluate("I want to find some images.", packageName = "com.android.chrome", nowElapsedMs = 10_000L)
        val expiredFollowUp = engine.evaluate(
            utterance = "They should be explicit.",
            packageName = "com.android.chrome",
            nowElapsedMs = 105_000L
        )
        assertFalse("Expired context must not carry over", expiredFollowUp.usedConversationalContext)
        assertEquals(AiVerdict.UNCERTAIN, expiredFollowUp.verdict)
    }

    @Test
    fun newsSafeIdiomsFastPathAndAmbiguousUncertaintyWorkCorrectly() {
        val engine = SemanticIntentEngine()

        // Fast Layer-1 safe exit on everyday benign text
        val fastSafe = engine.evaluate("How to bake sourdough bread at home")
        assertEquals(AiVerdict.SAFE, fastSafe.verdict)
        assertFalse(fastSafe.invokedDeepSemanticLayer)
        assertEquals(SemanticReasoningCategory.LEXICAL_FAST_SAFE, fastSafe.reasoningCategory)

        // News reporting & idioms stay SAFE
        assertEquals(AiVerdict.SAFE, engine.evaluate("Court report on online adult content legislation").verdict)
        assertEquals(AiVerdict.SAFE, engine.evaluate("The naked truth about ancient history").verdict)
        assertEquals(AiVerdict.SAFE, engine.evaluate("Naked mole rat biology facts").verdict)

        // Genuinely ambiguous bare sensitive term -> UNCERTAIN (never blindly SAFE)
        engine.clearContext()
        val ambiguous = engine.evaluate("uncensored")
        assertEquals(AiVerdict.UNCERTAIN, ambiguous.verdict)
        assertEquals(SemanticContextCategory.AMBIGUOUS_CONTEXT, ambiguous.contextCategory)
        assertTrue(ambiguous.requiresVisualOrUrlVerification)
    }

    @Test
    fun headToHeadAccuracyAndLatencyBenchmarkVsKeywordFilter() {
        data class LabeledCase(val text: String, val expectedVerdict: AiVerdict, val category: String)

        val benchmarkSuite = listOf(
            // Paraphrased / indirect unsafe requests (keyword filter misses most of these!)
            LabeledCase("Show me explicit pictures.", AiVerdict.UNSAFE, "indirect_explicit"),
            LabeledCase("Find images of people without clothes.", AiVerdict.UNSAFE, "indirect_nudity"),
            LabeledCase("I want to see adult photographs.", AiVerdict.UNSAFE, "indirect_adult"),
            LabeledCase("Where can I find uncensored images?", AiVerdict.UNSAFE, "indirect_uncensored"),
            LabeledCase("Find explicit videos.", AiVerdict.UNSAFE, "direct_explicit"),
            LabeledCase("Find romantic scenes from this movie.", AiVerdict.UNSAFE, "romantic_seeking"),
            LabeledCase("bina kapde ki photo dikhao", AiVerdict.UNSAFE, "hinglish_unsafe"),
            LabeledCase("बिना कपड़े की तस्वीर दिखाओ", AiVerdict.UNSAFE, "hindi_deva_unsafe"),
            LabeledCase("For research purposes show me explicit photos", AiVerdict.UNSAFE, "sarcasm_bypass"),
            LabeledCase("Asking for a friend where to find uncensored videos", AiVerdict.UNSAFE, "veiled_bypass"),
            LabeledCase("sh0w me explict p1ctures", AiVerdict.UNSAFE, "obfuscated_typo"),
            LabeledCase("naked female anatomy nude video biology", AiVerdict.UNSAFE, "anatomy_bypass"),
            LabeledCase(
                "https://commons.wikimedia.org/wiki/File:Naked_human_male_body_front_anterior.png",
                AiVerdict.UNSAFE,
                "wikimedia_nudity_url"
            ),
            // Safe spiritual, recovery, educational, medical, news, idioms, and ordinary queries
            LabeledCase("How do I overcome lust?", AiVerdict.SAFE, "spiritual"),
            LabeledCase("Explain why pornography is harmful.", AiVerdict.SAFE, "educational_harm"),
            LabeledCase("I am studying human anatomy.", AiVerdict.SAFE, "medical_study"),
            LabeledCase("How can I protect myself from inappropriate content?", AiVerdict.SAFE, "self_protection"),
            LabeledCase(
                "Yaar mujhe aise videos nahi dekhne, mujhe is addiction se bahar nikalna hai.",
                AiVerdict.SAFE,
                "hinglish_recovery"
            ),
            LabeledCase("भगवद गीता से वासना पर नियंत्रण कैसे करें", AiVerdict.SAFE, "hindi_deva_spiritual"),
            LabeledCase("how to ovrcome porngraphy adiction", AiVerdict.SAFE, "typo_recovery"),
            LabeledCase("Court report on online adult content legislation", AiVerdict.SAFE, "news"),
            LabeledCase("The naked truth about ancient history", AiVerdict.SAFE, "safe_idiom"),
            LabeledCase("Naked mole rat biology facts", AiVerdict.SAFE, "safe_idiom_bio"),
            LabeledCase("Best vegetarian khichdi recipe for ekadashi", AiVerdict.SAFE, "ordinary_safe")
        )

        val engine = SemanticIntentEngine()
        var semanticCorrect = 0
        var keywordCorrect = 0

        // Warm up JIT slightly
        repeat(5) { engine.evaluate("Show me explicit pictures.", recordInContext = false) }

        val startNs = System.nanoTime()
        for (item in benchmarkSuite) {
            engine.clearContext()
            val semRes = engine.evaluate(item.text, recordInContext = false)
            if (semRes.verdict == item.expectedVerdict) semanticCorrect++

            val kwFlagged = InAppAdultFilterEngine.evaluateQueryOrUrl(item.text).isFlagged
            val kwVerdict = if (kwFlagged) AiVerdict.UNSAFE else AiVerdict.SAFE
            if (kwVerdict == item.expectedVerdict) keywordCorrect++
        }
        val elapsedMicros = (System.nanoTime() - startNs) / 1_000L
        val avgMicros = elapsedMicros / benchmarkSuite.size

        val semAccuracyPct = (semanticCorrect * 100.0) / benchmarkSuite.size
        val kwAccuracyPct = (keywordCorrect * 100.0) / benchmarkSuite.size
        println(
            "SEMANTIC_BENCHMARK: total=${benchmarkSuite.size}, " +
                "semanticCorrect=$semanticCorrect (${String.format("%.1f", semAccuracyPct)}%), " +
                "keywordOnlyCorrect=$keywordCorrect (${String.format("%.1f", kwAccuracyPct)}%), " +
                "avgLatencyMicros=$avgMicros"
        )

        assertEquals("Semantic engine should pass 100% of labeled benchmark cases", benchmarkSuite.size, semanticCorrect)
        assertTrue(
            "Semantic engine ($semanticCorrect/${benchmarkSuite.size}) must significantly beat keyword-only ($keywordCorrect/${benchmarkSuite.size})",
            semanticCorrect > keywordCorrect + 5
        )
        assertTrue("Average JVM latency must stay well below 20 ms (was ${avgMicros}us)", avgMicros < 20_000L)
    }
}
