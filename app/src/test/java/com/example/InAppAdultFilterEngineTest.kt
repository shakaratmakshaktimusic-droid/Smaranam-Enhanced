package com.example

import com.example.domain.InAppAdultFilterEngine
import com.example.domain.UnknownSiteClassifier
import com.example.domain.WebsiteCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Safe, text-only regression tests for the production content-protection classifiers.
 *
 * Fixtures are short synthetic metadata strings. No explicit images, videos, or browsing
 * sessions are needed to run this suite.
 */
class InAppAdultFilterEngineTest {

    @Test
    fun ordinaryEducationalContentIsAllowed() {
        val result = InAppAdultFilterEngine.evaluateCardText(
            listOf("Class 9 mathematics lesson on linear equations")
        )

        assertFalse(result.isFlagged)
    }

    @Test
    fun emptyMetadataIsAllowed() {
        assertFalse(InAppAdultFilterEngine.evaluateCardText(emptyList()).isFlagged)
        assertFalse(InAppAdultFilterEngine.evaluateQueryOrUrl("  ").isFlagged)
    }

    @Test
    fun syntheticSuggestiveSceneLabelIsFlagged() {
        val result = InAppAdultFilterEngine.evaluateCardText(listOf("kissing scene"))

        assertTrue(result.isFlagged)
    }

    @Test
    fun ageRestrictionBannerIsFlagged() {
        val result = InAppAdultFilterEngine.evaluateCardText(
            listOf("Viewer discretion is advised")
        )

        assertTrue(result.isFlagged)
    }

    @Test
    fun unicodeCompatibilityVariantsDoNotBypassTextMatching() {
        val result = InAppAdultFilterEngine.evaluateCardText(
            listOf("ｋｉｓｓｉｎｇ ｓｃｅｎｅ")
        )

        assertTrue(result.isFlagged)
    }

    @Test
    fun approvedChannelDoesNotOverrideUnsafeVideoMetadata() {
        val result = InAppAdultFilterEngine.evaluateActiveContent(
            urlOrQuery = null,
            visibleSnippets = listOf("kissing scene"),
            isApprovedYouTubeChannel = true
        )

        assertTrue(result.isFlagged)
    }

    @Test
    fun adultWebsiteSignalsAreClassifiedOnlyWhenCategoryIsEnabled() {
        val activeResult = UnknownSiteClassifier.classify(
            host = "example.test",
            fullUrl = "https://example.test/",
            visibleTextSnippets = listOf("18+ only", "adults only"),
            activeCategories = setOf(WebsiteCategory.ADULT)
        )
        val inactiveResult = UnknownSiteClassifier.classify(
            host = "example.test",
            fullUrl = "https://example.test/",
            visibleTextSnippets = listOf("18+ only", "adults only"),
            activeCategories = emptySet()
        )

        assertNotNull(activeResult)
        assertEquals(WebsiteCategory.ADULT, activeResult?.category)
        assertNull(inactiveResult)
    }
}
