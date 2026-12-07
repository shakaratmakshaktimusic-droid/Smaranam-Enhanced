package com.example.blocker

import com.example.domain.YouTubeStudyEngine

/** Strict identity check used when carrying an approved YouTube session into MINI_PLAYER or PiP. */
internal object YouTubeSessionApproval {
    fun matchesExactVideo(approvedVideoId: String?, observedVideoId: String?): Boolean {
        val approved = approvedVideoId?.trim().orEmpty()
        val observed = observedVideoId?.trim().orEmpty()
        return approved.isNotEmpty() &&
            observed.isNotEmpty() &&
            approved == observed &&
            YouTubeStudyEngine.isValidVideoId(approved)
    }
}
