package com.example.blocker

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.FreedomApplication
import com.example.domain.BlockDecisionEngine
import com.example.domain.YouTubeClientRegistry
import com.example.domain.YouTubeStudyEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 1. Suppresses distracting notifications from non-allowlisted apps while a Freedom focus
 *    session is active and "Disable Notifications" is enabled.
 * 2. Privacy-preserving background media verification for all 5 supported YouTube clients
 *    (Official YouTube, Morphe, ReVanced/RVX, NewPipe, LibreTube): allows background audio &
 *    media controls ONLY for verified approved/subscribed channels, and stops unapproved,
 *    unknown, or uncertain background playback using strictly notification metadata (zero audio
 *    recording, zero microphone usage).
 */
class FreedomNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        instance = this
        sweepBlockedNotificationsIfActive()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isConnected.value = false
        if (instance === this) instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        if (shouldSuppress(posted.packageName)) {
            runCatching { cancelNotification(posted.key) }
            return
        }
        enforceYouTubeBackgroundAudioPolicy(posted)
    }

    fun sweepBlockedNotificationsIfActive() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        for (sbn in active) {
            if (shouldSuppress(sbn.packageName)) {
                runCatching { cancelNotification(sbn.key) }
            } else {
                enforceYouTubeBackgroundAudioPolicy(sbn)
            }
        }
    }

    private fun enforceYouTubeBackgroundAudioPolicy(sbn: StatusBarNotification) {
        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val contentConfig = container.fastStore.readContentProtectionConfig()
        if (!contentConfig.youtubeStudyModeEnabled) return

        val pkg = sbn.packageName ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(pkg)
        if (YouTubeClientRegistry.identifyClient(pkg, appLabel) == null) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return
        val isMediaStyle = notification.category == Notification.CATEGORY_TRANSPORT ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            (notification.actions?.any { act ->
                val t = act.title?.toString()?.lowercase().orEmpty()
                t.contains("pause") || t.contains("play") || t.contains("stop") || t.contains("close")
            } == true)
        if (!isMediaStyle) return

        val mediaTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        val mediaSubtitle = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()

        val approved = container.fastStore.readApprovedChannelsSnapshot()
        val hasApprovedSession = FreedomAccessibilityService.isApprovedYouTubeSessionActive(pkg)

        val shouldBlock = YouTubeStudyEngine.shouldBlockBackgroundMediaNotification(
            mediaTitle = mediaTitle,
            mediaSubtitle = mediaSubtitle,
            approved = approved,
            config = contentConfig,
            hasActiveApprovedSession = hasApprovedSession
        )
        if (!shouldBlock) return

        // Attempt clean Pause/Stop/Close via the notification's own transport action first
        notification.actions?.forEach { action ->
            val title = action.title?.toString()?.lowercase().orEmpty()
            if (title.contains("pause") || title.contains("stop") || title.contains("close")) {
                runCatching { action.actionIntent?.send() }
            }
        }
        runCatching { cancelNotification(sbn.key) }
        FreedomAccessibilityService.requestStopUnapprovedYouTubeAudio(pkg)
    }

    private fun shouldSuppress(pkg: String): Boolean {
        val container = (applicationContext as? FreedomApplication)?.container ?: return false
        val snapshot = container.fastStore.readSnapshot()
        if (!snapshot.hideBlockedNotifications) return false
        if (!snapshot.isStillActive(System.currentTimeMillis(), SystemClock.elapsedRealtime())) return false
        if (pkg == packageName) return false
        if (pkg in BlockDecisionEngine.CORE_EXEMPT_PACKAGES) return false
        if (pkg in container.installedAppsProvider.getDynamicExemptPackages()) return false
        if (pkg in snapshot.allowedPackages) return false
        return true
    }

    companion object {
        @Volatile
        private var instance: FreedomNotificationListenerService? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun sweepNow() {
            instance?.sweepBlockedNotificationsIfActive()
        }
    }
}
