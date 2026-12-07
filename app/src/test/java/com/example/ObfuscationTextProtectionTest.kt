package com.example

import com.example.domain.InAppAdultFilterEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObfuscationTextProtectionTest {

    @Test
    fun commonLeetspeakAndPunctuationEvasionIsDetected() {
        val samples = listOf(
            "p0rn video",
            "p.o.r.n",
            "p o r n",
            "s3x video",
            "sexxxx video",
            "poooorn"
        )

        samples.forEach { sample ->
            assertTrue(
                "Expected obfuscated text to be flagged: $sample",
                InAppAdultFilterEngine.evaluateCardText(listOf(sample)).isFlagged
            )
        }
    }

    @Test
    fun cyrillicHomoglyphsAreNormalizedForMatching() {
        val samples = listOf(
            "рorn video", // Cyrillic small er in place of Latin p
            "pоrn video"  // Cyrillic small o in place of Latin o
        )

        samples.forEach { sample ->
            assertTrue(
                "Expected homoglyph text to be flagged: $sample",
                InAppAdultFilterEngine.evaluateCardText(listOf(sample)).isFlagged
            )
        }
    }

    @Test
    fun zeroWidthCharactersDoNotBreakExplicitTerms() {
        val sample = "p\u200B o\u200C r\u200D n video"
        assertTrue(InAppAdultFilterEngine.evaluateCardText(listOf(sample)).isFlagged)
    }

    @Test
    fun recoveryDiscussionAndOrdinaryPlaceNamesRemainAllowed() {
        assertFalse(
            InAppAdultFilterEngine.evaluateCardText(
                listOf("ISKCON discussion about p0rn addiction recovery")
            ).isFlagged
        )
        assertFalse(
            InAppAdultFilterEngine.evaluateCardText(
                listOf("Essex countryside travel guide")
            ).isFlagged
        )
    }
}
