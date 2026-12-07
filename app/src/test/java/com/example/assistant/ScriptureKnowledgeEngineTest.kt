package com.example.assistant

import com.example.domain.ScriptureFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptureKnowledgeEngineTest {
    private val engine = ScriptureKnowledgeEngine()

    @Test fun abbreviatedExactReferenceResolvesOnlyFromCuratedCatalog() {
        val reference = engine.findCanonicalReference("BG 18.65")
        assertEquals("bg_18_65", reference?.id)
        assertEquals(null, engine.findCanonicalReference("BG 99.99"))
    }

    @Test fun allSupportedScriptureAbbreviationsResolveCanonicalReferences() {
        assertEquals("sb_1_2_6", engine.findCanonicalReference("SB 1.2.6")?.id)
        assertEquals("cc_madhya_22_113", engine.findCanonicalReference("CC Madhya 22.113")?.id)
        assertEquals("noi_4", engine.findCanonicalReference("NOI 4")?.id)
    }

    @Test fun exactBhagavadGitaReferenceReturnsOnlyMatchingVerse() {
        val results = engine.search("Bhagavad Gita 9.27")
        assertEquals(1, results.size)
        assertEquals("bg_9_27", results.single().verse.id)
    }

    @Test fun bookFilterDoesNotReturnAnotherScriptureFamily() {
        val results = engine.search("Srimad Bhagavatam association of devotees")
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { ScriptureFilter.BHAGAVATAM.matches(it.verse.id) })
    }

    @Test fun thematicSearchFindsRelevantVerifiedPassage() {
        val results = engine.search("remember Krishna always")
        assertTrue(results.isNotEmpty())
        assertTrue(results.any { it.verse.id == "cc_madhya_22_113" || it.verse.id == "sb_2_2_36" })
    }

    @Test fun blankOrUnknownQueryDoesNotInventResults() {
        assertTrue(engine.search("   ").isEmpty())
        assertTrue(engine.search("quantum teleportation of dragons").isEmpty())
    }

    @Test fun formattedAnswerIncludesStoredCitationAndSource() {
        val match = engine.search("Bhagavad Gita 9.27").single()
        val answer = engine.formatVerifiedResults(listOf(match))
        assertTrue(answer.contains("Bhagavad-gita 9.27"))
        assertTrue(answer.contains(match.verse.vedabaseUrl))
        assertFalse(answer.contains("made-up citation"))
    }

    @Test fun emptyResultsClearlyStateCatalogLimit() {
        val answer = engine.formatVerifiedResults(emptyList())
        assertTrue(answer.contains("offline verified scripture catalog"))
        assertTrue(answer.contains("won't invent"))
    }
}
