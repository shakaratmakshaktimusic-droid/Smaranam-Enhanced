package com.example.assistant

import org.junit.Assert.assertTrue
import org.junit.Test

class InternetResearchEvidenceTest {
    @Test
    fun reportIncludesInspectedPageEvidenceAndSource() {
        val response = InternetResearchResponse(
            query = "climate change India",
            results = listOf(
                InternetResearchHit("Climate report", "A short result snippet.", "https://example.org/report", "example.org")
            ),
            searchedAtMs = 1L
        )
        val pages = listOf(
            InspectedResearchPage(
                title = "Climate report",
                url = "https://example.org/report",
                domain = "example.org",
                extractedText = "Climate change is affecting rainfall patterns across several regions of India. This second sentence discusses unrelated background information and does not mention the requested topic."
            )
        )

        val answer = InternetResearchService().formatResults(response, pages)
        assertTrue(answer.contains("Relevant extracted passages"))
        assertTrue(answer.contains("rainfall patterns"))
        assertTrue(answer.contains("https://example.org/report"))
        assertTrue(answer.contains("verbatim excerpts"))
    }

    @Test
    fun reportClearlyLabelsSearchSnippetsWhenNoPagesCouldBeInspected() {
        val response = InternetResearchResponse(
            query = "test",
            results = listOf(InternetResearchHit("Example", "Snippet", "https://example.org", "example.org")),
            searchedAtMs = 1L
        )
        val answer = InternetResearchService().formatResults(response)
        assertTrue(answer.contains("no full pages could be inspected"))
    }
}
