package com.example.assistant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecialistAiContractTest {
    @Test
    fun remoteProviderIsNeverInvokedWithoutExplicitRequest() = runBlocking {
        var called = false
        val provider = object : SpecialistAiProvider {
            override suspend fun generate(request: SpecialistAiRequest): SpecialistAiResponse {
                called = true
                return SpecialistAiResponse("answer", "test")
            }
        }
        val result = SpecialistAiCoordinator(provider).execute(
            SpecialistAiRequest(prompt = "summarize this", userExplicitlyRequested = false)
        )
        assertEquals(SpecialistAiOutcome.NotExplicitlyRequested, result)
        assertTrue(!called)
    }

    @Test
    fun noProviderIsConfiguredByDefault() = runBlocking {
        val result = SpecialistAiCoordinator().execute(
            SpecialistAiRequest(prompt = "ask Gemini", userExplicitlyRequested = true)
        )
        assertEquals(SpecialistAiOutcome.NotConfigured, result)
    }

    @Test
    fun rejectsNonHttpsSourceLinks() = runBlocking {
        val provider = object : SpecialistAiProvider {
            override suspend fun generate(request: SpecialistAiRequest) =
                SpecialistAiResponse("answer", "test")
        }
        val result = SpecialistAiCoordinator(provider).execute(
            SpecialistAiRequest(
                prompt = "compare these sources",
                publicSources = listOf(SpecialistAiSource("Example", "http://example.org", "excerpt")),
                userExplicitlyRequested = true
            )
        )
        assertTrue(result is SpecialistAiOutcome.Rejected)
    }

    @Test
    fun providerReceivesOnlyBoundedExplicitRequestFields() = runBlocking {
        var received: SpecialistAiRequest? = null
        val provider = object : SpecialistAiProvider {
            override suspend fun generate(request: SpecialistAiRequest): SpecialistAiResponse {
                received = request
                return SpecialistAiResponse("grounded answer", "test")
            }
        }
        val result = SpecialistAiCoordinator(provider).execute(
            SpecialistAiRequest(
                prompt = "  explain the evidence  ",
                publicSources = listOf(SpecialistAiSource("T".repeat(300), "https://example.org", "E".repeat(2_000))),
                userExplicitlyRequested = true
            )
        )
        assertTrue(result is SpecialistAiOutcome.Completed)
        assertEquals("explain the evidence", received?.prompt)
        assertEquals(180, received?.publicSources?.single()?.title?.length)
        assertEquals(1_000, received?.publicSources?.single()?.excerpt?.length)
    }
}
