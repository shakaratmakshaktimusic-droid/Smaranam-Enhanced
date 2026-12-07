package com.example.assistant

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates privacy-safe device/app observations for Smaranam's companion.
 *
 * This core deliberately receives summaries only. It must never receive accessibility trees,
 * screenshots, image pixels, raw URLs, page titles, or typed text.
 */
enum class CompanionActivityCategory {
    DEVOTIONAL,
    STUDY,
    ENTERTAINMENT,
    SOCIAL,
    BROWSER,
    COMMUNICATION,
    UNKNOWN
}

enum class CompanionIntervention {
    NONE,
    OFFER_BREAK,
    GENTLE_REDIRECT,
    PROTECTION_FOLLOW_UP
}

enum class CompanionProtectionSignal {
    BLOCK_CONFIRMED,
    BORDERLINE_UNCERTAIN,
    SAFE_CONTENT
}

sealed interface CompanionEvent {
    data class ForegroundAppChanged(
        val packageName: String,
        val category: CompanionActivityCategory,
        val elapsedRealtimeMs: Long
    ) : CompanionEvent

    data class ProtectionEvaluated(
        val signal: CompanionProtectionSignal,
        val elapsedRealtimeMs: Long
    ) : CompanionEvent

    data class ScreenStateChanged(
        val interactive: Boolean,
        val elapsedRealtimeMs: Long
    ) : CompanionEvent

    data class FocusSessionChanged(
        val active: Boolean,
        val elapsedRealtimeMs: Long
    ) : CompanionEvent
}

data class CompanionContext(
    val foregroundPackage: String? = null,
    val activityCategory: CompanionActivityCategory = CompanionActivityCategory.UNKNOWN,
    val activityStartedAtElapsedMs: Long = 0L,
    val lastInterventionAtElapsedMs: Long = 0L,
    val recentEntertainmentTransitions: Int = 0,
    val lastProtectionSignal: CompanionProtectionSignal? = null,
    val screenInteractive: Boolean? = null,
    val focusSessionActive: Boolean? = null,
    val lastAwarenessUpdateElapsedMs: Long = 0L
)

data class CompanionDecision(
    val intervention: CompanionIntervention,
    val reasonCode: String,
    val activityDurationMs: Long
)

/**
 * Single in-process event and decision coordinator shared by Smaranam's capabilities.
 * Category labels are supplied by trusted app configuration; package names are never uploaded.
 */
