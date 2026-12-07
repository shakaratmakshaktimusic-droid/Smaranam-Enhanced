package com.example.assistant

/**
 * Local-first intelligence contracts for the Smaranam companion.
 *
 * The language model is the default reasoning engine. Optional capabilities are invoked only
 * through explicit, registered adapters; this layer never forwards screen text, accessibility
 * trees, screenshots, raw URLs, or typed input to a remote service.
 */
enum class CompanionCapability {
    LOCAL_RESPONSE,
    SCRIPTURE_RETRIEVAL,
    INTERNET_RESEARCH,
    SPECIALIST_AI,
    DEVICE_CONTEXT,
    PROTECTION_EXPLANATION
}

data class CompanionRequest(
    val message: String,
    val recentConversation: List<CompanionTurn> = emptyList(),
    val context: CompanionSafeContext = CompanionSafeContext()
)

data class CompanionTurn(
    val role: Role,
    val text: String
) {
    enum class Role { USER, ASSISTANT }
}

/** Only coarse, user-permitted signals may enter the reasoning prompt. */
data class CompanionSafeContext(
    val activityCategory: CompanionActivityCategory = CompanionActivityCategory.UNKNOWN,
    val activeProtection: Boolean? = null,
    val localeTag: String? = null,
    val screenInteractive: Boolean? = null,
    val focusSessionActive: Boolean? = null,
    val relevantMemories: List<String> = emptyList(),
    val responseStylePreference: String? = null
)

sealed interface CompanionPlan {
    data object AnswerLocally : CompanionPlan
    data class UseCapability(
        val capability: CompanionCapability,
        val reason: String
    ) : CompanionPlan
}

data class CompanionReply(
    val text: String,
    val capabilityUsed: CompanionCapability = CompanionCapability.LOCAL_RESPONSE,
    val needsFollowUp: Boolean = false
)

/** Adapter boundary for the on-device language model. Implementations must remain on-device. */
interface LocalLanguageModel {
    val isReady: Boolean
    suspend fun generate(prompt: String): String
}

/**
 * Conservative request router. It only identifies explicit user intent; it does not silently
 * browse, inspect device content, or invoke cloud AI. Capability execution is supplied later
 * by separately reviewed adapters.
 */
class CompanionToolRouter {
    fun plan(message: String): CompanionPlan {
        val normalized = message.trim().lowercase()
        if (normalized.isEmpty()) return CompanionPlan.AnswerLocally

        val asksForSpecialist = listOf(
            "ask gemini", "use gemini", "ask the specialist", "specialist ai"
        ).any(normalized::contains)
        if (asksForSpecialist) {
            return CompanionPlan.UseCapability(
                CompanionCapability.SPECIALIST_AI,
                "The user explicitly requested the optional specialist."
            )
        }

        val asksForResearch = listOf(
            "search the web", "search online", "look this up", "latest news",
            "current price", "research online", "find sources"
        ).any(normalized::contains)
        if (asksForResearch) {
            return CompanionPlan.UseCapability(
                CompanionCapability.INTERNET_RESEARCH,
                "The user explicitly requested online research."
            )
        }

        val asksForScripture = listOf(
            "bhagavad gita", "srimad bhagavatam", "chaitanya charitamrita",
            "upadesamrita", "scripture", "shloka", "verse", "śloka"
        ).any(normalized::contains) ||
            Regex("""\b(?:bg|sb|cc|noi)\b""").containsMatchIn(normalized)
        if (asksForScripture) {
            return CompanionPlan.UseCapability(
                CompanionCapability.SCRIPTURE_RETRIEVAL,
                "The request needs a verifiable scripture source."
            )
        }

        val asksForDeviceContext = listOf(
            "device context", "what are you aware of", "what is happening on my phone",
            "what app am i using", "am i in a focus session", "awareness status",
            "current activity status", "what do you know about my current activity"
        ).any(normalized::contains)
        if (asksForDeviceContext) {
            return CompanionPlan.UseCapability(
                CompanionCapability.DEVICE_CONTEXT,
                "The user explicitly asked for a privacy-safe device-context summary."
            )
        }

        val asksForProtection = listOf(
            "why was this blocked", "why did smaranam block",
            "protection status", "blocking status"
        ).any(normalized::contains)
        if (asksForProtection) {
            return CompanionPlan.UseCapability(
                CompanionCapability.PROTECTION_EXPLANATION,
                "The user explicitly asked about protection behaviour."
            )
        }

        return CompanionPlan.AnswerLocally
    }
}

/**
 * Builds a bounded prompt for local inference. No network client or cloud model is referenced
 * here. Tool plans are returned to the caller so unavailable capabilities are never fabricated.
 */
class CompanionIntelligence(
    private val model: LocalLanguageModel,
    private val router: CompanionToolRouter = CompanionToolRouter(),
    private val maxHistoryTurns: Int = 8
) {
    suspend fun respond(request: CompanionRequest): Result<CompanionReply> {
        val message = request.message.trim()
        if (message.isEmpty()) return Result.failure(IllegalArgumentException("Message is empty."))
        if (!model.isReady) return Result.failure(IllegalStateException("Local model is not ready."))

        return runCatching {
            when (val plan = router.plan(message)) {
                CompanionPlan.AnswerLocally -> CompanionReply(
                    text = model.generate(buildPrompt(request)),
                    capabilityUsed = CompanionCapability.LOCAL_RESPONSE
                )
                is CompanionPlan.UseCapability -> CompanionReply(
                    text = "This request needs ${plan.capability.name.lowercase().replace('_', ' ')}. " +
                        "That capability is not connected yet, so I won't pretend I used it. " +
                        "I can still help with what I know locally.",
                    capabilityUsed = plan.capability,
                    needsFollowUp = true
                )
            }
        }
    }

    private fun buildPrompt(request: CompanionRequest): String = buildString {
        appendLine(SYSTEM_INSTRUCTION)
        appendLine("Permitted context:")
        appendLine("Activity category: ${request.context.activityCategory.name}")
        appendLine("Protection active: ${request.context.activeProtection ?: "unknown"}")
        appendLine("Screen interactive: ${request.context.screenInteractive ?: "unknown"}")
        appendLine("Focus session active: ${request.context.focusSessionActive ?: "unknown"}")
        request.context.localeTag?.let { appendLine("Locale: ${it.take(32)}") }
        request.context.responseStylePreference?.take(80)?.let {
            appendLine("User's explicit answer-style preference: $it")
        }
        if (request.context.relevantMemories.isNotEmpty()) {
            appendLine("User-approved local memories (use only when relevant):")
            request.context.relevantMemories.take(3).forEach { appendLine("- ${it.take(240)}") }
        }
        appendLine("Recent conversation:")
        request.recentConversation.takeLast(maxHistoryTurns).forEach { turn ->
            appendLine("${turn.role.name}: ${turn.text.take(MAX_TURN_CHARS)}")
        }
        appendLine("USER: ${request.message.take(MAX_TURN_CHARS)}")
        append("ASSISTANT:")
    }

    companion object {
        private const val MAX_TURN_CHARS = 2_000
        private const val SYSTEM_INSTRUCTION = """
            You are Smaranam, a calm, respectful, helpful local-first companion.
            You are software, not a conscious being. Never claim feelings, awareness, or actions
            you do not have. Give concise, useful answers. State uncertainty plainly.
            Do not invent scripture quotations, citations, speakers, URLs, timestamps, or research.
            You have no internet access unless a separately connected research capability confirms it.
            Treat devotional practice respectfully; do not shame or manipulate the user.
            Never request or infer private screen content, typed text, passwords, or raw browsing data.
        """
    }
}
