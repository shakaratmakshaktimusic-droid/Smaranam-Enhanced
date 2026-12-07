package com.example.assistant

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CompanionMemoryRepositoryTest {
    private lateinit var context: Context
    private lateinit var repository: CompanionMemoryRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("smaranam_companion_memory", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = CompanionMemoryRepository(context)
    }

    @Test
    fun onlyExplicitRememberCommandIsRecognized() {
        assertTrue(CompanionMemoryCommandParser.parse("remember that I prefer short answers") is CompanionMemoryCommand.Remember)
        assertTrue(CompanionMemoryCommandParser.parse("I prefer short answers") == null)
    }

    @Test
    fun memoryIsStoredLocallyAndDuplicateUpdatesInsteadOfDuplicating() {
        val first = repository.remember("I prefer concise answers", 100L)
        val second = repository.remember("I prefer concise answers", 200L)

        assertTrue(first is CompanionMemorySaveResult.Saved)
        assertTrue(second is CompanionMemorySaveResult.Saved)
        assertEquals(1, repository.all().size)
        assertEquals(200L, repository.all().single().updatedAtMs)
    }

    @Test
    fun credentialLikeMemoryIsRejected() {
        val result = repository.remember("My API key is abc123")
        assertEquals(CompanionMemorySaveResult.SensitiveCredential, result)
        assertTrue(repository.all().isEmpty())
    }

    @Test
    fun relevantMemorySearchReturnsOnlyMatchingApprovedNotes() {
        repository.remember("I prefer concise study explanations", 100L)
        repository.remember("I enjoy devotional scripture discussions", 200L)

        val results = repository.findRelevant("help me with concise study notes")
        assertEquals(1, results.size)
        assertTrue(results.single().text.contains("concise"))
    }

    @Test
    fun forgetMatchingAndForgetAllRemoveStoredNotes() {
        repository.remember("I prefer concise answers", 100L)
        repository.remember("I study mathematics in the evening", 200L)

        assertEquals(1, repository.forgetMatching("mathematics"))
        assertEquals(1, repository.all().size)
        repository.clearAll()
        assertTrue(repository.all().isEmpty())
    }

    @Test
    fun memoryCountAndTextLengthAreBounded() {
        val longText = "a".repeat(CompanionMemoryRepository.MAX_MEMORY_CHARS + 1)
        assertEquals(CompanionMemorySaveResult.TooLong, repository.remember(longText))
        repeat(CompanionMemoryRepository.MAX_MEMORIES + 5) { index ->
            repository.remember("Approved note number $index")
        }
        assertEquals(CompanionMemoryRepository.MAX_MEMORIES, repository.all().size)
    }
}
