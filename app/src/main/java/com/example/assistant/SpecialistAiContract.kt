package com.example.assistant

/**
 * Optional specialist boundary. The local model remains the default brain.
 * This request type deliberately has no fields for screen text, URLs from browsing,
 * accessibility nodes, screenshots, notifications, or device activity.
 */
data class SpecialistAiSource(
    val title: String,
    val url: String,
    val excerpt: String
)

data class SpecialistAiRequest(
    val prompt: String,
    val publicSources: List<SpecialistAiSource> = emptyList(),
    val userExplicitlyRequested: Boolean
)

data class SpecialistAiResponse(
    val text: String,
    val providerName: String,
    val citedUrls: List<String> = emptyList()
)

interface SpecialistAiProvider {
    suspend fun generate(request: SpecialistAiRequest): SpecialistAiResponse
}

sealed interface SpecialistAiOutcome {
    data object NotExplicitlyRequested : SpecialistAiOutcome
    data object NotConfigured : SpecialistAiOutcome
    data class Rejected(val reason: String) : SpecialistAiOutcome
    data class Completed(val response: SpecialistAiResponse) : SpecialistAiOutcome
}

/**
 * Enforces explicit user intent and a narrow data contract before any optional remote provider
 * can receive a request. No provider is configured by default.
 */
class SpecialistAiCoordinator(
    private val provider: SpecialistAiProvider? = null
) {
    suspend fun execute(request: SpecialistAiRequest): SpecialistAiOutcome {
        if (!request.userExplicitlyRequested) return SpecialistAiOutcome.NotExplicitlyRequested
        val prompt = request.prompt.trim()
        if (prompt.isBlank()) return SpecialistAiOutcome.Rejected("The specialist prompt is empty.")
        if (prompt.length > MAX_PROMPT_CHARS) {
            return SpecialistAiOutcome.Rejected("The specialist prompt is too long.")
        }
        if (request.publicSources.size > MAX_SOURCES) {
            return SpecialistAiOutcome.Rejected("Too many source excerpts were supplied.")
        }
        if (request.publicSources.any { !it.url.startsWith("https://", ignoreCase = true) }) {
            return SpecialistAiOutcome.Rejected("Only public HTTPS source links can be supplied.")
        }
        val activeProvider = provider ?: return SpecialistAiOutcome.NotConfigured
        return runCatching {
            activeProvider.generate(
                request.copy(
                    prompt = prompt,
                    publicSources = request.publicSources.map {
                        it.copy(
                            title = it.title.take(MAX_TITLE_CHARS),
                            url = it.url.take(MAX_URL_CHARS),
                            excerpt = it.excerpt.take(MAX_EXCERPT_CHARS)
                        )
                    }
                )
            )
        }.fold(
            onSuccess = { SpecialistAiOutcome.Completed(it) },
            onFailure = { SpecialistAiOutcome.Rejected("The optional specialist request failed safely.") }
        )
    }

    companion object {
        const val MAX_PROMPT_CHARS = 4_000
        const val MAX_SOURCES = 5
        private const val MAX_TITLE_CHARS = 180
        private const val MAX_URL_CHARS = 1_000
        private const val MAX_EXCERPT_CHARS = 1_000
    }
}