class CompanionCore(
    private val studyBreakAfterMs: Long = DEFAULT_STUDY_BREAK_MS,
    private val entertainmentNudgeAfterMs: Long = DEFAULT_ENTERTAINMENT_NUDGE_MS,
    private val interventionCooldownMs: Long = DEFAULT_INTERVENTION_COOLDOWN_MS
) {
    private val mutableContext = MutableStateFlow(CompanionContext())
    val context = mutableContext.asStateFlow()

    private val mutableEvents = MutableSharedFlow<CompanionEvent>(
        replay = 0,
        extraBufferCapacity = 32
    )
    val events = mutableEvents.asSharedFlow()

    @Synchronized
    fun onForegroundAppChanged(
        packageName: String,
        elapsedRealtimeMs: Long,
        category: CompanionActivityCategory = CompanionActivityCategory.UNKNOWN
    ): CompanionDecision {
        if (packageName.isBlank()) return noAction()

        val previous = mutableContext.value
        val sameApp = previous.foregroundPackage == packageName
        if (!sameApp) {
            val repeatedEntertainment = if (
                previous.activityCategory == CompanionActivityCategory.ENTERTAINMENT &&
                category == CompanionActivityCategory.ENTERTAINMENT
            ) previous.recentEntertainmentTransitions + 1 else 0

            mutableContext.value = previous.copy(
                foregroundPackage = packageName,
                activityCategory = category,
                activityStartedAtElapsedMs = elapsedRealtimeMs.coerceAtLeast(0L),
                recentEntertainmentTransitions = repeatedEntertainment
            )
            mutableEvents.tryEmit(
                CompanionEvent.ForegroundAppChanged(
                    packageName = packageName,
                    category = category,
                    elapsedRealtimeMs = elapsedRealtimeMs
                )
            )
        } else if (previous.activityCategory != category) {
            mutableContext.value = previous.copy(activityCategory = category)
        }

        return evaluate(elapsedRealtimeMs)
    }

    @Synchronized
    fun updateActivityCategory(
        packageName: String,
        category: CompanionActivityCategory,
        elapsedRealtimeMs: Long
    ): CompanionDecision {
        val current = mutableContext.value
        if (current.foregroundPackage != packageName) return noAction()
        mutableContext.value = current.copy(activityCategory = category)
        return evaluate(elapsedRealtimeMs)
    }

    @Synchronized
    fun onProtectionEvaluated(
        signal: CompanionProtectionSignal,
        elapsedRealtimeMs: Long
    ): CompanionDecision {
        mutableContext.value = mutableContext.value.copy(lastProtectionSignal = signal)
        mutableEvents.tryEmit(
            CompanionEvent.ProtectionEvaluated(signal, elapsedRealtimeMs)
        )

        // A confirmed block can trigger one quiet follow-up, never one notification per frame.
        // Uncertain results remain conservative inside the blocker and do not claim a block.
        if (signal != CompanionProtectionSignal.BLOCK_CONFIRMED) return noAction()
        val current = mutableContext.value
        val last = current.lastInterventionAtElapsedMs
        if (last > 0L && elapsedRealtimeMs - last < interventionCooldownMs) return noAction()
        mutableContext.value = current.copy(lastInterventionAtElapsedMs = elapsedRealtimeMs)
        return CompanionDecision(
            CompanionIntervention.PROTECTION_FOLLOW_UP,
            "PROTECTION_BLOCK_CONFIRMED",
            0L
        )
    }

    @Synchronized
    fun evaluate(elapsedRealtimeMs: Long): CompanionDecision {
        val current = mutableContext.value
        if (current.screenInteractive == false) return noAction()
        val startedAt = current.activityStartedAtElapsedMs
        if (startedAt <= 0L || elapsedRealtimeMs < startedAt) return noAction()
        val duration = elapsedRealtimeMs - startedAt

        // Devotional activity is intentionally never interrupted by routine nudges.
        val candidate = when (current.activityCategory) {
            CompanionActivityCategory.DEVOTIONAL -> noAction()
            CompanionActivityCategory.STUDY ->
                if (duration >= studyBreakAfterMs) {
                    CompanionDecision(CompanionIntervention.OFFER_BREAK, "LONG_STUDY_SESSION", duration)
                } else noAction()
            CompanionActivityCategory.ENTERTAINMENT ->
                if (duration >= entertainmentNudgeAfterMs &&
                    current.recentEntertainmentTransitions >= 1
                ) {
                    CompanionDecision(CompanionIntervention.GENTLE_REDIRECT, "REPEATED_ENTERTAINMENT", duration)
                } else noAction()
            CompanionActivityCategory.SOCIAL,
            CompanionActivityCategory.BROWSER,
            CompanionActivityCategory.COMMUNICATION,
            CompanionActivityCategory.UNKNOWN -> noAction()
        }

        if (candidate.intervention == CompanionIntervention.NONE) return candidate
        val last = current.lastInterventionAtElapsedMs
        if (last > 0L && elapsedRealtimeMs - last < interventionCooldownMs) {
            return noAction()
        }
        mutableContext.value = current.copy(lastInterventionAtElapsedMs = elapsedRealtimeMs)
        return candidate
    }

    @Synchronized
    fun onScreenStateChanged(interactive: Boolean, elapsedRealtimeMs: Long) {
        val current = mutableContext.value
        if (current.screenInteractive == interactive) return
        mutableContext.value = current.copy(
            screenInteractive = interactive,
            lastAwarenessUpdateElapsedMs = elapsedRealtimeMs
        )
        mutableEvents.tryEmit(CompanionEvent.ScreenStateChanged(interactive, elapsedRealtimeMs))
    }

    @Synchronized
    fun onFocusSessionChanged(active: Boolean, elapsedRealtimeMs: Long) {
        val current = mutableContext.value
        if (current.focusSessionActive == active) return
        mutableContext.value = current.copy(
            focusSessionActive = active,
            lastAwarenessUpdateElapsedMs = elapsedRealtimeMs
        )
        mutableEvents.tryEmit(CompanionEvent.FocusSessionChanged(active, elapsedRealtimeMs))
    }

    @Synchronized
    fun resetEphemeralContext() {
        mutableContext.value = CompanionContext()
    }

    private fun noAction(duration: Long = 0L) =
        CompanionDecision(CompanionIntervention.NONE, "NO_ACTION", duration)

    companion object {
        const val DEFAULT_STUDY_BREAK_MS = 50L * 60L * 1_000L
        const val DEFAULT_ENTERTAINMENT_NUDGE_MS = 20L * 60L * 1_000L
        const val DEFAULT_INTERVENTION_COOLDOWN_MS = 30L * 60L * 1_000L
    }
}
