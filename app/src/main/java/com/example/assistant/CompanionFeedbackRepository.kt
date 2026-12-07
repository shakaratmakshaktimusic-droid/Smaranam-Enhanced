package com.example.assistant

import android.content.Context
import android.content.SharedPreferences

enum class CompanionResponseStyle(val instruction: String, val displayName: String) {
    BALANCED("Use a balanced answer with a brief explanation.", "Balanced"),
    CONCISE("Prefer concise answers and short points unless more detail is requested.", "Concise"),
    DETAILED("Give a little more explanation and useful examples when appropriate.", "Detailed")
}

data class CompanionLearningProfile(
    val responseStyle: CompanionResponseStyle,
    val helpfulFeedbackCount: Int,
    val unhelpfulFeedbackCount: Int,
    val lastUpdatedAtMs: Long
)

sealed interface CompanionFeedbackCommand {
    data class SetStyle(val style: CompanionResponseStyle) : CompanionFeedbackCommand
    data class RecordFeedback(val helpful: Boolean) : CompanionFeedbackCommand
    data object ShowProfile : CompanionFeedbackCommand
    data object Reset : CompanionFeedbackCommand
}

/** Explicit feedback/preferences only; it stores aggregate counters, never message contents. */
object CompanionFeedbackCommandParser {
    fun parse(message: String): CompanionFeedbackCommand? = when (message.trim().lowercase()) {
        "be more concise", "keep answers short", "use short points", "prefer concise answers" ->
            CompanionFeedbackCommand.SetStyle(CompanionResponseStyle.CONCISE)
        "give more detail", "explain more", "prefer detailed answers" ->
            CompanionFeedbackCommand.SetStyle(CompanionResponseStyle.DETAILED)
        "use balanced answers", "balanced answers" ->
            CompanionFeedbackCommand.SetStyle(CompanionResponseStyle.BALANCED)
        "that was helpful", "this was helpful", "good answer" ->
            CompanionFeedbackCommand.RecordFeedback(helpful = true)
        "that was not helpful", "that wasn't helpful", "not helpful" ->
            CompanionFeedbackCommand.RecordFeedback(helpful = false)
        "what have you learned about my preferences", "show learning profile" ->
            CompanionFeedbackCommand.ShowProfile
        "reset learning preferences", "reset my learning" ->
            CompanionFeedbackCommand.Reset
        else -> null
    }
}

class CompanionFeedbackRepository(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun profile(): CompanionLearningProfile = CompanionLearningProfile(
        responseStyle = runCatching {
            CompanionResponseStyle.valueOf(preferences.getString(KEY_STYLE, null).orEmpty())
        }.getOrDefault(CompanionResponseStyle.BALANCED),
        helpfulFeedbackCount = preferences.getInt(KEY_HELPFUL, 0).coerceAtLeast(0),
        unhelpfulFeedbackCount = preferences.getInt(KEY_UNHELPFUL, 0).coerceAtLeast(0),
        lastUpdatedAtMs = preferences.getLong(KEY_UPDATED, 0L).coerceAtLeast(0L)
    )

    @Synchronized
    fun setStyle(style: CompanionResponseStyle, nowMs: Long = System.currentTimeMillis()) {
        preferences.edit()
            .putString(KEY_STYLE, style.name)
            .putLong(KEY_UPDATED, nowMs)
            .apply()
    }

    @Synchronized
    fun recordFeedback(helpful: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val key = if (helpful) KEY_HELPFUL else KEY_UNHELPFUL
        val next = (preferences.getInt(key, 0).coerceAtLeast(0) + 1).coerceAtMost(MAX_FEEDBACK_COUNT)
        preferences.edit().putInt(key, next).putLong(KEY_UPDATED, nowMs).apply()
    }

    @Synchronized
    fun reset() {
        preferences.edit().clear().apply()
    }

    fun formatProfile(): String {
        val profile = profile()
        return "Your local learning preferences:\n" +
            "Answer style: ${profile.responseStyle.displayName}\n" +
            "Helpful feedback: ${profile.helpfulFeedbackCount}\n" +
            "Not-helpful feedback: ${profile.unhelpfulFeedbackCount}\n" +
            "Only these preferences and aggregate counts are stored; message text is not stored."
    }

    companion object {
        private const val PREFERENCES_NAME = "smaranam_companion_learning"
        private const val KEY_STYLE = "response_style"
        private const val KEY_HELPFUL = "helpful_feedback_count"
        private const val KEY_UNHELPFUL = "unhelpful_feedback_count"
        private const val KEY_UPDATED = "last_updated_at_ms"
        private const val MAX_FEEDBACK_COUNT = 1_000_000
    }
}
