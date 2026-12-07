package com.example.assistant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchPageFetcherTest {
    @Test
    fun extractsReadableTextAndRemovesScriptNavigationAndStyle() {
        val html = """
            <html><head><title>Useful &amp; Clear Research</title><style>.x{}</style></head>
            <body><nav>Navigation should disappear</nav>
            <article><h1>Research heading</h1><p>This is a sufficiently long paragraph containing useful research evidence for the requested topic.</p>
            <script>secretInjectedText()</script><p>A second paragraph explains the evidence and its limitations in plain language.</p></article>
            </body></html>
        """.trimIndent()

        val text = ResearchPageFetcher.extractReadableText(html)
        assertFalse(text.contains("Navigation should disappear"))
        assertFalse(text.contains("secretInjectedText"))
        assertTrue(text.contains("useful research evidence"))
        assertTrue(ResearchPageFetcher.extractTitle(html).contains("Useful & Clear"))
    }

    @Test
    fun inspectsOnlyHttpsPublicResultsAndReturnsExtractedPage() = runBlocking {
        val fetcher = ResearchPageFetcher { url ->
            ResearchPagePayload(
                finalUrl = url,
                html = "<title>Verified page title</title><p>This page contains more than eighty characters of readable text for the research extraction test.</p>"
            )
        }
        val pages = fetcher.inspect(
            listOf(
                InternetResearchHit("Search title", "snippet", "https://example.org/page", "example.org"),
                InternetResearchHit("Unsafe", "snippet", "http://example.org/page", "example.org")
            )
        )

        assertEquals(1, pages.size)
        assertEquals("Verified page title", pages.single().title)
        assertTrue(pages.single().extractedText.contains("readable text"))
    }

    @Test
    fun rejectsRedirectToInsecureDestination() = runBlocking {
        val fetcher = ResearchPageFetcher {
            ResearchPagePayload("http://localhost/private", "<p>Should not be used as evidence.</p>")
        }
        val pages = fetcher.inspect(
            listOf(InternetResearchHit("Example", "snippet", "https://example.org", "example.org"))
        )
        assertTrue(pages.isEmpty())
    }

    @Test
    fun extractedTextIsBounded() {
        val html = "<p>" + "evidence ".repeat(2_000) + "</p>"
        val text = ResearchPageFetcher.extractReadableText(html)
        assertTrue(text.length <= 6_000)
    }
}
