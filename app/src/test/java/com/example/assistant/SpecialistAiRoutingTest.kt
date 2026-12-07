package com.example.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class SpecialistAiRoutingTest {
    @Test
    fun specialistIsInvokedOnlyByExplicitUserLanguage() {
        val router = CompanionToolRouter()
        val plan = router.plan("Please ask Gemini to double-check this reasoning")
        assertEquals(
            CompanionCapability.SPECIALIST_AI,
            (plan as CompanionPlan.UseCapability).capability
        )
    }

    @Test
    fun ordinaryQuestionStaysOnLocalResponsePath() {
        val plan = CompanionToolRouter().plan("Explain why the sky is blue")
        assertEquals(CompanionPlan.AnswerLocally, plan)
    }
}
