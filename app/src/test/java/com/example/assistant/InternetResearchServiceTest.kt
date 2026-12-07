package com.example.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InternetResearchServiceTest {
    @Test
    fun normalizesOnlyExplicitSearchPrefix() {
        assertEquals("Krishna consciousness history", InternetResearchService.normalizeQuery("search the web for Krishna consciousness history"))
        assertEquals("latest science news", InternetResearchService.normalizeQuery(" latest science news "))
    }

    @Test
    fun parsesHttpsResultAndDecodesSearchRedirect() {
        val html = """
            <div class="result">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Farticle">
                Example &amp; Research
              </a>
              <a class="result__snippet">A useful <b>verified</b> snippet.</a>
            </div>
        """.trimIndent()

        val results = InternetResearchService.parseDuckDuckGoHtml(html)
        assertEquals(1, results.size)
        assertEquals("Example & Research", results.single().title)
        assertEquals("https://example.org/article", results.single().url)
        assertEquals("example.org", results.single().domain)
        assertTrue(results.single().snippet.contains("verified"))
    }

    @Test
    fun rejectsInsecureAndLocalResultUrls() {
        val html = """
            <a class="result__a" href="http://example.org/insecure">Insecure</a>
            <a class="result__a" href="https://localhost/private">Local</a>
            <a class="result__a" href="https://127.0.0.1/private">Loopback</a>
        """.trimIndent()

        assertTrue(InternetResearchService.parseDuckDuckGoHtml(html).isEmpty())
    }

    @Test
    fun duplicateSourcesAreReturnedOnlyOnce() {
        val html = """
            <a class="result__a" href="https://example.org/a">First</a>
            <a class="result__a" href="https://example.org/a">Duplicate</a>
        """.trimIndent()

        val results = InternetResearchService.parseDuckDuckGoHtml(html)
        assertEquals(1, results.size)
    }

    @Test
    fun blankSearchPageReturnsNoResults() {
        assertTrue(InternetResearchService.parseDuckDuckGoHtml(" ").isEmpty())
    }
}
