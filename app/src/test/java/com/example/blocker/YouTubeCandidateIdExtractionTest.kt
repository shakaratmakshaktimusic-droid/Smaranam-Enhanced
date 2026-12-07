package com.example.blocker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeCandidateIdExtractionTest {

    @Test
    fun extractsOnlyCanonicalVideoIdsFromVisibleCardUrls() {
        val (videoId, channelId) = YouTubeAccessibilityInspector.extractCanonicalIdsFromText(
            "https://www.youtube.com/watch?v=AbCdEf12345"
        )

        assertEquals("AbCdEf12345", videoId)
        assertNull(channelId)
    }

    @Test
    fun doesNotGuessVideoIdsFromTitlesOrHandles() {
        val (videoId, channelId) = YouTubeAccessibilityInspector.extractCanonicalIdsFromText(
            "A video title about Krishna and @somechannel"
        )

        assertNull(videoId)
        assertNull(channelId)
    }
}
