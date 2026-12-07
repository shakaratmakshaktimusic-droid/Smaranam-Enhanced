package com.example.assistant

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CompanionFeedbackRepositoryTest {
    private lateinit var repository: CompanionFeedbackRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("smaranam_companion_learning", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = CompanionFeedbackRepository(context)
    }

    @Test
    fun explicitStylePreferencePersistsForFutureTurns() {
        repository.setStyle(CompanionResponseStyle.CONCISE, 100L)
        assertEquals(CompanionResponseStyle.CONCISE, repository.profile().responseStyle)
        assertEquals(100L, repository.profile().lastUpdatedAtMs)
    }

    @Test
    fun feedbackStoresOnlyAggregateCounters() {
        repository.recordFeedback(helpful = true, nowMs = 100L)
        repository.recordFeedback(helpful = false, nowMs = 200L)
        repository.recordFeedback(helpful = true, nowMs = 300L)

        val profile = repository.profile()
        assertEquals(2, profile.helpfulFeedbackCount)
        assertEquals(1, profile.unhelpfulFeedbackCount)
        assertEquals(300L, profile.lastUpdatedAtMs)
    }

    @Test
    fun parserRequiresExplicitPreferenceOrFeedbackPhrase() {
        assertTrue(CompanionFeedbackCommandParser.parse("be more concise") is CompanionFeedbackCommand.SetStyle)
        assertTrue(CompanionFeedbackCommandParser.parse("that was helpful") is CompanionFeedbackCommand.RecordFeedback)
        assertEquals(null, CompanionFeedbackCommandParser.parse("I am studying now"))
    }

    @Test
    fun resetReturnsToBalancedAndClearsCounts() {
        repository.setStyle(CompanionResponseStyle.DETAILED)
        repository.recordFeedback(helpful = true)
        repository.reset()

        val profile = repository.profile()
        assertEquals(CompanionResponseStyle.BALANCED, profile.responseStyle)
        assertEquals(0, profile.helpfulFeedbackCount)
        assertEquals(0, profile.unhelpfulFeedbackCount)
    }
}
