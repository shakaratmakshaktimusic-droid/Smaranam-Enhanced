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
    fun localPromptIncludesOnlyMostRecentEightHistoryTurns() = runBlocking {
        val model = FakeLocalModel()
        val history = (1..12).map { index ->
            CompanionTurn(
                role = if (index % 2 == 0) CompanionTurn.Role.USER else CompanionTurn.Role.ASSISTANT,
                text = "turn-$index"
            )
        }
        CompanionIntelligence(model, maxHistoryTurns = 8).respond(
            CompanionRequest(message = "current question", recentConversation = history)
        ).getOrThrow()

        val promptLines = model.lastPrompt.orEmpty().lines()
        assertFalse(promptLines.any { it.endsWith("turn-1") })
        assertTrue(promptLines.any { it.endsWith("turn-5") })
        assertTrue(promptLines.any { it.endsWith("turn-12") })
    }

    @Test
    fun permittedProtectionAndLocaleContextAreIncludedInLocalPrompt() = runBlocking {
        val model = FakeLocalModel()
        CompanionIntelligence(model).respond(
            CompanionRequest(
                message = "Help me focus",
                context = CompanionSafeContext(activeProtection = true, localeTag = "en-IN")
            )
        ).getOrThrow()

        assertTrue(model.lastPrompt.orEmpty().contains("Protection active: true"))
        assertTrue(model.lastPrompt.orEmpty().contains("Locale: en-IN"))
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
    fun scriptureAbbreviationsRouteToVerifiedRetrieval() {
        listOf("BG 9.27", "SB 1.2.6", "CC Madhya 22.113", "NOI 4").forEach { request ->
            val plan = CompanionToolRouter().plan(request)
            assertTrue(plan is CompanionPlan.UseCapability)
            assertEquals(CompanionCapability.SCRIPTURE_RETRIEVAL, (plan as CompanionPlan.UseCapability).capability)
        }
    }

    @Test
    fun unreadyLocalModelFailsClearly() = runBlocking {
        val result = CompanionIntelligence(FakeLocalModel(isReady = false)).respond(
            CompanionRequest(message = "Hello")
        )
        assertTrue(result.isFailure)
    }
    @Test
    fun explicitDeviceAwarenessUsesCoarseContextCapability() {
        val plan = CompanionToolRouter().plan("What are you aware of on my phone?")
        assertTrue(plan is CompanionPlan.UseCapability)
        assertEquals(CompanionCapability.DEVICE_CONTEXT, (plan as CompanionPlan.UseCapability).capability)
    }

    @Test
    fun explicitProtectionStatusUsesProtectionExplanationCapability() {
        val plan = CompanionToolRouter().plan("What is my protection status?")
        assertTrue(plan is CompanionPlan.UseCapability)
        assertEquals(CompanionCapability.PROTECTION_EXPLANATION, (plan as CompanionPlan.UseCapability).capability)
    }
}
