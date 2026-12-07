package com.example.blocker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeSessionApprovalTest {

    @Test
    fun exactPreviouslyApprovedVideoCanContinueIntoFloatingPlayback() {
        assertTrue(YouTubeSessionApproval.matchesExactVideo("AbCdEf12345", "AbCdEf12345"))
    }

    @Test
    fun aDifferentVideoInTheSameAppIsNotApprovedByThePreviousSession() {
        assertFalse(YouTubeSessionApproval.matchesExactVideo("AbCdEf12345", "ZyXwVu98765"))
    }

    @Test
    fun missingOrMalformedVideoIdentityFailsClosed() {
        assertFalse(YouTubeSessionApproval.matchesExactVideo("AbCdEf12345", null))
        assertFalse(YouTubeSessionApproval.matchesExactVideo(null, "AbCdEf12345"))
        assertFalse(YouTubeSessionApproval.matchesExactVideo("short", "short"))
    }
}
