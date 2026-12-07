package com.example.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class CompanionCoreTest {

    @Test
    fun devotionalActivityIsNeverInterruptedByRoutineNudges() {
        val core = CompanionCore(studyBreakAfterMs = 100L)
        core.onForegroundAppChanged("devotional.app", 1_000L, CompanionActivityCategory.DEVOTIONAL)

        val decision = core.evaluate(5_000L)

        assertEquals(CompanionIntervention.NONE, decision.intervention)
    }

    @Test
    fun longStudySessionOffersBreakOnce() {
        val core = CompanionCore(studyBreakAfterMs = 100L, interventionCooldownMs = 500L)
        core.onForegroundAppChanged("study.app", 1_000L, CompanionActivityCategory.STUDY)

        val first = core.evaluate(1_100L)
        val duringCooldown = core.evaluate(1_200L)

        assertEquals(CompanionIntervention.OFFER_BREAK, first.intervention)
        assertEquals(CompanionIntervention.NONE, duringCooldown.intervention)
    }


    @Test
    fun repeatedEntertainmentGetsGentleRedirectAfterThreshold() {
        val core = CompanionCore(entertainmentNudgeAfterMs = 100L)
        core.onForegroundAppChanged("streaming.one", 1_000L, CompanionActivityCategory.ENTERTAINMENT)
        core.onForegroundAppChanged("streaming.two", 2_000L, CompanionActivityCategory.ENTERTAINMENT)

        val decision = core.evaluate(2_100L)

        assertEquals(CompanionIntervention.GENTLE_REDIRECT, decision.intervention)
    }

    @Test
    fun unknownActivityNeverCausesAnUnrequestedInterruption() {
        val core = CompanionCore(entertainmentNudgeAfterMs = 10L)
        core.onForegroundAppChanged("unknown.app", 1_000L)

        val decision = core.evaluate(10_000L)

        assertEquals(CompanionIntervention.NONE, decision.intervention)
    }



    @Test
    fun resettingEphemeralContextClearsProtectionSignal() {
        val core = CompanionCore()
        core.onProtectionEvaluated(CompanionProtectionSignal.BLOCK_CONFIRMED, 10_000L)

        core.resetEphemeralContext()

        assertEquals(null, core.context.value.lastProtectionSignal)
        assertEquals(null, core.context.value.foregroundPackage)
    }

    @Test
    fun protectionContextStoresOnlyAbstractSignal() {
        val core = CompanionCore()
        core.onProtectionEvaluated(CompanionProtectionSignal.BLOCK_CONFIRMED, 5_000L)

        assertEquals(
            CompanionProtectionSignal.BLOCK_CONFIRMED,
            core.context.value.lastProtectionSignal
        )
        assertEquals(null, core.context.value.foregroundPackage)
    }

    @Test
    fun foregroundEventsAreDeduplicatedForSamePackage() {
        val core = CompanionCore()
        core.onForegroundAppChanged("same.app", 1_000L)
        core.onForegroundAppChanged("same.app", 2_000L)

        assertEquals(1_000L, core.context.value.activityStartedAtElapsedMs)
    }
    @Test
    fun confirmedProtectionTriggersOneFollowUpWithinCooldown() {
        val core = CompanionCore(interventionCooldownMs = 1_000L)
        val first = core.onProtectionEvaluated(CompanionProtectionSignal.BLOCK_CONFIRMED, 5_000L)
        val repeated = core.onProtectionEvaluated(CompanionProtectionSignal.BLOCK_CONFIRMED, 5_500L)
        val afterCooldown = core.onProtectionEvaluated(CompanionProtectionSignal.BLOCK_CONFIRMED, 6_100L)

        assertEquals(CompanionIntervention.PROTECTION_FOLLOW_UP, first.intervention)
        assertEquals(CompanionIntervention.NONE, repeated.intervention)
        assertEquals(CompanionIntervention.PROTECTION_FOLLOW_UP, afterCooldown.intervention)
    }

    @Test
    fun uncertainProtectionDoesNotClaimConfirmedBlock() {
        val core = CompanionCore()
        val decision = core.onProtectionEvaluated(CompanionProtectionSignal.BORDERLINE_UNCERTAIN, 5_000L)
        assertEquals(CompanionIntervention.NONE, decision.intervention)
    }
}
