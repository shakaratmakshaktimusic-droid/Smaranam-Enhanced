package com.example.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionAwarenessTest {
    @Test
    fun screenAndFocusSignalsAreStoredAsCoarseLocalState() {
        val core = CompanionCore()
        core.onScreenStateChanged(false, 100L)
        core.onFocusSessionChanged(true, 120L)

        assertEquals(false, core.context.value.screenInteractive)
        assertEquals(true, core.context.value.focusSessionActive)
        assertEquals(120L, core.context.value.lastAwarenessUpdateElapsedMs)
    }

    @Test
    fun duplicateAwarenessSignalsDoNotRewriteState() {
        val core = CompanionCore()
        core.onScreenStateChanged(true, 100L)
        core.onScreenStateChanged(true, 200L)

        assertEquals(100L, core.context.value.lastAwarenessUpdateElapsedMs)
    }

    @Test
    fun screenOffSuppressesRoutineCompanionInterventions() {
        val core = CompanionCore(studyBreakAfterMs = 1_000L)
        core.onForegroundAppChanged(
            packageName = "example.study",
            elapsedRealtimeMs = 100L,
            category = CompanionActivityCategory.STUDY
        )
        core.onScreenStateChanged(false, 200L)

        val decision = core.evaluate(2_000L)
        assertEquals(CompanionIntervention.NONE, decision.intervention)
    }

    @Test
    fun screenOnAndFocusSessionTransitionsCanBeUpdated() {
        val core = CompanionCore()
        core.onScreenStateChanged(false, 100L)
        core.onScreenStateChanged(true, 200L)
        core.onFocusSessionChanged(false, 300L)

        assertTrue(core.context.value.screenInteractive == true)
        assertFalse(core.context.value.focusSessionActive == true)
    }
}
