package com.example.assistant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionIntelligenceTest {
    private class FakeLocalModel(
        override val isReady: Boolean = true,
        private val answer: String = "Local answer"
    ) : LocalLanguageModel {
        var lastPrompt: String? = null
        override suspend fun generate(prompt: String): String {
            lastPrompt = prompt
            return answer
        }
    }

    @Test
    fun ordinaryQuestionUsesLocalModel() = runBlocking {
        val model = FakeLocalModel()
        val result = CompanionIntelligence(model).respond(
            CompanionRequest(message = "Explain photosynthesis simply")
        ).getOrThrow()

        assertEquals("Local answer", result.text)
        assertEquals(CompanionCapability.LOCAL_RESPONSE, result.capabilityUsed)
        assertTrue(model.lastPrompt.orEmpty().contains("Explain photosynthesis simply"))
    }

    @Test
    fun explicitOnlineResearchIsNotPretended() = runBlocking {
        val model = FakeLocalModel()
        val result = CompanionIntelligence(model).respond(
            CompanionRequest(message = "Search the web for the latest news")
        ).getOrThrow()

        assertEquals(CompanionCapability.INTERNET_RESEARCH, result.capabilityUsed)
        assertTrue(result.needsFollowUp)
        assertFalse(model.lastPrompt.orEmpty().contains("latest news"))
        assertTrue(result.text.contains("not connected yet"))
    }

    @Test
    fun scriptureQuestionRequestsVerifiableRetrieval() {
        val plan = CompanionToolRouter().plan(
            "Find a verse from Srimad Bhagavatam about devotion"
        )
        assertTrue(plan is CompanionPlan.UseCapability)
        assertEquals(
            CompanionCapability.SCRIPTURE_RETRIEVAL,
            (plan as CompanionPlan.UseCapability).capability
        )
    }

    @Test
    fun unreadyLocalModelFailsClearly() = runBlocking {
        val result = CompanionIntelligence(FakeLocalModel(isReady = false)).respond(
            CompanionRequest(message = "Hello")
        )
        assertTrue(result.isFailure)
    }
}
