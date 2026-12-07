package com.example.vision

import org.junit.Assert.assertEquals
import org.junit.Test

class AiVerdictContractTest {

    @Test
    fun onlyTheThreeApprovedVerdictsAreExposed() {
        assertEquals(
            AiVerdict.SAFE,
            VisualDecision.Allow("ordinary safe content").toAiVerdict()
        )
        assertEquals(
            AiVerdict.SAFE,
            VisualDecision.Allow(
                reason = "permitted devotional artwork",
                religiousProtected = true
            ).toAiVerdict()
        )
        assertEquals(
            AiVerdict.UNCERTAIN,
            VisualDecision.EscalateBorderlineBurst(
                reason = "borderline kissing candidate",
                category = VisualCategory.KISSING_ROMANTIC,
                confidence = 0.72f,
                consecutiveHits = 1,
                requiredHits = 2
            ).toAiVerdict()
        )
        assertEquals(
            AiVerdict.UNSAFE,
            VisualDecision.BlockImmediate(
                reason = "explicit content",
                notificationText = "Content blocked",
                category = VisualCategory.EXPLICIT_NUDITY,
                confidence = 0.96f,
                zeroDelayExplicit = true
            ).toAiVerdict()
        )
        assertEquals(
            AiVerdict.UNCERTAIN,
            VisualFrameAnalysisResult.Unavailable("model weights missing").toAiVerdict()
        )
        assertEquals(
            AiVerdict.UNCERTAIN,
            VisualFrameAnalysisResult.SkippedSecureOrBlank.toAiVerdict()
        )
    }
}
