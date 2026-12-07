package com.example.blocker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Browser
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.FreedomApplication
import com.example.assistant.CompanionProtectionSignal
import com.example.assistant.CompanionIntervention
import com.example.assistant.CompanionNudgeNotifier
import com.example.domain.BlockDecisionEngine
import com.example.domain.ContentProtectionConfig
import com.example.domain.DomainBlockMatcher
import com.example.domain.InAppAdultFilterEngine
import com.example.domain.MatureMediaCatalog
import com.example.domain.ProhibitedOttAndPiracyPolicy
import com.example.domain.SafeSearchEngine
import com.example.domain.UnknownSiteClassifier
import com.example.domain.WebsiteCategory
import com.example.domain.YouTubeChannelVerificationTracker
import com.example.domain.YouTubeClientRegistry
import com.example.domain.YouTubeStudyEngine
import com.example.domain.YouTubeSubscriptionSyncEngine
import com.example.semantic.SemanticEvaluationResult
import com.example.semantic.SemanticIntent
import com.example.vision.AiVerdict
import com.example.vision.AdaptiveVisualScheduler
import com.example.vision.toAiVerdict
import com.example.vision.MediaProjectionBurstService
import com.example.vision.MultimodalCaptionAndContextFusion
import com.example.vision.TemporalVisualRiskTracker
import com.example.vision.VisualAnalysisContext
import com.example.vision.VisualCategory
import com.example.vision.VisualDecision
import com.example.vision.VisualFrameAnalysisResult
import com.example.vision.VisualRegionAnalyzer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure zero-VPN real-time blocking engine powered by Android AccessibilityService.
 *
 * Enforces:
 *  1. Non-intrusive Home eviction + multi-pass ActivityManager.killBackgroundProcesses() +
 *     clean Freedom heads-up notification ("Blocked by Freedom. Do what matters.") for
 *     normal blocked apps & websites.
 *  2. Reliable Vivo Small Window & Mini Window / OEM floating-window & PiP teardown:
 *     - First tries Accessibility Close node click across the app window & overlapping OEM caption windows.
 *     - When the OEM draws the Small Window caption bar natively without Accessibility labels (e.g., Vivo),
 *       dispatches a real tap gesture directly on the top-right Close ("×") control — closing the window
 *       completely instead of shrinking it to a Mini Window.
 *     - For collapsed Mini Windows, taps to expand (or swipes to the bottom close zone) so it can be
 *       immediately closed and killed with killBackgroundProcesses().
 *     - Never flickers a popup overlay; only shows a rock-solid, in-place fallback shield if an unknown
 *       OEM still refuses all teardown passes after 4 attempts.
 *  3. Locked Mode 5-minute continuous Emergency Settings Waiting Room -> 3-minute unlock.
 *  4. Highest-precedence Website Allowlist, Full Internet Browsing Block across browsers &
 *     in-app WebViews, 16 hidden filter categories (<0.01ms CompactDomainIndex), and
 *     lightweight (<2ms) UnknownSiteClassifier auto-learning.
 */
class FreedomAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var overlayManager: FreedomOverlayManager

    // Re-evaluate elapsed activity time even when the foreground app does not change.
    private val companionEvaluationRunnable = object : Runnable {
        override fun run() {
            val appContainer = (applicationContext as? FreedomApplication)?.container
            val decision = appContainer?.companionCore?.evaluate(SystemClock.elapsedRealtime())
            if (decision != null && decision.intervention != CompanionIntervention.NONE) {
                CompanionNudgeNotifier.show(this@FreedomAccessibilityService, decision)
            }
            mainHandler.postDelayed(this, COMPANION_EVALUATION_INTERVAL_MS)
        }
    }

    // Per-target throttling prevents one busy package from suppressing enforcement for another.
    private val lastEnforcementTimesMs = ConcurrentHashMap<String, Long>()

    // Phase 1: Epoch, tab-fingerprint, pending-revalidation, and per-package throttle state
    private val tabRevalidationState = TabRevalidationState()

    @Volatile
    private var consecutiveScreenshotFailures: Int = 0

    @Volatile
    private var lastClassifiedUrlKey: String = ""

    @Volatile
    private var lastClassifiedEvidenceCount: Int = 0

    @Volatile
    private var lastClassifiedAttempts: Int = 0

    @Volatile
    private var lastMiniRecheckScheduledAtMs: Long = 0L

    // Per-(browserPkg, providerId, normalizedQuery) 10-minute dedup map so SafeSearch NEVER
    // reload-loops or spams new tabs even when Bing/Brave/Google strip URL params after load.
    private val recentEnforcedSafeSearchQueries = ConcurrentHashMap<String, Long>()

    // RAM-only per-browser last loaded host cache so scrolling down (which auto-hides Chrome/Brave/
    // Samsung Internet's URL bar) never drops website/category/domain enforcement.
    private data class CachedBrowserHost(
        val host: String,
        val fullUrl: String,
        val rawUrl: String?,
        val observedAtElapsedMs: Long
    )
    private val lastLoadedBrowserHosts = ConcurrentHashMap<String, CachedBrowserHost>()

    private fun resolveEffectiveWebInspection(
        pkg: String,
        raw: BrowserUrlExtractor.WebInspectionResult,
        nowElapsedMs: Long
    ): BrowserUrlExtractor.WebInspectionResult {
        if (!raw.isKnownBrowser) return raw
        if (raw.isBrowserHomeOrHistoryScreen) {
            lastLoadedBrowserHosts.remove(pkg)
            return raw
        }
        if (!raw.extractedHost.isNullOrBlank() && !raw.isUrlBarFocused) {
            if (lastLoadedBrowserHosts.size > 16) {
                val cutoff = nowElapsedMs - 180_000L
                lastLoadedBrowserHosts.entries.removeIf { it.value.observedAtElapsedMs < cutoff }
            }
            lastLoadedBrowserHosts[pkg] = CachedBrowserHost(
                host = raw.extractedHost,
                fullUrl = raw.extractedFullUrl ?: raw.extractedHost,
                rawUrl = raw.rawUrlWithQuery,
                observedAtElapsedMs = nowElapsedMs
            )
            return raw
        }
        if (raw.extractedHost.isNullOrBlank() && !raw.isUrlBarFocused) {
            val cached = lastLoadedBrowserHosts[pkg]
            if (cached != null && (nowElapsedMs - cached.observedAtElapsedMs) in 0L..180_000L) {
                return raw.copy(
                    extractedHost = cached.host,
                    extractedFullUrl = cached.fullUrl,
                    rawUrlWithQuery = cached.rawUrl
                )
            }
        }
        return raw
    }

    @Volatile
    private var lastApprovedYouTubePkg: String = ""

    @Volatile
    private var lastApprovedYouTubeSessionKey: String = ""

    @Volatile
    private var lastApprovedYouTubeWasLive: Boolean = false

    // Approval is bound to the exact verified video, never merely to the YouTube package.
    @Volatile
    private var lastApprovedYouTubeVideoId: String = ""

    @Volatile
    private var lastApprovedYouTubeTimeMs: Long = 0L

    @Volatile
    private var lastUnverifiedYouTubePkg: String = ""

    @Volatile
    private var lastUnverifiedYouTubeTimeMs: Long = 0L

    @Volatile
    private var firstUnknownYouTubeWatchPkg: String = ""

    @Volatile
    private var firstUnknownYouTubeWatchSinceMs: Long = 0L

    // 1.5s Watch-Collapse Back Lockout: once a single Back collapses Watch -> Miniplayer,
    // NEVER fire a second GLOBAL_ACTION_BACK while miniplayer close passes run (prevents
    // accidental exit to Android Home / Vivo floating-window bounce!).
    @Volatile
    private var lastWatchCollapseCutPkg: String = ""

    @Volatile
    private var lastWatchCollapseCutTimeMs: Long = 0L

    // Bounded single-hop recheck tracking for browser / third-party app evictions
    @Volatile
    private var lastEvictionRecheckPkg: String = ""

    @Volatile
    private var lastEvictionRecheckCount: Int = 0

    @Volatile
    private var lastEvictionTimeMs: Long = 0L

    private val ytVerificationTracker = YouTubeChannelVerificationTracker()

    // RAM-only cooldown for public YouTube video-ID metadata prefetches from visible candidate cards.
    private val recentCandidateVideoPrefetch = ConcurrentHashMap<String, Long>()

    /**
     * Prefetches only canonical public video IDs already exposed by visible YouTube cards.
     * Results are written to the existing local verified-video cache so a later tap can use
     * metadata already resolved in the background. No title, search query, URL, screenshot,
     * accessibility tree, or personal browsing history is sent to a remote service.
     */
    private fun prefetchVisibleYouTubeCandidates(videoIds: List<String>) {
        val container = (applicationContext as? FreedomApplication)?.container ?: return
        if (container.fastStore.readContentProtectionConfig().youtubeDataApiKey.isBlank()) return

        val now = SystemClock.elapsedRealtime()
        val candidates = videoIds.asSequence()
            .filter { YouTubeStudyEngine.isValidVideoId(it) }
            .distinct()
            .take(4)
            .filter { videoId ->
                val previous = recentCandidateVideoPrefetch[videoId]
                if (previous != null && now - previous < CANDIDATE_PREFETCH_COOLDOWN_MS) {
                    false
                } else {
                    recentCandidateVideoPrefetch[videoId] = now
                    true
                }
            }
            .toList()

        if (candidates.isEmpty()) return
        if (recentCandidateVideoPrefetch.size > 128) {
            val cutoff = now - CANDIDATE_PREFETCH_CACHE_TTL_MS
            recentCandidateVideoPrefetch.entries.removeAll { it.value < cutoff }
        }

        serviceScope.launch(Dispatchers.IO) {
            for (videoId in candidates) {
                try {
                    withTimeoutOrNull(CANDIDATE_PREFETCH_TIMEOUT_MS) {
                        container.repository.verifyAndCacheDirectVideoChannel(videoId)
                    }
                } catch (_: Exception) {
                    // A failed prefetch is never treated as approval. The active playback path
                    // performs its normal verification and conservative decision on demand.
                }
            }
        }
    }

    @Volatile
    private var persistentFloatingShieldActive: Boolean = false

    @Volatile
    private var consecutiveFloatingHits: Int = 0

    @Volatile
    private var lastFloatingPkg: String = ""

    @Volatile
    private var lastNotifiedFloatingPkg: String = ""

    private val floatingWatchdogRunnable = Runnable {
        recheckActiveWindowsNow()
    }

    // Coalesced single-shot follow-up recheck used whenever a short anti-double-action debounce
    // suppresses a duplicate Back/Home press so NO repeated attempt (#1..#50+) across Apps,
    // Websites, Searches, Images, Videos, or YouTube can EVER be silently dropped!
    private val throttledRecheckGate = ProtectionRecheckGate()
    private val throttledEnforcementRecheckRunnable = Runnable {
        // Release the gate BEFORE scanning. A retry arriving during the scan can then
        // request one trailing pass instead of being lost.
        throttledRecheckGate.beginRun()
        recheckActiveWindowsNow()
    }

    // Rate-limit heavy side effects (NotificationManager IPC, Room SQLite audit inserts,
    // AudioFocus Binder calls, and ActivityManager.killBackgroundProcesses) during rapid retries
    // so enforcement stays instant (<20ms) and NEVER slows down after 10x/20x/50x attempts!
    private val lastBlockedAlertTimesMs = ConcurrentHashMap<String, Long>()
    private val lastDbAuditTimesMs = ConcurrentHashMap<String, Long>()
    private val pendingBgKillJobs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    @Volatile
    private var lastAudioFocusPauseMs: Long = 0L

    private fun scheduleThrottledRecheck(delayMs: Long) {
        // Do not remove/reschedule an already pending scan: a continuous stream of retries
        // would otherwise keep pushing the deadline forward and starve protection forever.
        if (throttledRecheckGate.request()) {
            mainHandler.postDelayed(
                throttledEnforcementRecheckRunnable,
                delayMs.coerceIn(220L, 650L)
            )
        }
    }

    private fun showThrottledBlockedAlert(pkg: String, message: String) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastBlockedAlertTimesMs[pkg]
        if (prev != null && (now - prev) < 2_500L) return
        lastBlockedAlertTimesMs[pkg] = now
        if (lastBlockedAlertTimesMs.size > 64) {
            val cutoff = now - 60_000L
            lastBlockedAlertTimesMs.entries.removeAll { it.value < cutoff }
        }
        serviceScope.launch(Dispatchers.Default) {
            runCatching {
                FreedomBlockNotifier.showBlockedAlert(
                    context = this@FreedomAccessibilityService,
                    message = message
                )
            }
        }
    }

    private fun recordThrottledBlockEvent(
        sessionId: Long,
        blockedPackage: String,
        appLabel: String,
        reason: String
    ) {
        val key = "$blockedPackage:$reason"
        val now = SystemClock.elapsedRealtime()
        val prev = lastDbAuditTimesMs[key]
        if (prev != null && (now - prev) < 3_000L) return
        lastDbAuditTimesMs[key] = now
        if (lastDbAuditTimesMs.size > 96) {
            val cutoff = now - 60_000L
            lastDbAuditTimesMs.entries.removeAll { it.value < cutoff }
        }
        val container = (applicationContext as? FreedomApplication)?.container ?: return
        serviceScope.launch(Dispatchers.IO) {
            runCatching {
                container.repository.recordBlockEvent(
                    sessionId = sessionId,
                    packageName = blockedPackage,
                    appLabel = appLabel,
                    reason = reason
                )
            }
        }
    }

    // On-device LiteRT visual capture state (zero-delay explicit block + borderline burst recheck)
    private val visualCaptureInFlight = AtomicBoolean(false)

    @Volatile
    private var lastVisualCaptureElapsedMs: Long = 0L

    @Volatile
    private var activeVisualForegroundPkg: String = ""

    @Volatile
    private var lastVisualContentKey: String = ""

    @Volatile
    private var lastScrollOrTransitionElapsedMs: Long = 0L

    @Volatile
    private var delayedImageRecheckPendingKey: String = ""

    @Volatile
    private var isStaticVideoBackoffActive: Boolean = false

    @Volatile
    private var pendingVideoSceneCutBurst: Boolean = false

    @Volatile
    private var uncertainStaticRecheckCount: Int = 0

    private val visualScreenshotCallbackExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SmaranamShotCb").apply { isDaemon = true }
    }

    private val visualRecheckRunnable = Runnable {
        recheckActiveWindowsNow()
    }

    private val delayedImageRecheckRunnable = Runnable {
        recheckActiveWindowsNow()
    }

    private val trailingContentRecheckGate = ProtectionRecheckGate()
    private val trailingContentRecheckRunnable = Runnable {
        trailingContentRecheckGate.beginRun()
        recheckActiveWindowsNow()
    }

    private fun scheduleTrailingContentRecheck(delayMs: Long) {
        // Schedule on the leading edge: rapid clicks/content events must not starve the scan.
        if (trailingContentRecheckGate.request()) {
            mainHandler.postDelayed(trailingContentRecheckRunnable, delayMs.coerceIn(100L, 700L))
        }
    }

    private val screenshotRetryRunnable = Runnable {
        recheckActiveWindowsNow()
    }

    private val evictionRecheckGate = ProtectionRecheckGate()
    private val evictionFollowUpRecheckRunnable = Runnable {
        evictionRecheckGate.beginRun()
        recheckActiveWindowsNow()
    }

    private fun scheduleEvictionFollowUpRecheck(delayMs: Long) {
        if (evictionRecheckGate.request()) {
            mainHandler.postDelayed(evictionFollowUpRecheckRunnable, delayMs.coerceIn(220L, 650L))
        }
    }

    private val visualIdleUnloadRunnable = Runnable {
        val container = (applicationContext as? FreedomApplication)?.container ?: return@Runnable
        serviceScope.launch {
            container.visualClassifier.releaseIdleModels(force = false)
        }
    }

    @Volatile
    private var lastScheduleReconcileElapsedMs: Long = 0L

    @Volatile
    private var timeReceiverRegistered: Boolean = false

    private val scheduleTransitionRunnable = Runnable {
        val container = (applicationContext as? FreedomApplication)?.container ?: return@Runnable
        val nextWall = container.fastStore.getNextScheduleTransitionWallMs()
        val nowWall = System.currentTimeMillis()
        if (nextWall > 0L && nowWall >= nextWall) {
            requestScheduleReconciliation(force = true)
        } else if (nextWall > nowWall) {
            // Re-arm for remaining duration (guards against uptimeMillis pausing during deep sleep)
            armNextScheduleTransitionTimer(nextWall)
        }
    }

    private val timeAndScreenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val container = (applicationContext as? FreedomApplication)?.container ?: return
            val nowWall = System.currentTimeMillis()
            val nowElapsed = SystemClock.elapsedRealtime()
            val snapshot = container.fastStore.readSnapshot()
            val nextWall = container.fastStore.getNextScheduleTransitionWallMs()

            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    container.companionCore.onScreenStateChanged(
                        interactive = false,
                        elapsedRealtimeMs = nowElapsed
                    )
                    mainHandler.removeCallbacks(visualRecheckRunnable)
                    mainHandler.removeCallbacks(delayedImageRecheckRunnable)
                    mainHandler.removeCallbacks(trailingContentRecheckRunnable)
                    trailingContentRecheckGate.cancel()
                    mainHandler.removeCallbacks(screenshotRetryRunnable)
                    mainHandler.removeCallbacks(evictionFollowUpRecheckRunnable)
                    evictionRecheckGate.cancel()
                    mainHandler.removeCallbacks(visualIdleUnloadRunnable)
                    if (::overlayManager.isInitialized) {
                        overlayManager.dismissTransientInspectionVeil()
                    }
                    tabRevalidationState.onScreenLifecycleBoundary()
                    lastVisualContentKey = ""
                    delayedImageRecheckPendingKey = ""
                    consecutiveScreenshotFailures = 0
                    container.visualDecisionEngine.reset()
                    container.semanticIntentEngine.clearContext()
                    container.visualClassifier.verdictCache.clearAll()
                    serviceScope.launch {
                        container.visualClassifier.releaseIdleModels(force = true)
                    }
                }
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED -> {
                    requestScheduleReconciliation(force = true)
                }
                Intent.ACTION_TIME_TICK,
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    if (action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT) {
                        container.companionCore.onScreenStateChanged(
                            interactive = true,
                            elapsedRealtimeMs = nowElapsed
                        )
                        tabRevalidationState.onScreenLifecycleBoundary()
                        lastVisualContentKey = ""
                        delayedImageRecheckPendingKey = ""
                        container.visualClassifier.invalidateFrameCache()
                        scheduleTrailingContentRecheck(180L)
                    }
                    val transitionDue = nextWall > 0L && nowWall >= nextWall
                    val activeJustExpired = snapshot.isActive && !snapshot.isStillActive(nowWall, nowElapsed)
                    if (transitionDue || activeJustExpired) {
                        requestScheduleReconciliation(force = true)
                    } else if (nextWall > nowWall) {
                        armNextScheduleTransitionTimer(nextWall)
                    }
                }
            }
        }
    }

    private fun registerTimeAndScreenReceiver() {
        if (timeReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                timeAndScreenReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            timeReceiverRegistered = true
        }
    }

    private fun unregisterTimeAndScreenReceiver() {
        if (!timeReceiverRegistered) return
        runCatching { unregisterReceiver(timeAndScreenReceiver) }
        timeReceiverRegistered = false
    }

    private fun armNextScheduleTransitionTimer(nextWallMs: Long) {
        mainHandler.removeCallbacks(scheduleTransitionRunnable)
        if (nextWallMs <= 0L) return
        val nowWall = System.currentTimeMillis()
        val remainingMs = nextWallMs - nowWall
        if (remainingMs <= 0L) {
            requestScheduleReconciliation(force = false)
            return
        }
        // Cap single postDelayed chunk at 10 minutes so Doze / deep-sleep clock drift
        // can never delay a recurring schedule start; re-arms cleanly until exact trigger.
        val delayMs = minOf(
            remainingMs + SessionAlarmScheduler.BOUNDARY_SAFETY_MARGIN_MS,
            10L * 60L * 1_000L
        ).coerceAtLeast(250L)
        mainHandler.postDelayed(scheduleTransitionRunnable, delayMs)
    }

    private fun requestScheduleReconciliation(force: Boolean) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!force && nowElapsed - lastScheduleReconcileElapsedMs < 2_500L) return
        lastScheduleReconcileElapsedMs = nowElapsed
        val container = (applicationContext as? FreedomApplication)?.container ?: return
        serviceScope.launch {
            runCatching {
                container.repository.reconcileSessionState()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlayManager = FreedomOverlayManager(this)
        FreedomBlockNotifier.ensureChannel(this)
        _isRunning.value = true
        instance = this
        registerTimeAndScreenReceiver()
        // Pre-warm Stage 1 explicit visual model asynchronously so the very first opened image
        // pays zero cold-initialization latency, and warm dynamic browser discovery cache.
        (applicationContext as? FreedomApplication)?.container?.let { container ->
            container.installedAppsProvider.getInstalledBrowserPackages(forceRefresh = true)
            if (container.fastStore.readContentProtectionConfig().visualProtectionEnabled) {
                container.visualClassifier.warmUpAsync()
            }
        }
        // Immediately reconcile schedules & arm transition timer even if OS restarted
        // the AccessibilityService in the background without opening Smaranam.
        requestScheduleReconciliation(force = true)
        mainHandler.removeCallbacks(companionEvaluationRunnable)
        mainHandler.postDelayed(companionEvaluationRunnable, COMPANION_EVALUATION_INTERVAL_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventType = event.eventType
        val eventPkg = event.packageName?.toString()
        val eventClass = event.className?.toString()
        val now = SystemClock.elapsedRealtime()

        val container = (applicationContext as? FreedomApplication)?.container

        // Feed only foreground-package transitions to the companion coordinator. No view text,
        // URLs, accessibility nodes, screenshots, or image data are shared with this layer.
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            if (!eventPkg.isNullOrBlank()) {
                container?.let { appContainer ->
                    appContainer.companionCore.onForegroundAppChanged(
                        packageName = eventPkg,
                        elapsedRealtimeMs = now,
                        category = appContainer.companionActivityClassifier.classify(eventPkg)
                    )
                }
            }
        }

        val dynamicBrowsers = container
            ?.installedAppsProvider
            ?.getInstalledBrowserPackages()
            .orEmpty()
        val isPriorityEvent = !eventPkg.isNullOrBlank() && (
            eventPkg.contains("youtube", ignoreCase = true) ||
                eventPkg.contains("morphe", ignoreCase = true) ||
                eventPkg.contains("newpipe", ignoreCase = true) ||
                eventPkg.contains("libretube", ignoreCase = true) ||
                BrowserUrlExtractor.isGoogleAppPackage(eventPkg) ||
                BrowserUrlExtractor.isBrowserPackage(eventPkg, dynamicBrowsers)
            )

        // Cheaply ignore view click/selection/focus events from non-target apps (zero overhead)
        val isInteractiveNavEvent = eventType == AccessibilityEvent.TYPE_VIEW_CLICKED ||
            eventType == AccessibilityEvent.TYPE_VIEW_SELECTED ||
            eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED
        if (isInteractiveNavEvent) {
            if (!isPriorityEvent) return
            lastScrollOrTransitionElapsedMs = now
            tabRevalidationState.onForegroundTransition(eventPkg, forceVisualBypass = true)
            delayedImageRecheckPendingKey = ""
            container?.visualClassifier?.invalidateFrameCache(eventPkg.orEmpty())
            // Schedule a brief follow-up scan after click/tab selection finishes rendering
            scheduleTrailingContentRecheck(160L)
        } else if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            lastScrollOrTransitionElapsedMs = now
            tabRevalidationState.onForegroundTransition(eventPkg, forceVisualBypass = true)
            if (isPriorityEvent) {
                delayedImageRecheckPendingKey = ""
                container?.visualClassifier?.invalidateFrameCache(eventPkg.orEmpty())
            }
        } else if (eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            lastScrollOrTransitionElapsedMs = now
        }

        // Per-package throttle with trailing debounce for priority apps so SystemUI or overlay
        // events can NEVER drop a Google App, browser, or YouTube tab-switch event.
        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            isInteractiveNavEvent
        ) {
            val minInterval = if (isPriorityEvent) 110L else 220L
            if (!tabRevalidationState.shouldAllowContentEvent(eventPkg, now, minInterval)) {
                if (isPriorityEvent) {
                    scheduleTrailingContentRecheck(115L)
                }
                return
            }
        }

        scanAllWindowsAndEnforce(eventPkg, eventClass)
    }

    fun recheckActiveWindowsNow() {
        scanAllWindowsAndEnforce(null, null)
    }

    private fun scanAllWindowsAndEnforce(
        triggerPackage: String?,
        triggerClassName: String?
    ) {
        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val snapshot = container.fastStore.readSnapshot()
        val contentConfig = container.fastStore.readContentProtectionConfig()
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()

        val isSessionActive = snapshot.isStillActive(nowWall, nowElapsed)
        container.companionCore.onFocusSessionChanged(
            active = isSessionActive,
            elapsedRealtimeMs = nowElapsed
        )
        val isStrictActive = isSessionActive && snapshot.strictMode

        // O(1) self-healing schedule wakeup: if a recurring/later schedule start or end
        // timestamp has arrived (even when AlarmManager was throttled by OEM/Doze or exact
        // alarms are off), trigger background reconciliation immediately without app open.
        val nextTransitionWallMs = container.fastStore.getNextScheduleTransitionWallMs()
        if ((nextTransitionWallMs > 0L && nowWall >= nextTransitionWallMs) ||
            (snapshot.isActive && !isSessionActive)
        ) {
            requestScheduleReconciliation(force = false)
        }

        val (screenWidth, screenHeight) = getActualDisplayDimensions()

        val allWindows = runCatching { windows }.getOrNull().orEmpty()

        // If NO timed focus session is active, run silent always-on SafeSearch,
        // Multilingual Adult/Mature-Media Protection, and (when enabled) YouTube Study Mode.
        if (!isSessionActive) {
            clearFloatingShieldAndCounters()
            evaluateAlwaysOnContentProtection(
                allWindows = allWindows,
                triggerPackage = triggerPackage,
                triggerClassName = triggerClassName,
                contentConfig = contentConfig,
                allowedWebPatterns = snapshot.allowedWebPatterns,
                strictMode = false,
                sessionId = -1L,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
            return
        }

        val hasSplitDivider = allWindows.any {
            it.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
        }

        val observedWindows = mutableListOf<BlockDecisionEngine.ObservedWindow>()
        val windowNodesByPkg = HashMap<String, Pair<AccessibilityNodeInfo?, Rect>>()
        var webRootForClassifier: Pair<AccessibilityNodeInfo, BrowserUrlExtractor.WebInspectionResult>? = null

        val shouldInspectWebContent =
            snapshot.fullInternetBrowsingBlock ||
                snapshot.blockedWebCategories.isNotEmpty() ||
                snapshot.customBlockedDomains.isNotEmpty()

        val dynamicBrowsers = container.installedAppsProvider.getInstalledBrowserPackages()

        for (win in allWindows) {
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { win.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (pkg.isBlank()) continue

            val isPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                win.isInPictureInPictureMode
            } else {
                false
            }

            val bounds = Rect()
            win.getBoundsInScreen(bounds)
            // Detect Vivo Small Window, Vivo Mini Window, ColorOS Flexible Window, MIUI Floating Window
            val isFloating = !isPip && !hasSplitDivider &&
                bounds.width() > 0 && bounds.height() > 0 &&
                (bounds.width() < (screenWidth * 0.94f) || bounds.height() < (screenHeight * 0.86f))

            if (isFloating || isPip) {
                windowNodesByPkg[pkg] = root to Rect(bounds)
            }

            val classForWindow = if (pkg == triggerPackage) triggerClassName else null
            val rawWebInspection = if (shouldInspectWebContent &&
                (pkg in snapshot.allowedPackages || BrowserUrlExtractor.isBrowserPackage(pkg, dynamicBrowsers))
            ) {
                BrowserUrlExtractor.inspectWindow(root, pkg, classForWindow, dynamicBrowsers)
            } else {
                BrowserUrlExtractor.WebInspectionResult(
                    isKnownBrowser = BrowserUrlExtractor.isBrowserPackage(pkg, dynamicBrowsers)
                )
            }
            val webInspection = resolveEffectiveWebInspection(pkg, rawWebInspection, nowElapsed)

            if (webRootForClassifier == null && !webInspection.extractedHost.isNullOrBlank() && !webInspection.isUrlBarFocused) {
                webRootForClassifier = root to webInspection
            }

            observedWindows.add(
                BlockDecisionEngine.ObservedWindow(
                    packageName = pkg,
                    windowClassName = classForWindow,
                    extractedHost = webInspection.extractedHost,
                    extractedFullUrl = webInspection.extractedFullUrl,
                    isKnownBrowser = webInspection.isKnownBrowser,
                    isCustomTabOrWebView = webInspection.isCustomTabOrWebView,
                    isUrlBarFocused = webInspection.isUrlBarFocused,
                    isPictureInPicture = isPip,
                    isFloatingWindow = isFloating,
                    isSplitScreenActive = hasSplitDivider
                )
            )
        }

        // Fallback if window enumeration returned empty
        if (observedWindows.isEmpty() && !triggerPackage.isNullOrBlank()) {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            val rawWebInspection = if (shouldInspectWebContent) {
                BrowserUrlExtractor.inspectWindow(root, triggerPackage, triggerClassName, dynamicBrowsers)
            } else {
                BrowserUrlExtractor.WebInspectionResult(
                    isKnownBrowser = BrowserUrlExtractor.isBrowserPackage(triggerPackage, dynamicBrowsers)
                )
            }
            val webInspection = resolveEffectiveWebInspection(triggerPackage, rawWebInspection, nowElapsed)
            if (root != null && !webInspection.extractedHost.isNullOrBlank() && !webInspection.isUrlBarFocused) {
                webRootForClassifier = root to webInspection
            }
            observedWindows.add(
                BlockDecisionEngine.ObservedWindow(
                    packageName = triggerPackage,
                    windowClassName = triggerClassName,
                    extractedHost = webInspection.extractedHost,
                    extractedFullUrl = webInspection.extractedFullUrl,
                    isKnownBrowser = webInspection.isKnownBrowser,
                    isCustomTabOrWebView = webInspection.isCustomTabOrWebView,
                    isUrlBarFocused = webInspection.isUrlBarFocused
                )
            )
        }

        if (observedWindows.isEmpty()) return

        val dynamicExempt = container.installedAppsProvider.getDynamicExemptPackages()
        var decision = BlockDecisionEngine.evaluateWindows(
            windows = observedWindows,
            snapshot = snapshot,
            domainIndex = container.domainIndex,
            ownPackageName = packageName,
            dynamicExemptPackages = dynamicExempt,
            nowWallMs = nowWall,
            nowElapsedRealtimeMs = nowElapsed
        )

        // Stage 2: Lightweight (<2ms) UnknownSiteClassifier — runs ONLY once per newly navigated unknown URL
        if (decision is BlockDecisionEngine.Decision.Allow &&
            snapshot.autoDetectUnknownSites &&
            snapshot.blockedWebCategories.isNotEmpty()
        ) {
            val pair = webRootForClassifier
            if (pair != null) {
                val (root, webInfo) = pair
                val host = webInfo.extractedHost
                val fullUrl = webInfo.extractedFullUrl ?: host
                if (!host.isNullOrBlank() &&
                    !DomainBlockMatcher.isAllowedByWebsiteAllowlist(host, fullUrl, snapshot.allowedWebPatterns)
                ) {
                    val urlKey = "${host}:${fullUrl?.hashCode()}"
                    val isNewUrl = urlKey != lastClassifiedUrlKey
                    val shouldCheckDelayedDom = !isNewUrl &&
                        lastClassifiedAttempts < 2 &&
                        lastClassifiedEvidenceCount < 6
                    if (isNewUrl || shouldCheckDelayedDom) {
                        val evidence = BrowserUrlExtractor.collectCombinedContentEvidence(
                            root = root,
                            displayWidth = screenWidth,
                            displayHeight = screenHeight,
                            maxPageSnippets = 40,
                            maxCards = 14,
                            maxTotalEvidence = 56
                        ).mergedEvidence
                        if (shouldEvaluateUnknownSiteClassification(
                                isNewUrl = isNewUrl,
                                lastEvidenceCount = lastClassifiedEvidenceCount,
                                lastAttempts = lastClassifiedAttempts,
                                currentEvidenceCount = evidence.size
                            )
                        ) {
                            lastClassifiedUrlKey = urlKey
                            lastClassifiedEvidenceCount = evidence.size
                            lastClassifiedAttempts = if (isNewUrl) 1 else (lastClassifiedAttempts + 1)
                            val match = UnknownSiteClassifier.classify(
                                host = host,
                                fullUrl = fullUrl ?: host,
                                visibleTextSnippets = evidence,
                                activeCategories = snapshot.blockedWebCategories
                            )
                            if (match != null) {
                                val hash64 = DomainBlockMatcher.fnv1a64(match.normalizedHost)
                                container.domainIndex.addAutoLearnedHash(match.category, hash64)
                                serviceScope.launch {
                                    container.repository.recordAutoLearnedDomainHash(hash64, match.category)
                                }
                                val pkg = root.packageName?.toString() ?: triggerPackage.orEmpty()
                                decision = BlockDecisionEngine.Decision.BlockWebsite(
                                    packageName = pkg,
                                    categoryTitle = "${match.category.title} (Auto-Detected)",
                                    isMultiWindowOrPip = hasSplitDivider
                                )
                            }
                        }
                    }
                }
            }
        }

        when (decision) {
            is BlockDecisionEngine.Decision.Allow -> {
                clearFloatingShieldAndCounters()
                evaluateAlwaysOnContentProtection(
                    allWindows = allWindows,
                    triggerPackage = triggerPackage,
                    triggerClassName = triggerClassName,
                    contentConfig = contentConfig,
                    allowedWebPatterns = snapshot.allowedWebPatterns,
                    strictMode = isStrictActive,
                    sessionId = snapshot.sessionId,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight
                )
            }

            is BlockDecisionEngine.Decision.BlockApp -> {
                if (decision.isFloatingWindow || decision.isPictureInPicture) {
                    val pair = windowNodesByPkg[decision.packageName]
                    enforceFloatingOrPipTeardown(
                        blockedPackage = decision.packageName,
                        targetRoot = pair?.first,
                        targetBounds = pair?.second,
                        allWindows = allWindows,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        isPip = decision.isPictureInPicture,
                        snapshot = snapshot
                    )
                } else {
                    clearFloatingShieldAndCounters()
                    enforceQuietAppBlock(
                        blockedPackage = decision.packageName,
                        reason = if (decision.isSystemTamperLock) {
                            "System app locked during Locked Mode"
                        } else if (decision.isMultiWindowOrPip) {
                            "Blocked split-screen app"
                        } else {
                            "Blocked by Allowlist"
                        },
                        notificationText = if (decision.isSystemTamperLock) {
                            "Locked by Freedom during Locked Mode. Stay focused."
                        } else {
                            "Blocked by Freedom. Do what matters."
                        },
                        snapshot = snapshot,
                        isSplitScreen = decision.isMultiWindowOrPip
                    )
                }
            }

            is BlockDecisionEngine.Decision.BlockBrowsing -> {
                clearFloatingShieldAndCounters()
                enforceQuietWebBlock(
                    blockedPackage = decision.packageName,
                    isInAppWebView = decision.isInAppWebView,
                    killBrowserProcess = !decision.isInAppWebView,
                    reason = if (decision.isInAppWebView) {
                        "In-app web link blocked"
                    } else {
                        "Full internet browsing block active"
                    },
                    notificationText = "Browsing blocked by Freedom. Do what matters.",
                    snapshot = snapshot
                )
            }

            is BlockDecisionEngine.Decision.BlockWebsite -> {
                clearFloatingShieldAndCounters()
                enforceQuietWebBlock(
                    blockedPackage = decision.packageName,
                    isInAppWebView = true,
                    killBrowserProcess = false,
                    reason = "Website blocked (${decision.categoryTitle})",
                    notificationText = "Website blocked by Freedom. Do what matters.",
                    snapshot = snapshot
                )
            }

            is BlockDecisionEngine.Decision.RequireSettingsWait -> {
                clearFloatingShieldAndCounters()
                enforceSettingsWaitingRoom(
                    blockedPackage = decision.packageName,
                    matchedRoute = decision.matchedRoute,
                    snapshot = snapshot
                )
            }
        }
    }

    /**
     * Quietly evicts a blocked fullscreen/split-screen app to Home, pauses its active media audio,
     * terminates its background processes across multiple passes, and shows a clean heads-up notification.
     */
    private fun enforceQuietAppBlock(
        blockedPackage: String,
        reason: String,
        notificationText: String,
        snapshot: BlockDecisionEngine.ActiveBlockSnapshot,
        isSplitScreen: Boolean = false
    ) {
        val key = "app:$blockedPackage"
        if (shouldThrottle(key, 320L)) {
            scheduleThrottledRecheck(360L)
            return
        }

        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(blockedPackage)

        // 1. Immediately evict to Home screen & briefly claim transient audio focus so reels/music pause.
        performGlobalAction(GLOBAL_ACTION_HOME)
        pauseEvictedMediaAudio()

        // 2. Android may ignore killBackgroundProcesses while a task remains foreground.
        // Re-check once after the transition settles (faster for split-screen); if the blocked app
        // is still visible, issue one bounded second eviction (never an unbounded retry loop).
        scheduleBackgroundProcessKill(blockedPackage)
        val recheckDelayMs = if (isSplitScreen) 450L else 850L
        mainHandler.postDelayed({
            // Re-verify the blocking session is still active before issuing the bounded retry
            val freshSnapshot = container.fastStore.readSnapshot()
            if (!freshSnapshot.isActive) return@postDelayed
            if (freshSnapshot.remainingMillis(System.currentTimeMillis(), SystemClock.elapsedRealtime()) <= 0L) {
                return@postDelayed
            }
            if (blockedPackage in freshSnapshot.allowedPackages) return@postDelayed

            val stillVisible = runCatching {
                windows.any { window ->
                    if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@any false
                    val root = window.root ?: return@any false
                    try {
                        root.packageName?.toString() == blockedPackage
                    } finally {
                        runCatching { root.recycle() }
                    }
                }
            }.getOrDefault(false)
            if (stillVisible) {
                performGlobalAction(GLOBAL_ACTION_HOME)
                pauseEvictedMediaAudio()
                scheduleBackgroundProcessKill(blockedPackage)
            }
        }, recheckDelayMs)

        // 3. Clean heads-up focus notification (rate-limited so rapid retries never stall NotificationManager IPC)
        showThrottledBlockedAlert(blockedPackage, notificationText)

        // 4. Coalesced audit log write on IO dispatcher (eliminates SQLite write storms under rapid retries)
        recordThrottledBlockEvent(
            sessionId = snapshot.sessionId,
            blockedPackage = blockedPackage,
            appLabel = appLabel,
            reason = reason
        )
    }

    /**
     * Briefly requests transient Android AudioFocus off the main thread (debounced 600ms) so any
     * media player (Reels, TikTok, Spotify, Podcasts, browser video) yields and pauses cleanly
     * without piling up AudioService Binder IPC during rapid retries.
     */
    private fun pauseEvictedMediaAudio() {
        val now = SystemClock.elapsedRealtime()
        if ((now - lastAudioFocusPauseMs) < 600L) return
        lastAudioFocusPauseMs = now
        serviceScope.launch(Dispatchers.IO) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@launch
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setOnAudioFocusChangeListener { }
                        .build()
                    am.requestAudioFocus(req)
                    kotlinx.coroutines.delay(240L)
                    runCatching { am.abandonAudioFocusRequest(req) }
                } else {
                    @Suppress("DEPRECATION")
                    am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    kotlinx.coroutines.delay(240L)
                    @Suppress("DEPRECATION")
                    runCatching { am.abandonAudioFocus(null) }
                }
            }
        }
    }

    /**
     * Reliable, flicker-free teardown for Vivo Small Window & Mini Window, ColorOS Flexible Window,
     * MIUI Floating Window, and Android Picture-in-Picture:
     *  - Never flashes or recreates a full-screen overlay while closing.
     *  - Uses Accessibility Close node clicks first, then real dispatchGesture() taps on the Small
     *    Window's top-right "×" button (and expand/drag-to-close gestures for Mini Windows).
     *  - Kills background processes AFTER the floating window leaves foreground so Android actually
     *    terminates the process.
     */
    private fun enforceFloatingOrPipTeardown(
        blockedPackage: String,
        targetRoot: AccessibilityNodeInfo?,
        targetBounds: Rect?,
        allWindows: List<AccessibilityWindowInfo>,
        screenWidth: Int,
        screenHeight: Int,
        isPip: Boolean,
        snapshot: BlockDecisionEngine.ActiveBlockSnapshot
    ) {
        // If fallback shield is already up and steady for this same blocked package, do NOT re-add or flicker!
        if (persistentFloatingShieldActive && lastFloatingPkg == blockedPackage && overlayManager.isVisible) {
            return
        }

        val key = "float:$blockedPackage:$isPip"
        if (shouldThrottle(key, 320L)) {
            scheduleThrottledRecheck(360L)
            return
        }

        if (lastFloatingPkg == blockedPackage) {
            consecutiveFloatingHits++
        } else {
            lastFloatingPkg = blockedPackage
            consecutiveFloatingHits = 1
        }

        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(blockedPackage)

        val isMiniWindow = !isPip && targetBounds != null &&
            (targetBounds.width() < (screenWidth * 0.45f) || targetBounds.height() < (screenHeight * 0.36f))

        // PiP is a system-managed surface: never guess its close-button coordinates or send
        // global Back. First request the platform's accessibility dismiss action, then look
        // only for explicitly identified close controls. OEM freeform windows retain their
        // existing gesture fallback because their caption controls are different.
        val clickedClose = if (isPip) {
            attemptDismissPictureInPicture(targetRoot, targetBounds, allWindows)
        } else {
            attemptCloseFloatingOrPipWindow(
                targetRoot = targetRoot,
                targetBounds = targetBounds,
                allWindows = allWindows
            )
        }

        // Coordinate gestures are reserved for OEM freeform windows, never Android PiP.
        if (!isPip && !clickedClose && targetBounds != null) {
            val density = resources.displayMetrics.density
            if (isMiniWindow) {
                when (consecutiveFloatingHits) {
                    1 -> {
                        // Tap center of Vivo Mini Window to expand it into Small Window / Fullscreen
                        // where either × or GLOBAL_ACTION_HOME immediately closes & kills it!
                        dispatchTapGesture(
                            x = targetBounds.exactCenterX().coerceIn(8f, screenWidth - 8f),
                            y = targetBounds.exactCenterY().coerceIn(8f, screenHeight - 8f)
                        )
                    }
                    else -> {
                        // Drag Mini Window smoothly down to Vivo's bottom-center Close drop zone
                        dispatchDragGesture(
                            startX = targetBounds.exactCenterX().coerceIn(8f, screenWidth - 8f),
                            startY = targetBounds.exactCenterY().coerceIn(8f, screenHeight - 8f),
                            endX = screenWidth * 0.5f,
                            endY = screenHeight * 0.90f,
                            durationMs = 260L
                        )
                    }
                }
            } else {
                // Vivo Small Window / OEM Freeform Window / PiP: tap top-right Close ("×") icon!
                // Vary vertical offset cleanly across attempts to cover both inside-bounds caption bars
                // (standard Vivo Funtouch/OriginOS) and above-bounds caption decorations.
                val tapX = (targetBounds.right - 22f * density).coerceIn(16f, screenWidth - 16f)
                val tapY = when (consecutiveFloatingHits) {
                    1 -> targetBounds.top + 20f * density
                    2 -> targetBounds.top + 30f * density
                    3 -> targetBounds.top - 16f * density
                    else -> targetBounds.top + 24f * density
                }.coerceIn(16f, screenHeight - 16f)

                dispatchTapGesture(x = tapX, y = tapY)
            }
        } else if (!isPip && !clickedClose) {
            // Back can dismiss an unrelated screen or trigger system navigation; do not
            // use it as a blind PiP/freeform close fallback.
            performGlobalAction(GLOBAL_ACTION_BACK)
        }

        // Step 3: Schedule staggered background process termination AFTER the window closes
        scheduleBackgroundProcessKill(blockedPackage)

        // Step 4: Post clean notification ONCE per floating block incident (no spam on retries)
        if (lastNotifiedFloatingPkg != blockedPackage) {
            lastNotifiedFloatingPkg = blockedPackage
            FreedomBlockNotifier.showBlockedAlert(
                context = this,
                message = "Blocked by Freedom. Do what matters."
            )
        }

        // Step 5: Only if the OEM STILL refuses all 4 real close/gesture attempts, show ONE steady,
        // non-flickering fallback shield and stop the watchdog loop while the shield is up.
        if (consecutiveFloatingHits >= 5) {
            mainHandler.removeCallbacks(floatingWatchdogRunnable)
            persistentFloatingShieldActive = true
            overlayManager.showShield(
                title = "$appLabel Blocked",
                subtitle = if (isPip) {
                    "Picture-in-Picture is blocked during your focus session."
                } else {
                    "Floating & Mini Windows are blocked during your focus session."
                },
                persistent = true,
                onDismissAction = {
                    persistentFloatingShieldActive = false
                    consecutiveFloatingHits = 0
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    scheduleBackgroundProcessKill(blockedPackage)
                    mainHandler.postDelayed({ recheckActiveWindowsNow() }, 480L)
                }
            )
            return
        }

        // Follow-up check after gesture/close settles to confirm the window disappeared and kill process
        mainHandler.removeCallbacks(floatingWatchdogRunnable)
        mainHandler.postDelayed(floatingWatchdogRunnable, 460L)

        // Record only on initial hit so retries don't inflate stats
        if (consecutiveFloatingHits == 1) {
            serviceScope.launch {
                container.repository.recordBlockEvent(
                    sessionId = snapshot.sessionId,
                    packageName = blockedPackage,
                    appLabel = appLabel,
                    reason = if (isPip) "Blocked Picture-in-Picture window" else "Blocked floating / mini window"
                )
            }
        }
    }

    /**
     * Dispatches a fast, real single tap at (x, y) via AccessibilityService.dispatchGesture().
     */
    private fun dispatchTapGesture(x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 0.5f, y + 0.5f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 40L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        runCatching { dispatchGesture(gesture, null, null) }
    }

    /**
     * Dispatches a smooth drag gesture (used to drag stubborn OEM Mini Windows into the bottom close target).
     */
    private fun dispatchDragGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        runCatching { dispatchGesture(gesture, null, null) }
    }

    /**
     * Quietly closes a blocked website or in-app WebView/Custom Tab and notifies cleanly.
     * For blocked websites inside allowed browsers: navigates Back first, then performs ONE
     * bounded check (460ms) — if the tab has no Back history and is still stuck on the blocked
     * domain, escalates cleanly to Home + audio pause + background kill.
     */
    private fun enforceQuietWebBlock(
        blockedPackage: String,
        isInAppWebView: Boolean,
        killBrowserProcess: Boolean,
        reason: String,
        notificationText: String,
        snapshot: BlockDecisionEngine.ActiveBlockSnapshot
    ) {
        val key = "web:$blockedPackage:$reason"
        if (shouldThrottle(key, 340L)) {
            scheduleThrottledRecheck(380L)
            return
        }

        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(blockedPackage)
        lastLoadedBrowserHosts.remove(blockedPackage)

        if (isInAppWebView) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            // Bounded single follow-up: if the browser tab had no Back history (e.g. direct deep link
            // or fresh tab) and is STILL parked on a blocked website, escalate cleanly to Home!
            val dynamicBrowsers = container.installedAppsProvider.getInstalledBrowserPackages()
            if (BrowserUrlExtractor.isBrowserPackage(blockedPackage, dynamicBrowsers)) {
                mainHandler.postDelayed({
                    val freshSnap = container.fastStore.readSnapshot()
                    val nowW = System.currentTimeMillis()
                    val nowE = SystemClock.elapsedRealtime()
                    if (!freshSnap.isStillActive(nowW, nowE)) return@postDelayed
                    val activeRoot = runCatching { rootInActiveWindow }.getOrNull() ?: return@postDelayed
                    if (activeRoot.packageName?.toString() != blockedPackage) return@postDelayed
                    val checkWeb = BrowserUrlExtractor.inspectWindow(activeRoot, blockedPackage, null, dynamicBrowsers)
                    if (checkWeb.isUrlBarFocused || checkWeb.isBrowserHomeOrHistoryScreen) return@postDelayed
                    val host = checkWeb.extractedHost
                    if (!host.isNullOrBlank()) {
                        val obs = BlockDecisionEngine.ObservedWindow(
                            packageName = blockedPackage,
                            extractedHost = host,
                            extractedFullUrl = checkWeb.extractedFullUrl,
                            isKnownBrowser = true,
                            isCustomTabOrWebView = checkWeb.isCustomTabOrWebView,
                            isUrlBarFocused = false
                        )
                        val reDecision = BlockDecisionEngine.evaluateWindows(
                            windows = listOf(obs),
                            snapshot = freshSnap,
                            domainIndex = container.domainIndex,
                            ownPackageName = packageName,
                            dynamicExemptPackages = container.installedAppsProvider.getDynamicExemptPackages(),
                            nowWallMs = nowW,
                            nowElapsedRealtimeMs = nowE
                        )
                        if (reDecision is BlockDecisionEngine.Decision.BlockWebsite ||
                            reDecision is BlockDecisionEngine.Decision.BlockBrowsing
                        ) {
                            lastLoadedBrowserHosts.remove(blockedPackage)
                            performGlobalAction(GLOBAL_ACTION_HOME)
                            pauseEvictedMediaAudio()
                            scheduleBackgroundProcessKill(blockedPackage)
                        }
                    }
                }, 440L)
            }
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
            pauseEvictedMediaAudio()
        }

        if (killBrowserProcess) {
            scheduleBackgroundProcessKill(blockedPackage)
        }

        showThrottledBlockedAlert(blockedPackage, notificationText)
        recordThrottledBlockEvent(
            sessionId = snapshot.sessionId,
            blockedPackage = blockedPackage,
            appLabel = appLabel,
            reason = reason
        )
    }

    /**
     * Dedicated full-screen 5-minute continuous Emergency Settings Waiting Room
     * (ONLY shown when user opens Android Settings during Locked Mode).
     */
    private fun enforceSettingsWaitingRoom(
        blockedPackage: String,
        matchedRoute: String,
        snapshot: BlockDecisionEngine.ActiveBlockSnapshot
    ) {
        val key = "settings_wait:$blockedPackage"
        if (shouldThrottle(key, 700L)) return

        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(blockedPackage)

        val overlayIntent = Intent(this, BlockOverlayActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            putExtra(BlockOverlayActivity.EXTRA_MODE, BlockOverlayActivity.MODE_SETTINGS_WAITING_ROOM)
            putExtra(BlockOverlayActivity.EXTRA_BLOCKED_PACKAGE, blockedPackage)
            putExtra(BlockOverlayActivity.EXTRA_BLOCKED_LABEL, appLabel)
            putExtra(BlockOverlayActivity.EXTRA_REASON_SUBTITLE, matchedRoute)
            putExtra(BlockOverlayActivity.EXTRA_SESSION_LABEL, snapshot.label)
            putExtra(BlockOverlayActivity.EXTRA_STRICT_MODE, snapshot.strictMode)
        }
        runCatching { startActivity(overlayIntent) }

        serviceScope.launch {
            container.repository.recordBlockEvent(
                sessionId = snapshot.sessionId,
                packageName = blockedPackage,
                appLabel = appLabel,
                reason = "Emergency Settings wait ($matchedRoute)"
            )
        }
    }

    /**
     * Deduplicated background-process kill running off the AccessibilityService main thread
     * so rapid repeated retries NEVER pile up dozens of main-thread ActivityManager Binder calls.
     */
    private fun scheduleBackgroundProcessKill(targetPackage: String) {
        if (targetPackage.isBlank() || targetPackage == packageName) return
        pendingBgKillJobs.remove(targetPackage)?.cancel()
        val job = serviceScope.launch(Dispatchers.IO) {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@launch
            kotlinx.coroutines.delay(180L)
            runCatching { am.killBackgroundProcesses(targetPackage) }
            kotlinx.coroutines.delay(420L)
            runCatching { am.killBackgroundProcesses(targetPackage) }
            pendingBgKillJobs.remove(targetPackage)
        }
        pendingBgKillJobs[targetPackage] = job
    }

    /**
     * Dismisses Android PiP without coordinate guesses or global navigation actions.
     * ACTION_DISMISS is attempted on the PiP root; if unavailable, only a semantically
     * labelled close control in the PiP/overlapping system window is considered.
     */
    private fun attemptDismissPictureInPicture(
        targetRoot: AccessibilityNodeInfo?,
        targetBounds: Rect?,
        allWindows: List<AccessibilityWindowInfo>
    ): Boolean {
        if (targetRoot != null) {
            val dismissed = runCatching {
                targetRoot.performAction(AccessibilityNodeInfo.ACTION_DISMISS)
            }.getOrDefault(false)
            if (dismissed) return true
        }
        return attemptCloseFloatingOrPipWindow(
            targetRoot = targetRoot,
            targetBounds = targetBounds,
            allWindows = allWindows,
            allowCornerHeuristic = false
        )
    }

    /**
     * Searches BOTH the floating/PiP app window AND any overlapping OEM window-manager
     * caption window (Vivo smartmultiwindow, ColorOS, MIUI, SystemUI) for Close controls,
     * including unlabeled clickable buttons located in the top-right caption corner.
     */
    private fun attemptCloseFloatingOrPipWindow(
        targetRoot: AccessibilityNodeInfo?,
        targetBounds: Rect?,
        allWindows: List<AccessibilityWindowInfo>,
        allowCornerHeuristic: Boolean = true
    ): Boolean {
        val density = resources.displayMetrics.density
        if (targetRoot != null && findAndClickCloseNode(targetRoot, targetBounds, density, allowCornerHeuristic)) {
            return true
        }
        if (targetBounds == null) return false

        // Expand slightly upward to catch OEM caption bars docked right above the Small/Mini Window
        val expanded = Rect(
            targetBounds.left - (48 * density).toInt(),
            (targetBounds.top - (72 * density).toInt()).coerceAtLeast(0),
            targetBounds.right + (48 * density).toInt(),
            targetBounds.top + (64 * density).toInt()
        )

        for (win in allWindows) {
            val winRoot = runCatching { win.root }.getOrNull() ?: continue
            val winPkg = winRoot.packageName?.toString().orEmpty()
            if (winPkg == packageName) continue
            val winBounds = Rect()
            win.getBoundsInScreen(winBounds)
            if (Rect.intersects(expanded, winBounds)) {
                if (findAndClickCloseNode(winRoot, targetBounds, density, allowCornerHeuristic)) {
                    return true
                }
            }
        }
        return false
    }

    private fun findAndClickCloseNode(
        root: AccessibilityNodeInfo,
        targetBounds: Rect?,
        density: Float,
        allowCornerHeuristic: Boolean = true
    ): Boolean {
        val closeTokens = listOf(
            "close", "dismiss", "exit picture-in-picture", "exit freeform",
            "close window", "close mini", "关闭", "退出"
        )
        val closeIdTokens = listOf(
            "close", "btn_close", "close_btn", "freeform_close",
            "mini_close", "vivo_freeform_close", "exit_freeform", "dismiss"
        )

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        val nodeBounds = Rect()
        val cornerToleranceX = (60f * density).toInt()
        val cornerToleranceY = (56f * density).toInt()

        while (queue.isNotEmpty() && visited < 80) {
            val node = queue.removeFirst()
            visited++
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            val text = node.text?.toString()?.lowercase().orEmpty()
            val resId = node.viewIdResourceName?.lowercase().orEmpty()

            val matchesLabel = closeTokens.any { desc.contains(it) || text == it } ||
                closeIdTokens.any { resId.contains(it) }

            val matchesTopRightCorner = if (allowCornerHeuristic && !matchesLabel && targetBounds != null && node.isClickable) {
                node.getBoundsInScreen(nodeBounds)
                val isSmallIcon = nodeBounds.width() in 1..(64 * density).toInt() &&
                    nodeBounds.height() in 1..(64 * density).toInt()
                val nearRight = nodeBounds.right >= (targetBounds.right - cornerToleranceX) &&
                    nodeBounds.right <= (targetBounds.right + cornerToleranceX / 2)
                val nearTop = nodeBounds.top >= (targetBounds.top - cornerToleranceY) &&
                    nodeBounds.top <= (targetBounds.top + cornerToleranceY)
                isSmallIcon && nearRight && nearTop
            } else {
                false
            }

            if (matchesLabel || matchesTopRightCorner) {
                var clickable: AccessibilityNodeInfo? = node
                var hops = 0
                while (clickable != null && !clickable.isClickable && hops < 3) {
                    clickable = clickable.parent
                    hops++
                }
                val actionTarget = clickable ?: node
                val clicked = runCatching {
                    actionTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }.getOrDefault(false)
                if (clicked) return true
            }

            for (i in 0 until node.childCount.coerceAtMost(14)) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun clearFloatingShieldAndCounters() {
        mainHandler.removeCallbacks(floatingWatchdogRunnable)
        consecutiveFloatingHits = 0
        lastFloatingPkg = ""
        lastNotifiedFloatingPkg = ""
        if (persistentFloatingShieldActive) {
            overlayManager.dismiss()
            persistentFloatingShieldActive = false
        }
    }

    private fun shouldThrottle(key: String, windowMs: Long): Boolean {
        val nowElapsed = SystemClock.elapsedRealtime()
        return synchronized(lastEnforcementTimesMs) {
            val previous = lastEnforcementTimesMs[key]
            if (previous != null && nowElapsed - previous < windowMs) {
                true
            } else {
                lastEnforcementTimesMs[key] = nowElapsed
                // Keep this small even if many different apps are opened during one session.
                if (lastEnforcementTimesMs.size > 128) {
                    val cutoff = nowElapsed - 60_000L
                    lastEnforcementTimesMs.entries.removeAll { it.value < cutoff }
                }
                false
            }
        }
    }

    // =========================================================================
    // Silent Always-On Backend Content Protection (ZERO Floating Card Masks!):
    //  1. Regain-style Multi-Client YouTube Study Mode (Official YT, Morphe YT, ReVanced, 3P)
    //     — Cuts unapproved videos INSIDE YouTube (Watch -> Back + Miniplayer ×, Shorts -> Home,
    //       and PiP safety close) so YouTube never minimizes into PiP and keeps playing.
    //  2. Silent Always-On Universal SafeSearch Enforcement (Google, Bing, DDG, Yahoo, Brave...)
    //  3. Silent Always-On Multilingual & Mature-Media Adult Filter (Direct Back Cut, No Overlays)
    // =========================================================================

    private data class ObservedAppWindow(
        val packageName: String,
        val root: AccessibilityNodeInfo,
        val isPip: Boolean,
        val bounds: Rect
    )

    private fun isRecentApprovedYouTubeWatch(pkg: String): Boolean {
        if (pkg != lastApprovedYouTubePkg) return false
        return (SystemClock.elapsedRealtime() - lastApprovedYouTubeTimeMs) < 90_000L
    }

    private fun isWithinWatchCollapseBackLockout(pkg: String): Boolean {
        if (pkg != lastWatchCollapseCutPkg) return false
        return (SystemClock.elapsedRealtime() - lastWatchCollapseCutTimeMs) < 1_500L
    }

    private fun evaluateAlwaysOnContentProtection(
        allWindows: List<AccessibilityWindowInfo>,
        triggerPackage: String?,
        triggerClassName: String?,
        contentConfig: ContentProtectionConfig,
        allowedWebPatterns: Set<String>,
        strictMode: Boolean,
        sessionId: Long,
        screenWidth: Int,
        screenHeight: Int
    ) {
        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val observedApps = ArrayList<ObservedAppWindow>(3)

        for (win in allWindows) {
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { win.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg.isBlank() || pkg == packageName) continue
            val isPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                win.isInPictureInPictureMode
            } else {
                false
            }
            val bounds = Rect()
            win.getBoundsInScreen(bounds)
            observedApps.add(ObservedAppWindow(pkg, root, isPip, bounds))
        }
        if (observedApps.isEmpty() && !triggerPackage.isNullOrBlank() && triggerPackage != packageName) {
            runCatching { rootInActiveWindow }.getOrNull()?.let { r ->
                observedApps.add(ObservedAppWindow(triggerPackage, r, false, Rect(0, 0, screenWidth, screenHeight)))
            }
        }

        // Check if YouTube was left for Home / another app while an unverified/unapproved video
        // had just been tapped (catches fast click -> Home background-audio exploit in Morphe YT / ReVanced!)
        val ytForegroundVisible = observedApps.any { win ->
            val lbl = container.installedAppsProvider.getAppLabel(win.packageName)
            YouTubeClientRegistry.identifyClient(win.packageName, lbl) != null
        }
        if (contentConfig.youtubeStudyModeEnabled && !ytForegroundVisible) {
            val pendingPkg = lastUnverifiedYouTubePkg
            val elapsedSincePending = SystemClock.elapsedRealtime() - lastUnverifiedYouTubeTimeMs
            if (pendingPkg.isNotBlank() && elapsedSincePending in 0L..25_000L && !isRecentApprovedYouTubeWatch(pendingPkg)) {
                lastUnverifiedYouTubePkg = ""
                stopBackgroundYouTubePlayback(pendingPkg, sessionId)
            }
        }

        // Fast exit on Launcher / SystemUI / Freedom itself — zero overhead!
        if (observedApps.isEmpty()) return

        val dynamicExempt = container.installedAppsProvider.getDynamicExemptPackages()

        for (win in observedApps) {
            val pkg = win.packageName
            val root = win.root
            if (pkg in dynamicExempt || pkg == "com.android.systemui") continue

            val appLabel = container.installedAppsProvider.getAppLabel(pkg)

            // -----------------------------------------------------------------
            // 0. Always-On Prohibited DRM/OTT Movie & Piracy App Enforcement
            //    (Netflix, Prime Video, Disney+ Hotstar, JioCinema, Stremio, etc.)
            //    Strictly preserves all YouTube clients (Official, Morphe, ReVanced,
            //    NewPipe, LibreTube) for legitimate study & Bhagavatam content.
            // -----------------------------------------------------------------
            val nativeOttDecision = ProhibitedOttAndPiracyPolicy.evaluateNativePackage(pkg, appLabel)
            if (nativeOttDecision.shouldBlock) {
                enforceContentProtectionEviction(
                    blockedPackage = pkg,
                    navigateHome = nativeOttDecision.navigateHome,
                    reason = nativeOttDecision.reason,
                    notificationText = nativeOttDecision.notificationText,
                    sessionId = sessionId,
                    isNativeThirdPartyApp = true
                )
                return
            }

            // -----------------------------------------------------------------
            // A. Multi-Client YouTube Study Mode + In-App Adult/Mature Filter
            //    (Official YouTube, Morphe YT, ReVanced/RVX, NewPipe, LibreTube)
            // -----------------------------------------------------------------
            val ytClient = YouTubeClientRegistry.identifyClient(pkg, appLabel)
            if (ytClient != null) {
                // A0. Android System PiP & Third-Party Popup Floating Player Mode (NewPipe/LibreTube):
                //  - Allowed ONLY for verified approved/subscribed channels; unapproved, unknown, or
                //    uncertain PiP/Popup players (or Live when disabled) are closed & paused immediately.
                val isFloatingPopupPlayer = !win.isPip &&
                    win.bounds.width() in 160..(screenWidth * 0.88f).toInt() &&
                    win.bounds.height() in 120..(screenHeight * 0.72f).toInt()
                if (win.isPip || isFloatingPopupPlayer) {
                    // Inspect the PiP/floating player's own live accessibility tree. A previous
                    // approved video in the same app is NOT approval for a newly opened video.
                    val pipSnapshot = YouTubeAccessibilityInspector.inspect(
                        root = root,
                        client = ytClient,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight
                    )
                    val pipSemanticEvidence = buildList {
                        pipSnapshot.activeVideoTitle?.let(::add)
                        addAll(pipSnapshot.allVisibleSnippets)
                    }
                    val pipSemanticEval = if (pipSemanticEvidence.isNotEmpty()) {
                        container.semanticIntentEngine.evaluateSurfaceTitleOrPage(
                            primaryTitle = pipSnapshot.activeVideoTitle,
                            visibleSnippets = pipSnapshot.allVisibleSnippets,
                            packageName = pkg,
                            nowElapsedMs = SystemClock.elapsedRealtime()
                        )
                    } else {
                        null
                    }
                    if (pipSemanticEval?.verdict == AiVerdict.UNSAFE) {
                        stopBackgroundYouTubePlayback(pkg, sessionId, notify = false)
                        closeYouTubePipWindow(
                            pkg = pkg,
                            targetRoot = root,
                            targetBounds = win.bounds,
                            allWindows = allWindows,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            sessionId = sessionId
                        )
                        return
                    }

                    // Run the same on-device visual classifier against the live PiP frame.
                    // Unsafe results use the dedicated system-safe PiP dismissal path below.
                    if (contentConfig.visualProtectionEnabled) {
                        val pipContentKey = TabRevalidationState.buildTabFingerprint(
                            packageName = pkg,
                            windowId = root.windowId,
                            rawUrl = pipSnapshot.activeVideoId,
                            searchQuery = pipSnapshot.activeVideoTitle,
                            topVisibleSnippets = pipSnapshot.allVisibleSnippets,
                            isImageSearchOrPreview = false
                        )
                        maybeScheduleOnDeviceVisualInspection(
                            pkg = pkg,
                            contentConfig = contentConfig,
                            isKnownBrowser = false,
                            isYouTubeClient = true,
                            isYouTubeWatchOrShorts = true,
                            ytScreenMode = YouTubeStudyEngine.ScreenMode.MINI_PLAYER,
                            ytMiniBounds = win.bounds,
                            contextSnippets = pipSnapshot.allVisibleSnippets,
                            sessionId = sessionId,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            isNativeThirdPartyApp = false,
                            contentTransitionKey = pipContentKey,
                            accessibilityImageRegions = BrowserUrlExtractor.collectVisibleImageRegions(
                                root = root,
                                screenWidth = screenWidth,
                                screenHeight = screenHeight,
                                maxRegions = 1
                            ),
                            semanticEvaluation = pipSemanticEval,
                            videoPlayerBounds = pipSnapshot.videoPlayerBounds ?: win.bounds,
                            activeMediaTitle = pipSnapshot.activeVideoTitle,
                            isPictureInPictureWindow = win.isPip
                        )
                    }

                    if (contentConfig.youtubeStudyModeEnabled) {
                        val exactApprovedVideoMatches = YouTubeSessionApproval.matchesExactVideo(
                            approvedVideoId = lastApprovedYouTubeVideoId,
                            observedVideoId = pipSnapshot.activeVideoId
                        )
                        val pipLiveDisallowed = lastApprovedYouTubeWasLive && !contentConfig.youtubeAllowLiveFromApproved
                        if (!isRecentApprovedYouTubeWatch(pkg) || !exactApprovedVideoMatches || pipLiveDisallowed) {
                            stopBackgroundYouTubePlayback(pkg, sessionId, notify = false)
                            closeYouTubePipWindow(
                                pkg = pkg,
                                targetRoot = root,
                                targetBounds = win.bounds,
                                allWindows = allWindows,
                                screenWidth = screenWidth,
                                screenHeight = screenHeight,
                                sessionId = sessionId
                            )
                            return
                        }
                        lastApprovedYouTubeTimeMs = SystemClock.elapsedRealtime()
                    }
                    continue
                }

                val guidedScanActive = YouTubeSubscriptionSyncEngine.canAutoSyncSubscriptions(strictMode) &&
                    container.fastStore.getGuidedSubscriptionScanUntilMs() > System.currentTimeMillis()
                val liveAutoSyncActive = YouTubeSubscriptionSyncEngine.canAutoSyncSubscriptions(strictMode) &&
                    contentConfig.youtubeAutoSyncSubscriptionsEnabled

                val ytSnapshot = YouTubeAccessibilityInspector.inspect(
                    root = root,
                    client = ytClient,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    collectSubscriptionRows = guidedScanActive
                )

                // Resolve public channel metadata for a few visible candidates before they are tapped.
                // This is best-effort enrichment only; unknown or unresolved channels stay unapproved.
                if (contentConfig.youtubeStudyModeEnabled && ytSnapshot.candidateVideoIds.isNotEmpty()) {
                    prefetchVisibleYouTubeCandidates(ytSnapshot.candidateVideoIds)
                }

                // Automatic YouTube Subscription Sync (Guided "Subscriptions -> All" Scan & Live "Subscribed" detection).
                // Strictly paused whenever a Locked Mode session is active to prevent bypasses.
                if (guidedScanActive && ytSnapshot.subscriptionListCandidates.isNotEmpty()) {
                    val discoveredRows = ytSnapshot.subscriptionListCandidates
                    serviceScope.launch {
                        container.repository.enqueueDiscoveredSubscriptions(
                            candidates = discoveredRows,
                            isGuidedScan = true
                        )
                    }
                }
                if ((liveAutoSyncActive || guidedScanActive) && ytSnapshot.isSubscribedToActiveChannel) {
                    val hasIdentity = !ytSnapshot.activeChannelId.isNullOrBlank() ||
                        !ytSnapshot.activeChannelHandle.isNullOrBlank() ||
                        !ytSnapshot.activeChannelTitle.isNullOrBlank()
                    if (hasIdentity) {
                        val activeCand = YouTubeSubscriptionSyncEngine.SubscriptionCaptureCandidate(
                            channelId = ytSnapshot.activeChannelId,
                            handle = ytSnapshot.activeChannelHandle,
                            title = ytSnapshot.activeChannelTitle
                        )
                        serviceScope.launch {
                            container.repository.enqueueDiscoveredSubscriptions(
                                candidates = listOf(activeCand),
                                isGuidedScan = guidedScanActive
                            )
                        }
                    }
                }

                var isApprovedYouTubeChannel = false

                if (contentConfig.youtubeStudyModeEnabled) {
                    val clientDecision = YouTubeStudyEngine.evaluateClientCompatibility(ytClient, strictMode)
                    if (clientDecision is YouTubeStudyEngine.StudyDecision.BlockPlayback) {
                        enforceYouTubeInAppVideoCut(
                            blockedPackage = pkg,
                            root = root,
                            cutAction = clientDecision.cutAction,
                            reason = clientDecision.reason,
                            notificationText = clientDecision.notificationText,
                            sessionId = sessionId,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            miniPlayerBounds = ytSnapshot.miniPlayerBounds
                        )
                        return
                    }

                    val approved = container.fastStore.readApprovedChannelsSnapshot()
                    val isPlayerScreen = ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.WATCH_PLAYER ||
                        ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.LIVE_PLAYER ||
                        ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.SHORTS_PLAYER ||
                        ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.MINI_PLAYER

                    val nowElapsedMs = SystemClock.elapsedRealtime()
                    val resolution = if (isPlayerScreen) {
                        ytVerificationTracker.evaluateCurrentPlayback(
                            activeVideoId = ytSnapshot.activeVideoId,
                            extractedChannelId = ytSnapshot.activeChannelId,
                            observedHandle = ytSnapshot.activeChannelHandle,
                            observedDisplayTitle = ytSnapshot.activeChannelTitle,
                            observedVideoTitle = ytSnapshot.activeVideoTitle,
                            persistedVideoToChannelMap = approved.videoToChannelIdCache,
                            nowMs = nowElapsedMs,
                            observedCandidateHandles = ytSnapshot.candidateChannelHandles,
                            observedCandidateTitles = ytSnapshot.candidateChannelTitles
                        )
                    } else {
                        ytVerificationTracker.clearActiveSession()
                        null
                    }

                    // If the user switched to a different video, IMMEDIATELY invalidate prior approval
                    // so the previous video's identity NEVER carries over to the new video!
                    if (resolution != null && resolution.videoSwitched &&
                        lastApprovedYouTubePkg == pkg
                    ) {
                        lastApprovedYouTubePkg = ""
                        lastApprovedYouTubeSessionKey = ""
                        lastApprovedYouTubeWasLive = false
                        lastApprovedYouTubeVideoId = ""
                    }

                    // Kick off at most ONE non-blocking IO lookup if a canonical videoId needs verification
                    resolution?.shouldStartAsyncLookupForVideoId?.let { vidToVerify ->
                        launchVideoChannelVerification(vidToVerify)
                    }

                    val currentAttribution = resolution?.attribution
                    val hasMatchingSessionKey = !resolution?.sessionKey.isNullOrBlank() &&
                        lastApprovedYouTubeSessionKey.isNotEmpty() &&
                        resolution?.sessionKey == lastApprovedYouTubeSessionKey
                    val withinShortHeaderlessGrace = (nowElapsedMs - lastApprovedYouTubeTimeMs) in 0L..12_000L
                    val exactApprovedVideoMatches = YouTubeSessionApproval.matchesExactVideo(
                        approvedVideoId = lastApprovedYouTubeVideoId,
                        observedVideoId = ytSnapshot.activeVideoId
                    )
                    val sameApprovedSession = isRecentApprovedYouTubeWatch(pkg) && when (ytSnapshot.screenMode) {
                        // A mini-player must prove it is the exact video previously approved.
                        // Package identity or a recent approval timestamp is never enough.
                        YouTubeStudyEngine.ScreenMode.MINI_PLAYER -> exactApprovedVideoMatches
                        YouTubeStudyEngine.ScreenMode.LIVE_PLAYER ->
                            (hasMatchingSessionKey &&
                                (ytSnapshot.activeVideoId.isNullOrBlank() || exactApprovedVideoMatches)) ||
                                (resolution?.sessionKey.isNullOrBlank() &&
                                    withinShortHeaderlessGrace && exactApprovedVideoMatches)
                        else -> hasMatchingSessionKey &&
                            (ytSnapshot.activeVideoId.isNullOrBlank() || exactApprovedVideoMatches)
                    }

                    // Track how long WATCH_PLAYER has stayed UNKNOWN without attribution so newly
                    // opened screens get a brief 1.6s Litho hydration grace, after which persistent
                    // unknown/uncertain playback fails closed instead of playing unapproved videos.
                    val isWatchEmptyUnknown = ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.WATCH_PLAYER &&
                        currentAttribution?.status == YouTubeStudyEngine.ChannelAttributionStatus.UNKNOWN &&
                        currentAttribution.videoId.isNullOrBlank() &&
                        currentAttribution.observedHandle.isNullOrBlank() &&
                        currentAttribution.observedDisplayTitle.isNullOrBlank() &&
                        currentAttribution.observedCandidateHandles.isEmpty() &&
                        currentAttribution.observedCandidateTitles.isEmpty() &&
                        !sameApprovedSession
                    val failClosedOnUnknownWatch = if (isWatchEmptyUnknown) {
                        if (firstUnknownYouTubeWatchPkg != pkg || firstUnknownYouTubeWatchSinceMs == 0L) {
                            firstUnknownYouTubeWatchPkg = pkg
                            firstUnknownYouTubeWatchSinceMs = nowElapsedMs
                            scheduleTrailingContentRecheck(600L)
                            false
                        } else {
                            (nowElapsedMs - firstUnknownYouTubeWatchSinceMs) >= 1_600L
                        }
                    } else {
                        if (firstUnknownYouTubeWatchPkg == pkg) {
                            firstUnknownYouTubeWatchPkg = ""
                            firstUnknownYouTubeWatchSinceMs = 0L
                        }
                        false
                    }

                    val playbackDecision = YouTubeStudyEngine.evaluateActivePlayback(
                        screenMode = ytSnapshot.screenMode,
                        detectedChannelId = currentAttribution?.verifiedChannelId,
                        detectedHandle = ytSnapshot.activeChannelHandle,
                        detectedChannelTitle = ytSnapshot.activeChannelTitle,
                        approved = approved,
                        config = contentConfig,
                        strictMode = strictMode,
                        lastApprovedWatchActive = sameApprovedSession,
                        attribution = currentAttribution,
                        failClosedOnUnknownWatch = failClosedOnUnknownWatch
                    )

                    // Update approved vs unverified tracking strictly from verified/honest decision
                    if (isPlayerScreen) {
                        val candidateHandles = buildList {
                            ytSnapshot.activeChannelHandle?.let(::add)
                            addAll(ytSnapshot.candidateChannelHandles)
                        }
                        val candidateTitles = buildList {
                            ytSnapshot.activeChannelTitle?.let(::add)
                            addAll(ytSnapshot.candidateChannelTitles)
                        }
                        val confirmedApproved = playbackDecision is YouTubeStudyEngine.StudyDecision.Allow &&
                            (currentAttribution?.status == YouTubeStudyEngine.ChannelAttributionStatus.VERIFIED ||
                                (currentAttribution?.videoId == null && approved.matchesAnyAttribution(
                                    channelId = currentAttribution?.verifiedChannelId,
                                    handles = candidateHandles,
                                    titles = candidateTitles
                                )))
                        val continuedApprovedSession = playbackDecision is YouTubeStudyEngine.StudyDecision.Allow &&
                            sameApprovedSession &&
                            (ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.MINI_PLAYER ||
                                ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.LIVE_PLAYER ||
                                ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.WATCH_PLAYER)
                        if (confirmedApproved) {
                            isApprovedYouTubeChannel = true
                            lastApprovedYouTubePkg = pkg
                            lastApprovedYouTubeSessionKey = resolution?.sessionKey.orEmpty()
                            lastApprovedYouTubeWasLive = ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.LIVE_PLAYER
                            lastApprovedYouTubeVideoId = ytSnapshot.activeVideoId.orEmpty()
                            lastApprovedYouTubeTimeMs = nowElapsedMs
                            if (lastUnverifiedYouTubePkg == pkg) lastUnverifiedYouTubePkg = ""
                        } else if (continuedApprovedSession) {
                            isApprovedYouTubeChannel = true
                            lastApprovedYouTubeTimeMs = nowElapsedMs
                            if (lastUnverifiedYouTubePkg == pkg) lastUnverifiedYouTubePkg = ""
                        } else {
                            if (lastApprovedYouTubePkg == pkg) {
                                lastApprovedYouTubePkg = ""
                                lastApprovedYouTubeSessionKey = ""
                                lastApprovedYouTubeWasLive = false
                                lastApprovedYouTubeVideoId = ""
                            }
                            lastUnverifiedYouTubePkg = pkg
                            lastUnverifiedYouTubeTimeMs = nowElapsedMs
                        }
                    }

                    when (playbackDecision) {
                        is YouTubeStudyEngine.StudyDecision.BlockPlayback -> {
                            // MINI_PLAYER is allowed ONLY for verified approved/subscribed channels
                            // and blocked immediately for unapproved, unknown, or uncertain channels.
                            if (lastApprovedYouTubePkg == pkg) {
                                lastApprovedYouTubePkg = ""
                                lastApprovedYouTubeSessionKey = ""
                                lastApprovedYouTubeWasLive = false
                                lastApprovedYouTubeVideoId = ""
                            }
                            enforceYouTubeInAppVideoCut(
                                blockedPackage = pkg,
                                root = root,
                                cutAction = playbackDecision.cutAction,
                                reason = playbackDecision.reason,
                                notificationText = playbackDecision.notificationText,
                                sessionId = sessionId,
                                screenWidth = screenWidth,
                                screenHeight = screenHeight,
                                miniPlayerBounds = ytSnapshot.miniPlayerBounds
                            )
                            return
                        }

                        is YouTubeStudyEngine.StudyDecision.NeedsVideoChannelVerification -> {
                            launchVideoChannelVerification(playbackDecision.videoId)
                            lastUnverifiedYouTubePkg = pkg
                            lastUnverifiedYouTubeTimeMs = nowElapsedMs
                        }

                        YouTubeStudyEngine.StudyDecision.Allow -> Unit
                    }

                    // Fast swipe-down BEFORE buffering finishes guard:
                    // If user tapped an unverified video and immediately swiped down into the bottom
                    // miniplayer before its controls finished rendering, check live miniplayer bounds
                    // right away or run ONE bounded 360ms follow-up re-scan once controls settle.
                    if (ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.FEED_OR_SEARCH &&
                        lastUnverifiedYouTubePkg == pkg &&
                        !isRecentApprovedYouTubeWatch(pkg)
                    ) {
                        val elapsed = SystemClock.elapsedRealtime() - lastUnverifiedYouTubeTimeMs
                        if (elapsed in 0L..4_500L) {
                            val liveMiniBounds = YouTubeAccessibilityInspector.findLiveMiniPlayerBounds(
                                root = root,
                                screenWidth = screenWidth,
                                screenHeight = screenHeight
                            )
                            if (liveMiniBounds != null) {
                                enforceYouTubeInAppVideoCut(
                                    blockedPackage = pkg,
                                    root = root,
                                    cutAction = YouTubeStudyEngine.PlaybackCutAction.CLOSE_MINIPLAYER_ONLY,
                                    reason = "Fast swipe-down unverified miniplayer stopped",
                                    notificationText = "Video stopped — channel not in your Study Mode allowlist.",
                                    sessionId = sessionId,
                                    screenWidth = screenWidth,
                                    screenHeight = screenHeight,
                                    miniPlayerBounds = liveMiniBounds
                                )
                                return
                            }
                            val nowMs = SystemClock.elapsedRealtime()
                            if (nowMs - lastMiniRecheckScheduledAtMs > 500L) {
                                lastMiniRecheckScheduledAtMs = nowMs
                                mainHandler.postDelayed({ recheckActiveWindowsNow() }, 360L)
                            }
                        }
                    }
                }

                // Silent Always-On Adult / Mature-Media Protection inside YouTube & Morphe YT
                // (Evaluates active playback, active Search Results + visible result cards/playlists,
                //  open Playlists, and non-History recommendations — NEVER fires Back on Watch History!)
                val ytSemanticEval = if (!ytSnapshot.isWatchHistoryOrProfileScreen) {
                    val primaryYtTitle = when {
                        ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.WATCH_PLAYER ||
                            ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.LIVE_PLAYER ||
                            ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.SHORTS_PLAYER ||
                            ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.MINI_PLAYER ->
                            ytSnapshot.activeVideoTitle
                        ytSnapshot.isSearchResultsScreen -> ytSnapshot.activeSearchQuery
                        ytSnapshot.isPlaylistScreen -> ytSnapshot.activeVideoTitle
                        else -> null
                    }
                    val ytSurfaceSnippets = if (ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.FEED_OR_SEARCH &&
                        !ytSnapshot.isSearchResultsScreen &&
                        !ytSnapshot.isPlaylistScreen
                    ) {
                        ytSnapshot.visibleCardSnippets
                    } else {
                        ytSnapshot.allVisibleSnippets
                    }
                    container.semanticIntentEngine.evaluateSurfaceTitleOrPage(
                        primaryTitle = primaryYtTitle,
                        visibleSnippets = ytSurfaceSnippets,
                        packageName = pkg,
                        nowElapsedMs = SystemClock.elapsedRealtime()
                    )
                } else {
                    null
                }
                val adultCutAction = YouTubeStudyEngine.evaluateInAppAdultCutAction(
                    screenMode = ytSnapshot.screenMode,
                    activeVideoTitle = ytSnapshot.activeVideoTitle,
                    activeSearchQuery = ytSnapshot.activeSearchQuery,
                    isSearchResultsScreen = ytSnapshot.isSearchResultsScreen,
                    visibleSnippets = ytSnapshot.allVisibleSnippets,
                    isApprovedYouTubeChannel = isApprovedYouTubeChannel,
                    isPlaylistScreen = ytSnapshot.isPlaylistScreen,
                    isWatchHistoryOrProfileScreen = ytSnapshot.isWatchHistoryOrProfileScreen,
                    visibleCardSnippets = ytSnapshot.visibleCardSnippets
                ) ?: if (ytSemanticEval?.verdict == AiVerdict.UNSAFE) {
                    when (ytSnapshot.screenMode) {
                        YouTubeStudyEngine.ScreenMode.WATCH_PLAYER,
                        YouTubeStudyEngine.ScreenMode.LIVE_PLAYER ->
                            YouTubeStudyEngine.PlaybackCutAction.CLOSE_WATCH_AND_MINIPLAYER
                        YouTubeStudyEngine.ScreenMode.MINI_PLAYER ->
                            YouTubeStudyEngine.PlaybackCutAction.CLOSE_MINIPLAYER_ONLY
                        YouTubeStudyEngine.ScreenMode.SHORTS_PLAYER ->
                            YouTubeStudyEngine.PlaybackCutAction.EXIT_SHORTS_TO_HOME
                        YouTubeStudyEngine.ScreenMode.FEED_OR_SEARCH,
                        YouTubeStudyEngine.ScreenMode.CHANNEL_PAGE ->
                            YouTubeStudyEngine.PlaybackCutAction.EXIT_SEARCH_RESULTS
                    }
                } else {
                    null
                }
                if (adultCutAction != null) {
                    enforceYouTubeInAppVideoCut(
                        blockedPackage = pkg,
                        root = root,
                        cutAction = adultCutAction,
                        reason = when {
                            ytSemanticEval?.verdict == AiVerdict.UNSAFE ->
                                "Semantic video title guard (${ytSemanticEval.intent.displayCategory}) in ${ytClient.displayName}"
                            adultCutAction == YouTubeStudyEngine.PlaybackCutAction.EXIT_SEARCH_RESULTS ->
                                "Explicit search, playlist, or recommendation filtered in ${ytClient.displayName}"
                            else ->
                                "Inappropriate or mature content filtered in ${ytClient.displayName}"
                        },
                        notificationText = "Inappropriate content filtered by Freedom.",
                        sessionId = sessionId,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        miniPlayerBounds = ytSnapshot.miniPlayerBounds
                    )
                    return
                }

                // Always-on on-device visual recognition for all 5 YouTube clients
                // (Passes real video/search/tab transition key so switching videos/tabs revalidates immediately)
                val ytIsWatchOrShorts = ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.WATCH_PLAYER ||
                    ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.LIVE_PLAYER ||
                    ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.SHORTS_PLAYER
                val ytContentKey = TabRevalidationState.buildTabFingerprint(
                    packageName = pkg,
                    windowId = root.windowId,
                    rawUrl = ytSnapshot.activeVideoId ?: ytSnapshot.activeChannelId,
                    searchQuery = ytSnapshot.activeSearchQuery ?: ytSnapshot.activeVideoTitle,
                    topVisibleSnippets = ytSnapshot.allVisibleSnippets,
                    isImageSearchOrPreview = ytIsWatchOrShorts
                )
                // Preflight visible YouTube candidate cards while they are still on the feed,
                // search-results or playlist surface. Inspect only visible thumbnail regions;
                // the analysis stays on-device and never clicks a candidate automatically.
                val ytCandidateGrid = ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.FEED_OR_SEARCH ||
                    ytSnapshot.isSearchResultsScreen ||
                    ytSnapshot.isPlaylistScreen
                val ytThumbnailRegions = if (ytCandidateGrid) {
                    BrowserUrlExtractor.collectVisibleImageRegions(
                        root = root,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        maxRegions = 9
                    )
                } else {
                    emptyList()
                }
                maybeScheduleOnDeviceVisualInspection(
                    pkg = pkg,
                    contentConfig = contentConfig,
                    isKnownBrowser = false,
                    isYouTubeClient = true,
                    isYouTubeWatchOrShorts = ytIsWatchOrShorts,
                    ytScreenMode = ytSnapshot.screenMode,
                    ytMiniBounds = ytSnapshot.miniPlayerBounds,
                    contextSnippets = ytSnapshot.allVisibleSnippets,
                    sessionId = sessionId,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    isNativeThirdPartyApp = false,
                    isImageSearchOrPreview = ytCandidateGrid,
                    contentTransitionKey = ytContentKey,
                    accessibilityImageRegions = ytThumbnailRegions,
                    semanticEvaluation = ytSemanticEval,
                    videoPlayerBounds = ytSnapshot.videoPlayerBounds,
                    isPortraitWatchLayout = (ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.WATCH_PLAYER ||
                        ytSnapshot.screenMode == YouTubeStudyEngine.ScreenMode.LIVE_PLAYER),
                    activeMediaTitle = ytSnapshot.activeVideoTitle
                )
                continue
            }

            // -----------------------------------------------------------------
            // B. Browsers, Embedded WebViews, Google App, Google Search & Google Images
            //    (Explicit/Adult/Piracy Cut FIRST -> Loop-Free SafeSearch -> Deep DOM + Visual!)
            // -----------------------------------------------------------------
            val classForWindow = if (pkg == triggerPackage) triggerClassName else null
            val dynamicBrowsers = container.installedAppsProvider.getInstalledBrowserPackages()
            val isGoogleApp = BrowserUrlExtractor.isGoogleAppPackage(pkg)
            val isKnownBrowserOrGoogle = BrowserUrlExtractor.isBrowserPackage(pkg, dynamicBrowsers) || isGoogleApp
            val rawWebInfo = BrowserUrlExtractor.inspectWindow(root, pkg, classForWindow, dynamicBrowsers)
            val webInfo = resolveEffectiveWebInspection(pkg, rawWebInfo, SystemClock.elapsedRealtime())
            val isBrowserOrWeb = isKnownBrowserOrGoogle ||
                webInfo.isCustomTabOrWebView ||
                !webInfo.extractedHost.isNullOrBlank()

            if (isBrowserOrWeb) {
                // While the user is actively typing in the browser address bar, avoid premature
                // autocomplete-URL evictions until they submit/load the page.
                if (webInfo.isKnownBrowser && webInfo.isUrlBarFocused) {
                    continue
                }
                // Automatic Strict Mode safeguard for Google App's native unfilterable views
                if (pkg == "com.google.android.googlequicksearchbox" && strictMode) {
                    enforceContentProtectionEviction(
                        blockedPackage = pkg,
                        navigateHome = true,
                        reason = "Unfilterable search app blocked during Strict Mode",
                        notificationText = "Google App blocked in Strict Mode — use a browser with SafeSearch.",
                        sessionId = sessionId
                    )
                    return
                }

                val rawUrl = webInfo.rawUrlWithQuery ?: webInfo.extractedFullUrl
                val extractedHost = webInfo.extractedHost
                val fullUrl = webInfo.extractedFullUrl ?: rawUrl
                val isUserAllowlisted = !extractedHost.isNullOrBlank() &&
                    DomainBlockMatcher.isAllowedByWebsiteAllowlist(
                        extractedHost,
                        fullUrl,
                        allowedWebPatterns
                    )

                // B1. Direct YouTube Links & Mobile Web YouTube in Browsers / In-App WebViews (when Study Mode is ON)
                if (contentConfig.youtubeStudyModeEnabled && !rawUrl.isNullOrBlank()) {
                    val approved = container.fastStore.readApprovedChannelsSnapshot()
                    when (val ytUrlDecision = YouTubeStudyEngine.evaluateDirectYouTubeUrl(
                        rawUrl = rawUrl,
                        approved = approved,
                        config = contentConfig,
                        strictMode = strictMode
                    )) {
                        is YouTubeStudyEngine.StudyDecision.BlockPlayback -> {
                            enforceContentProtectionEviction(
                                blockedPackage = pkg,
                                navigateHome = false,
                                reason = ytUrlDecision.reason,
                                notificationText = ytUrlDecision.notificationText,
                                sessionId = sessionId
                            )
                            return
                        }

                        is YouTubeStudyEngine.StudyDecision.NeedsVideoChannelVerification -> {
                            val vid = ytUrlDecision.videoId
                            val urlRes = ytVerificationTracker.evaluateCurrentPlayback(
                                activeVideoId = vid,
                                extractedChannelId = null,
                                observedHandle = null,
                                observedDisplayTitle = null,
                                observedVideoTitle = null,
                                persistedVideoToChannelMap = approved.videoToChannelIdCache,
                                nowMs = SystemClock.elapsedRealtime()
                            )
                            if (urlRes.attribution.status == YouTubeStudyEngine.ChannelAttributionStatus.FAILED) {
                                enforceContentProtectionEviction(
                                    blockedPackage = pkg,
                                    navigateHome = false,
                                    reason = "YouTube video channel verification failed (${urlRes.attribution.failureReason ?: "unverified"})",
                                    notificationText = "Video blocked — channel identity could not be verified.",
                                    sessionId = sessionId
                                )
                                return
                            }
                            if (strictMode) {
                                enforceContentProtectionEviction(
                                    blockedPackage = pkg,
                                    navigateHome = false,
                                    reason = "Verifying YouTube video channel (fail-closed in Strict Mode)",
                                    notificationText = "Verifying channel identity — retry once verified.",
                                    sessionId = sessionId
                                )
                            }
                            urlRes.shouldStartAsyncLookupForVideoId?.let { launchVideoChannelVerification(it) }
                            if (strictMode) return
                        }

                        YouTubeStudyEngine.StudyDecision.Allow -> Unit
                    }
                }

                // B2. Instant Adult Domain Index + Explicit Search Query Cut BEFORE SafeSearch Redirect!
                //     (Prevents explicit searches from reloading or opening a new tab before being cut!)
                if (!isUserAllowlisted && !extractedHost.isNullOrBlank()) {
                    if (container.domainIndex.containsDomain(extractedHost, setOf(WebsiteCategory.ADULT)) != null) {
                        enforceContentProtectionEviction(
                            blockedPackage = pkg,
                            navigateHome = false,
                            reason = "Adult domain blocked by always-on protection",
                            notificationText = "Adult site blocked by Freedom.",
                            sessionId = sessionId
                        )
                        return
                    }
                }

                val safeDecision = if (!rawUrl.isNullOrBlank()) {
                    SafeSearchEngine.evaluateUrl(
                        rawUrl = rawUrl,
                        config = contentConfig,
                        strictMode = strictMode,
                        rules = container.fastStore.getSafeSearchRules()
                    )
                } else {
                    SafeSearchEngine.Decision.NotASearchUrl
                }

                val activeSearchQuery: String? = when (safeDecision) {
                    is SafeSearchEngine.Decision.EnforceRedirect -> safeDecision.searchQuery
                    is SafeSearchEngine.Decision.Compliant -> safeDecision.searchQuery
                    else -> webInfo.googleAppSearchQuery
                }

                val queryOrUrlTarget = activeSearchQuery ?: rawUrl
                val queryCheck = InAppAdultFilterEngine.evaluateQueryOrUrl(queryOrUrlTarget)
                val semanticQueryEval = if (!queryOrUrlTarget.isNullOrBlank()) {
                    container.semanticIntentEngine.evaluate(
                        utterance = queryOrUrlTarget,
                        packageName = pkg,
                        nowElapsedMs = SystemClock.elapsedRealtime()
                    )
                } else {
                    null
                }

                // Share only the semantic verdict with the companion coordinator. The query,
                // URL, and inferred intent remain inside the deterministic protection pipeline.
                semanticQueryEval?.let { evaluation ->
                    val companionDecision = container.companionCore.onProtectionEvaluated(
                        signal = when (evaluation.verdict) {
                            AiVerdict.UNSAFE -> CompanionProtectionSignal.BLOCK_CONFIRMED
                            AiVerdict.SAFE -> CompanionProtectionSignal.SAFE_CONTENT
                            AiVerdict.UNCERTAIN -> CompanionProtectionSignal.BORDERLINE_UNCERTAIN
                        },
                        elapsedRealtimeMs = SystemClock.elapsedRealtime()
                    )
                    if (companionDecision.intervention != CompanionIntervention.NONE) {
                        CompanionNudgeNotifier.show(this@FreedomAccessibilityService, companionDecision)
                    }
                }
                val semanticAllowsBenignContext = semanticQueryEval != null &&
                    semanticQueryEval.verdict == AiVerdict.SAFE &&
                    (semanticQueryEval.intent == SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT ||
                        semanticQueryEval.intent == SemanticIntent.PREVENTION_RECOVERY_ADDICTION ||
                        semanticQueryEval.intent == SemanticIntent.EDUCATIONAL_DISCUSSION ||
                        semanticQueryEval.intent == SemanticIntent.MEDICAL_SCIENTIFIC)
                val shouldBlockQuery = !isUserAllowlisted && (
                    semanticQueryEval?.verdict == AiVerdict.UNSAFE ||
                        (queryCheck.isFlagged && !semanticAllowsBenignContext)
                    )
                if (shouldBlockQuery) {
                    val blockReason = when {
                        semanticQueryEval?.verdict == AiVerdict.UNSAFE ->
                            "Semantic guard: ${semanticQueryEval.intent.displayCategory}"
                        else -> queryCheck.reason.ifBlank { "Explicit search query or URL filtered" }
                    }
                    enforceContentProtectionEviction(
                        blockedPackage = pkg,
                        navigateHome = false,
                        reason = blockReason,
                        notificationText = "Inappropriate search filtered by Freedom.",
                        sessionId = sessionId
                    )
                    return
                }

                // B3. Loop-Free, Tab-Safe, Incognito-Preserving Universal SafeSearch Enforcement
                when (safeDecision) {
                    is SafeSearchEngine.Decision.EnforceRedirect -> {
                        // NEVER fire ACTION_VIEW out of Incognito/Private mode (that would kick the user
                        // to a Normal tab!) — inside Incognito, Freedom's direct query + DOM + domain
                        // filters protect the page in-place with zero reload or mode-switch.
                        if (!webInfo.isIncognitoOrPrivateMode) {
                            val didRedirect = enforceSafeSearchUrlRedirectOnce(
                                browserPackage = pkg,
                                providerId = safeDecision.providerId,
                                providerName = safeDecision.providerName,
                                searchQuery = safeDecision.searchQuery,
                                enforcedUrl = safeDecision.enforcedUrl,
                                sessionId = sessionId
                            )
                            if (didRedirect) return
                        }
                    }

                    is SafeSearchEngine.Decision.BlockSettingsTamper -> {
                        enforceContentProtectionEviction(
                            blockedPackage = pkg,
                            navigateHome = false,
                            reason = safeDecision.reason,
                            notificationText = "${safeDecision.providerName} settings are locked during Strict Mode.",
                            sessionId = sessionId
                        )
                        return
                    }

                    is SafeSearchEngine.Decision.BlockImageSearch -> {
                        enforceContentProtectionEviction(
                            blockedPackage = pkg,
                            navigateHome = false,
                            reason = "Image Search blocked in Strict Mode (${safeDecision.providerName})",
                            notificationText = "Image Search is blocked during Strict Mode.",
                            sessionId = sessionId
                        )
                        return
                    }

                    is SafeSearchEngine.Decision.BlockUnverifiedSearchEngine -> {
                        enforceContentProtectionEviction(
                            blockedPackage = pkg,
                            navigateHome = false,
                            reason = "Unverified search engine blocked during Strict Mode",
                            notificationText = "Unverified search engines are blocked during Strict Mode.",
                            sessionId = sessionId
                        )
                        return
                    }

                    is SafeSearchEngine.Decision.Compliant,
                    SafeSearchEngine.Decision.NotASearchUrl -> Unit
                }

                // B4. Deep Browser/WebView DOM Inspection (Works across Chrome, Brave, Edge, Firefox,
                //     Samsung Internet, Opera, Vivo Browser, Reddit In-App WebView, etc.)
                //     Anti-bounce guard: ONLY skip DOM eviction on genuine empty browser chrome
                //     (New Tab, History, Bookmarks, Downloads) with NO active scrolled WebView.
                //     Never skip when a browser merely auto-hid its URL bar while scrolling a webpage!
                // NEVER skip native Google App (Search, Images, Discover, Lens) as idle browser chrome!
                val shouldSkipIdleBrowserChrome = isKnownBrowserOrGoogle &&
                    !isGoogleApp &&
                    extractedHost.isNullOrBlank() &&
                    activeSearchQuery.isNullOrBlank() &&
                    (webInfo.isBrowserHomeOrHistoryScreen || !webInfo.isCustomTabOrWebView)
                if (shouldSkipIdleBrowserChrome) {
                    continue
                }
                val pageSnippets = BrowserUrlExtractor.collectCombinedContentEvidence(
                    root = root,
                    displayWidth = screenWidth,
                    displayHeight = screenHeight,
                    maxPageSnippets = 44,
                    maxCards = 18,
                    maxTotalEvidence = 64
                ).mergedEvidence

                // Mobile-web YouTube Study Mode check when browsing m.youtube.com/youtube.com in a browser
                if (contentConfig.youtubeStudyModeEnabled &&
                    !extractedHost.isNullOrBlank() &&
                    (extractedHost == "youtube.com" || extractedHost.endsWith(".youtube.com"))
                ) {
                    val isLiveLikePage = pageSnippets.any { s ->
                        YouTubeAccessibilityInspector.isLivePlayerIndicator("", s, s)
                    }
                    val isWatchLikePage = isLiveLikePage || pageSnippets.any { s ->
                        s.equals("Subscribe", ignoreCase = true) ||
                            s.equals("Subscribed", ignoreCase = true) ||
                            s.equals("Comments", ignoreCase = true)
                    }
                    if (isLiveLikePage && !contentConfig.youtubeAllowLiveFromApproved) {
                        enforceContentProtectionEviction(
                            blockedPackage = pkg,
                            navigateHome = false,
                            reason = "YouTube mobile-web Live stream blocked by Study Mode",
                            notificationText = "Live streams are blocked by Freedom Study Mode.",
                            sessionId = sessionId
                        )
                        return
                    }
                    if (isWatchLikePage) {
                        val approved = container.fastStore.readApprovedChannelsSnapshot()
                        val anyApprovedMatch = pageSnippets.any { s ->
                            val (_, canonicalCid) = YouTubeAccessibilityInspector.extractCanonicalIdsFromText(s)
                            approved.matchesAttribution(
                                channelId = canonicalCid,
                                handle = YouTubeStudyEngine.normalizeHandle(s),
                                channelTitle = s
                            )
                        }
                        if (!anyApprovedMatch) {
                            enforceContentProtectionEviction(
                                blockedPackage = pkg,
                                navigateHome = false,
                                reason = if (isLiveLikePage) {
                                    "Unapproved YouTube mobile-web Live stream blocked by Study Mode"
                                } else {
                                    "Unapproved YouTube mobile-web video blocked by Study Mode"
                                },
                                notificationText = "Only approved channels can play in Study Mode.",
                                sessionId = sessionId
                            )
                            return
                        }
                    }
                }

                // Native Google App SafeSearch enforcement (works even outside Strict Mode!):
                // blocks SafeSearch settings tampering, redirects off-banner searches to a browser
                // with `safe=active&ssui=on`, and flags active Google Images views for fast visual scans.
                var nativeGoogleImageSearchActive = false
                if (isGoogleApp && contentConfig.safeSearchEnabled) {
                    when (val googleAppSafe = SafeSearchEngine.evaluateNativeGoogleApp(
                        query = activeSearchQuery,
                        visibleSnippets = pageSnippets,
                        config = contentConfig,
                        strictMode = strictMode
                    )) {
                        is SafeSearchEngine.NativeGoogleAppDecision.BlockSafeSearchTamper -> {
                            enforceContentProtectionEviction(
                                blockedPackage = pkg,
                                navigateHome = false,
                                reason = googleAppSafe.reason,
                                notificationText = "Google SafeSearch is protected by Smaranam.",
                                sessionId = sessionId,
                                isNativeThirdPartyApp = true
                            )
                            return
                        }

                        is SafeSearchEngine.NativeGoogleAppDecision.EnforceSafeSearchInBrowser -> {
                            val targetBrowser = dynamicBrowsers.firstOrNull { it != pkg } ?: "com.android.chrome"
                            val redirected = enforceSafeSearchUrlRedirectOnce(
                                browserPackage = targetBrowser,
                                providerId = "google_native_app",
                                providerName = "Google SafeSearch",
                                searchQuery = googleAppSafe.searchQuery,
                                enforcedUrl = googleAppSafe.enforcedUrl,
                                sessionId = sessionId
                            )
                            if (redirected) return
                        }

                        is SafeSearchEngine.NativeGoogleAppDecision.ImageSearchActive -> {
                            nativeGoogleImageSearchActive = true
                        }

                        SafeSearchEngine.NativeGoogleAppDecision.None -> Unit
                    }
                }

                // Detect visible SafeSearch toggle tampering in browser settings UI (always active when SafeSearch ON)
                if ((strictMode || contentConfig.safeSearchEnabled) && !extractedHost.isNullOrBlank()) {
                    if (SafeSearchEngine.detectSafeSearchSettingsTamperText(
                            host = extractedHost,
                            visibleSnippets = pageSnippets,
                            strictMode = strictMode,
                            alwaysOnSafeSearchEnabled = contentConfig.safeSearchEnabled
                        )
                    ) {
                        enforceContentProtectionEviction(
                            blockedPackage = pkg,
                            navigateHome = false,
                            reason = "Attempt to disable SafeSearch blocked",
                            notificationText = "SafeSearch cannot be weakened while protection is active.",
                            sessionId = sessionId
                        )
                        return
                    }
                }

                // Always-On Prohibited DRM/OTT, FMHY, Redirect & Piracy Mirror Enforcement
                // (Netflix, Prime Video, Hotstar, amazon.*/gp/video, fmhy.*, github.com/fmhy,
                //  reddit.com/r/FREEMEDIAHECKYEAH, OTT WebViews, & rotating piracy mirrors;
                //  strictly preserves YouTube for approved study & Bhagavatam channels!)
                if (!isUserAllowlisted) {
                    val ottPiracyDecision = ProhibitedOttAndPiracyPolicy.evaluateWebOrWebView(
                        host = extractedHost,
                        fullUrl = fullUrl ?: rawUrl,
                        visibleSnippets = pageSnippets,
                        isCustomTabOrWebView = webInfo.isCustomTabOrWebView
                    )
                    if (ottPiracyDecision.shouldBlock) {
                        if (!extractedHost.isNullOrBlank() &&
                            ottPiracyDecision.blockType == ProhibitedOttAndPiracyPolicy.BlockType.PROHIBITED_PIRACY_WEB
                        ) {
                            val normHost = DomainBlockMatcher.normalizeDomain(extractedHost)
                            if (normHost != null) {
                                val hash64 = DomainBlockMatcher.fnv1a64(normHost)
                                container.domainIndex.addAutoLearnedHash(WebsiteCategory.TV_VIDEO, hash64)
                                serviceScope.launch {
                                    container.repository.recordAutoLearnedDomainHash(hash64, WebsiteCategory.TV_VIDEO)
                                }
                            }
                        }
                        enforceContentProtectionEviction(
                            blockedPackage = pkg,
                            navigateHome = ottPiracyDecision.navigateHome,
                            reason = ottPiracyDecision.reason,
                            notificationText = ottPiracyDecision.notificationText,
                            sessionId = sessionId,
                            isNativeThirdPartyApp = isGoogleApp
                        )
                        return
                    }
                }

                val isImageSearchOrPreview = nativeGoogleImageSearchActive ||
                    BrowserUrlExtractor.isGoogleImagesOrMediaPreview(
                        rawUrl = rawUrl,
                        visibleSnippets = pageSnippets,
                        isGoogleApp = isGoogleApp
                    )
                val pageCheck = InAppAdultFilterEngine.evaluateActiveContent(
                    urlOrQuery = activeSearchQuery ?: rawUrl,
                    visibleSnippets = pageSnippets
                )
                val browserMediaTitle = YouTubeAccessibilityInspector.extractWatchTitleFromSnippets(pageSnippets)
                val pageSemanticEval = if (!isUserAllowlisted) {
                    container.semanticIntentEngine.evaluateSurfaceTitleOrPage(
                        primaryTitle = browserMediaTitle ?: activeSearchQuery,
                        visibleSnippets = pageSnippets,
                        packageName = pkg,
                        nowElapsedMs = SystemClock.elapsedRealtime(),
                        allowNeutralSearchQueryGrid = isImageSearchOrPreview
                    )
                } else {
                    null
                }
                if (!isUserAllowlisted && (pageCheck.isFlagged || pageSemanticEval?.verdict == AiVerdict.UNSAFE)) {
                    val blockReason = when {
                        pageSemanticEval?.verdict == AiVerdict.UNSAFE ->
                            "Semantic page/title guard: ${pageSemanticEval.intent.displayCategory}"
                        else -> pageCheck.reason.ifBlank { "Inappropriate search results or page filtered" }
                    }
                    enforceContentProtectionEviction(
                        blockedPackage = pkg,
                        navigateHome = false,
                        reason = blockReason,
                        notificationText = "Inappropriate or mature content filtered by Freedom.",
                        sessionId = sessionId
                    )
                    return
                }

                // Always-on on-device visual recognition for Browsers, WebViews & Google App
                if (!isUserAllowlisted) {
                    val accessibilityImageRegions = if (isImageSearchOrPreview || webInfo.isKnownBrowser || isGoogleApp) {
                        BrowserUrlExtractor.collectVisibleImageRegions(
                            root = root,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            maxRegions = 9
                        )
                    } else {
                        emptyList()
                    }
                    val visualContextSnippets = buildList(pageSnippets.size + 2) {
                        if (!activeSearchQuery.isNullOrBlank()) add(activeSearchQuery)
                        if (!rawUrl.isNullOrBlank()) add(rawUrl)
                        addAll(pageSnippets)
                    }
                    val contentKey = TabRevalidationState.buildTabFingerprint(
                        packageName = pkg,
                        windowId = root?.windowId ?: -1,
                        rawUrl = rawUrl,
                        searchQuery = activeSearchQuery,
                        topVisibleSnippets = pageSnippets,
                        isImageSearchOrPreview = isImageSearchOrPreview
                    )
                    val lowerRawUrl = rawUrl?.lowercase().orEmpty()
                    val isBrowserWatchLayout = lowerRawUrl.contains("youtube.com/watch") ||
                        lowerRawUrl.contains("youtu.be/") ||
                        lowerRawUrl.contains("dailymotion.com/video") ||
                        lowerRawUrl.contains("vimeo.com/")
                    val effectiveSemanticForVisual = when {
                        pageSemanticEval?.verdict == AiVerdict.UNCERTAIN -> pageSemanticEval
                        semanticQueryEval != null -> semanticQueryEval
                        else -> pageSemanticEval
                    }
                    maybeScheduleOnDeviceVisualInspection(
                        pkg = pkg,
                        contentConfig = contentConfig,
                        isKnownBrowser = webInfo.isKnownBrowser,
                        isYouTubeClient = false,
                        isYouTubeWatchOrShorts = false,
                        ytScreenMode = null,
                        ytMiniBounds = null,
                        contextSnippets = visualContextSnippets,
                        sessionId = sessionId,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        isNativeThirdPartyApp = isGoogleApp,
                        isImageSearchOrPreview = isImageSearchOrPreview,
                        contentTransitionKey = contentKey,
                        accessibilityImageRegions = accessibilityImageRegions,
                        semanticEvaluation = effectiveSemanticForVisual,
                        rawUrl = rawUrl,
                        isPortraitWatchLayout = isBrowserWatchLayout,
                        activeMediaTitle = browserMediaTitle
                    )
                }
            } else {
                // C. Silent Always-On Filtering for Native Third-Party Apps (Reddit, Telegram, Discord, Video/Gallery, etc.)
                val snippets = BrowserUrlExtractor.collectCombinedContentEvidence(
                    root = root,
                    displayWidth = screenWidth,
                    displayHeight = screenHeight,
                    maxPageSnippets = 36,
                    maxCards = 14,
                    maxTotalEvidence = 52
                ).mergedEvidence
                if (MatureMediaCatalog.isInAppPiracyAggregator(snippets)) {
                    enforceContentProtectionEviction(
                        blockedPackage = pkg,
                        navigateHome = false,
                        reason = "Piracy or streaming aggregator hub filtered in-app",
                        notificationText = "Unmoderated streaming hub blocked by Freedom.",
                        sessionId = sessionId,
                        isNativeThirdPartyApp = true
                    )
                    return
                }
                val res = InAppAdultFilterEngine.evaluateActiveContent(
                    urlOrQuery = null,
                    visibleSnippets = snippets
                )
                val nativeSemanticEval = container.semanticIntentEngine.evaluateSurfaceTitleOrPage(
                    primaryTitle = snippets.firstOrNull(),
                    visibleSnippets = snippets,
                    packageName = pkg,
                    nowElapsedMs = SystemClock.elapsedRealtime()
                )
                if (res.isFlagged || nativeSemanticEval.verdict == AiVerdict.UNSAFE) {
                    val blockReason = when {
                        nativeSemanticEval.verdict == AiVerdict.UNSAFE ->
                            "Semantic in-app guard: ${nativeSemanticEval.intent.displayCategory}"
                        else -> res.reason.ifBlank { "Inappropriate in-app content filtered" }
                    }
                    enforceContentProtectionEviction(
                        blockedPackage = pkg,
                        navigateHome = false,
                        reason = blockReason,
                        notificationText = "Inappropriate content filtered by Freedom.",
                        sessionId = sessionId,
                        isNativeThirdPartyApp = true
                    )
                    return
                }

                // Always-on on-device visual recognition for video, social & image apps
                maybeScheduleOnDeviceVisualInspection(
                    pkg = pkg,
                    contentConfig = contentConfig,
                    isKnownBrowser = false,
                    isYouTubeClient = false,
                    isYouTubeWatchOrShorts = false,
                    ytScreenMode = null,
                    ytMiniBounds = null,
                    contextSnippets = snippets,
                    sessionId = sessionId,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    isNativeThirdPartyApp = true,
                    semanticEvaluation = nativeSemanticEval
                )
            }
        }
    }

    /**
     * Adaptive, zero-VPN, strictly offline on-device visual protection trigger.
     *
     * - High-confidence explicit nudity, pornography & sexualized anime block IMMEDIATELY on Frame 1.
     * - Borderline kissing, romantic intimacy & suggestive scenes escalate to bounded burst sampling
     *   (400ms via optional MediaProjection or 1,050ms via AccessibilityService.takeScreenshot).
     * - Religious & devotional artwork/videos are protected from false positives.
     * - Never runs when screen is off; auto-unloads LiteRT models after 45s idle.
     */
    private fun maybeScheduleOnDeviceVisualInspection(
        pkg: String,
        contentConfig: ContentProtectionConfig,
        isKnownBrowser: Boolean,
        isYouTubeClient: Boolean,
        isYouTubeWatchOrShorts: Boolean,
        ytScreenMode: YouTubeStudyEngine.ScreenMode?,
        ytMiniBounds: Rect?,
        contextSnippets: List<String>,
        sessionId: Long,
        screenWidth: Int,
        screenHeight: Int,
        isNativeThirdPartyApp: Boolean,
        isImageSearchOrPreview: Boolean = false,
        contentTransitionKey: String = "",
        accessibilityImageRegions: List<VisualRegionAnalyzer.PixelRect> = emptyList(),
        semanticEvaluation: SemanticEvaluationResult? = null,
        rawUrl: String? = null,
        videoPlayerBounds: Rect? = null,
        isPortraitWatchLayout: Boolean = false,
        activeMediaTitle: String? = null,
        isPictureInPictureWindow: Boolean = false
    ) {
        if (!contentConfig.visualProtectionEnabled) return
        val container = (applicationContext as? FreedomApplication)?.container ?: return

        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isInteractive = powerManager?.isInteractive ?: true
        if (!isInteractive) return

        val dynamicExempt = container.installedAppsProvider.getDynamicExemptPackages()
        val inScope = AdaptiveVisualScheduler.isTargetPackage(
            packageName = pkg,
            isKnownBrowser = isKnownBrowser,
            isYouTubeClient = isYouTubeClient,
            ownPackageName = packageName,
            dynamicExemptPackages = dynamicExempt
        )
        if (!inScope) return

        if (activeVisualForegroundPkg != pkg) {
            overlayManager.dismissTransientInspectionVeil()
            delayedImageRecheckPendingKey = ""
            consecutiveScreenshotFailures = 0
            uncertainStaticRecheckCount = 0
            isStaticVideoBackoffActive = false
            pendingVideoSceneCutBurst = false
            tabRevalidationState.onForegroundTransition(pkg, forceVisualBypass = true)
            container.semanticIntentEngine.onPackageChanged(pkg)
            container.temporalVisualRiskTracker.reset(pkg)
        }
        activeVisualForegroundPkg = pkg
        container.visualDecisionEngine.onForegroundPackageChanged(pkg)

        val nowElapsed = SystemClock.elapsedRealtime()
        val burstServiceActive = MediaProjectionBurstService.isActive.value
        container.visualClassifier.updateBurstServiceActive(burstServiceActive)
        val isBurstEscalated = container.visualDecisionEngine.isBurstEscalated(pkg, nowElapsed)
        val isVideoLikely = AdaptiveVisualScheduler.isVideoPlaybackLikely(
            packageName = pkg,
            isYouTubeClient = isYouTubeClient,
            isYouTubeWatchOrShorts = isYouTubeWatchOrShorts,
            rawUrl = rawUrl,
            visibleSnippets = contextSnippets
        )

        val fingerprintChanged = tabRevalidationState.onContentFingerprintObserved(pkg, contentTransitionKey)
        val contentChanged = fingerprintChanged ||
            (contentTransitionKey.isNotEmpty() && contentTransitionKey != lastVisualContentKey)
        val forcedBypassPending = tabRevalidationState.hasForcedVisualBypass(pkg)
        if (contentChanged || forcedBypassPending) {
            delayedImageRecheckPendingKey = ""
            isStaticVideoBackoffActive = false
            if (contentChanged) {
                uncertainStaticRecheckCount = 0
                container.temporalVisualRiskTracker.reset(pkg)
            }
        }
        val recentTransitionOrScroll = contentChanged ||
            forcedBypassPending ||
            (nowElapsed - lastScrollOrTransitionElapsedMs) in 0L..1_500L

        val captureEpoch = tabRevalidationState.currentEpoch()

        val shouldCapture = AdaptiveVisualScheduler.shouldCaptureNow(
            nowElapsedMs = nowElapsed,
            lastCaptureElapsedMs = lastVisualCaptureElapsedMs,
            isInteractive = isInteractive,
            isBurstEscalated = isBurstEscalated || forcedBypassPending || pendingVideoSceneCutBurst,
            isMediaProjectionActive = burstServiceActive,
            isVideoPlaybackLikely = isVideoLikely,
            isScreenTransitionOrScroll = recentTransitionOrScroll,
            isStaticVideoBackoff = isStaticVideoBackoffActive
        )
        if (!shouldCapture) {
            // If a forced revalidation (e.g., tab return after block) arrived before the minimum
            // capture interval elapsed, schedule an immediate follow-up instead of dropping it!
            if (forcedBypassPending || contentChanged || (isVideoLikely && pendingVideoSceneCutBurst)) {
                tabRevalidationState.markPendingRevalidation(pkg, captureEpoch)
                val waitMs = AdaptiveVisualScheduler.requiredIntervalMs(
                    isBurstEscalated = true,
                    isMediaProjectionActive = burstServiceActive,
                    isVideoPlaybackLikely = isVideoLikely
                ).coerceAtMost(380L)
                mainHandler.removeCallbacks(visualRecheckRunnable)
                mainHandler.postDelayed(visualRecheckRunnable, waitMs)
            }
            return
        }
        if (!visualCaptureInFlight.compareAndSet(false, true)) {
            // Never silently drop a tab-switch or retry event while another capture is running!
            if (contentChanged || forcedBypassPending || isImageSearchOrPreview || isVideoLikely) {
                tabRevalidationState.markPendingRevalidation(pkg, captureEpoch)
            }
            return
        }

        val consumedForcedBypass = tabRevalidationState.consumeForcedVisualBypass(pkg)
        val consumedSceneCutBurst = pendingVideoSceneCutBurst
        pendingVideoSceneCutBurst = false
        val bypassStatic = isBurstEscalated || contentChanged || consumedForcedBypass || consumedSceneCutBurst
        lastVisualCaptureElapsedMs = nowElapsed
        if (contentTransitionKey.isNotEmpty()) {
            lastVisualContentKey = contentTransitionKey
        }

        // Reset idle auto-unload timer
        mainHandler.removeCallbacks(visualIdleUnloadRunnable)
        mainHandler.postDelayed(visualIdleUnloadRunnable, AdaptiveVisualScheduler.IDLE_UNLOAD_MS)

        // Never flash a full-screen blue veil before takeScreenshot(): on Android 11+,
        // TYPE_ACCESSIBILITY_OVERLAY is captured inside takeScreenshot(), which blinds the
        // classifier and creates a glitchy UNCERTAIN -> dismiss -> re-show flicker loop.
        val showVeil = false

        val includeQuadrants = AdaptiveVisualScheduler.shouldScanQuadrants(pkg, isKnownBrowser) ||
            isImageSearchOrPreview
        val analysisContext = VisualAnalysisContext(
            packageName = pkg,
            contextSnippets = contextSnippets.take(36),
            strictRomanticKissingEnabled = contentConfig.strictRomanticKissingEnabled,
            isVideoPlayback = isVideoLikely,
            isImageSearchOrPreview = isImageSearchOrPreview
        )
        val captureStartElapsedMs = SystemClock.elapsedRealtime()

        // Path 1: Optional High-Speed MediaProjection Burst Mode (when user opted in)
        if (burstServiceActive) {
            serviceScope.launch(Dispatchers.Default) {
                var capturedBitmap: Bitmap? = null
                try {
                    capturedBitmap = MediaProjectionBurstService.captureLatestFrameBitmap()
                    val captureElapsedMs = (SystemClock.elapsedRealtime() - captureStartElapsedMs).coerceAtLeast(1L)
                    if (capturedBitmap != null) {
                        consecutiveScreenshotFailures = 0
                        val scaledBurstRegions = VisualRegionAnalyzer.scaleRegionsToBitmap(
                            regions = accessibilityImageRegions,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            bitmapWidth = capturedBitmap.width,
                            bitmapHeight = capturedBitmap.height
                        )
                        val scaledVideoBounds = videoPlayerBounds?.let { vb ->
                            VisualRegionAnalyzer.scaleRegionsToBitmap(
                                regions = listOf(
                                    VisualRegionAnalyzer.PixelRect(vb.left, vb.top, vb.right, vb.bottom, fromAccessibility = true)
                                ),
                                screenWidth = screenWidth,
                                screenHeight = screenHeight,
                                bitmapWidth = capturedBitmap.width,
                                bitmapHeight = capturedBitmap.height
                            ).firstOrNull()
                        }
                        processCapturedVisualFrame(
                            bitmap = capturedBitmap,
                            pkg = pkg,
                            captureEpoch = captureEpoch,
                            includeQuadrants = includeQuadrants,
                            bypassStaticSkip = bypassStatic,
                            analysisContext = analysisContext,
                            isYouTubeClient = isYouTubeClient,
                            ytScreenMode = ytScreenMode,
                            ytMiniBounds = ytMiniBounds,
                            isVideoLikely = isVideoLikely,
                            burstServiceActive = true,
                            sessionId = sessionId,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            isNativeThirdPartyApp = isNativeThirdPartyApp,
                            accessibilityImageRegions = scaledBurstRegions,
                            captureElapsedMs = captureElapsedMs,
                            contentTransitionKey = contentTransitionKey,
                            recentTransitionOrScroll = recentTransitionOrScroll,
                            veilShown = showVeil,
                            semanticEvaluation = semanticEvaluation,
                            videoPlayerBounds = scaledVideoBounds,
                            isPortraitWatchLayout = isPortraitWatchLayout,
                            activeMediaTitle = activeMediaTitle,
                            isPictureInPictureWindow = isPictureInPictureWindow
                        )
                    } else {
                        scheduleScreenshotFailureRetry(pkg, captureEpoch, showVeil, isImageSearchOrPreview)
                    }
                } finally {
                    try {
                        if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                            capturedBitmap.recycle()
                        }
                    } catch (_: Throwable) {
                    }
                    visualCaptureInFlight.set(false)
                    if (tabRevalidationState.consumePendingRevalidation(captureEpoch)) {
                        mainHandler.post { recheckActiveWindowsNow() }
                    }
                }
            }
            return
        }

        // Path 2: Default Android 11+ AccessibilityService.takeScreenshot() (zero extra permission popups)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    visualScreenshotCallbackExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            consecutiveScreenshotFailures = 0
                            var softwareBitmap: Bitmap? = null
                            var hardwareBitmap: Bitmap? = null
                            try {
                                val hwBuffer = screenshot.hardwareBuffer
                                val colorSpace = screenshot.colorSpace
                                var fullCopy: Bitmap? = null
                                try {
                                    hardwareBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                    fullCopy = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                                    if (fullCopy != null) {
                                        val targetShortEdge = container.visualClassifier.resourceProfile.budget.captureShortEdgePx
                                        val shortEdge = minOf(fullCopy.width, fullCopy.height)
                                        if (shortEdge > targetShortEdge && shortEdge > 0) {
                                            val scale = targetShortEdge.toFloat() / shortEdge.toFloat()
                                            val dstW = (fullCopy.width * scale).toInt().coerceAtLeast(128)
                                            val dstH = (fullCopy.height * scale).toInt().coerceAtLeast(128)
                                            softwareBitmap = Bitmap.createScaledBitmap(fullCopy, dstW, dstH, true)
                                            fullCopy.recycle()
                                            fullCopy = null
                                        } else {
                                            softwareBitmap = fullCopy
                                            fullCopy = null
                                        }
                                    }
                                } finally {
                                    try {
                                        hwBuffer.close()
                                    } catch (_: Throwable) {
                                    }
                                    try {
                                        if (hardwareBitmap != null && !hardwareBitmap.isRecycled) {
                                            hardwareBitmap.recycle()
                                        }
                                    } catch (_: Throwable) {
                                    }
                                    try {
                                        if (fullCopy != null && !fullCopy.isRecycled) {
                                            fullCopy.recycle()
                                        }
                                    } catch (_: Throwable) {
                                    }
                                }
                            } catch (_: Throwable) {
                                softwareBitmap = null
                            }

                            val captureElapsedMs = (SystemClock.elapsedRealtime() - captureStartElapsedMs).coerceAtLeast(1L)
                            val frameToAnalyze = softwareBitmap
                            if (frameToAnalyze == null) {
                                visualCaptureInFlight.set(false)
                                scheduleScreenshotFailureRetry(pkg, captureEpoch, showVeil, isImageSearchOrPreview)
                                return
                            }

                            val scaledRegions = VisualRegionAnalyzer.scaleRegionsToBitmap(
                                regions = accessibilityImageRegions,
                                screenWidth = screenWidth,
                                screenHeight = screenHeight,
                                bitmapWidth = frameToAnalyze.width,
                                bitmapHeight = frameToAnalyze.height
                            )
                            val scaledVideoBounds = videoPlayerBounds?.let { vb ->
                                VisualRegionAnalyzer.scaleRegionsToBitmap(
                                    regions = listOf(
                                        VisualRegionAnalyzer.PixelRect(vb.left, vb.top, vb.right, vb.bottom, fromAccessibility = true)
                                    ),
                                    screenWidth = screenWidth,
                                    screenHeight = screenHeight,
                                    bitmapWidth = frameToAnalyze.width,
                                    bitmapHeight = frameToAnalyze.height
                                ).firstOrNull()
                            }

                            serviceScope.launch(Dispatchers.Default) {
                                try {
                                    processCapturedVisualFrame(
                                        bitmap = frameToAnalyze,
                                        pkg = pkg,
                                        captureEpoch = captureEpoch,
                                        includeQuadrants = includeQuadrants,
                                        bypassStaticSkip = bypassStatic,
                                        analysisContext = analysisContext,
                                        isYouTubeClient = isYouTubeClient,
                                        ytScreenMode = ytScreenMode,
                                        ytMiniBounds = ytMiniBounds,
                                        isVideoLikely = isVideoLikely,
                                        burstServiceActive = false,
                                        sessionId = sessionId,
                                        screenWidth = screenWidth,
                                        screenHeight = screenHeight,
                                        isNativeThirdPartyApp = isNativeThirdPartyApp,
                                        accessibilityImageRegions = scaledRegions,
                                        captureElapsedMs = captureElapsedMs,
                                        contentTransitionKey = contentTransitionKey,
                                        recentTransitionOrScroll = recentTransitionOrScroll,
                                        veilShown = showVeil,
                                        semanticEvaluation = semanticEvaluation,
                                        videoPlayerBounds = scaledVideoBounds,
                                        isPortraitWatchLayout = isPortraitWatchLayout,
                                        activeMediaTitle = activeMediaTitle,
                                        isPictureInPictureWindow = isPictureInPictureWindow
                                    )
                                } finally {
                                    try {
                                        if (!frameToAnalyze.isRecycled) {
                                            frameToAnalyze.recycle()
                                        }
                                    } catch (_: Throwable) {
                                    }
                                    visualCaptureInFlight.set(false)
                                    if (tabRevalidationState.consumePendingRevalidation(captureEpoch)) {
                                        mainHandler.post { recheckActiveWindowsNow() }
                                    }
                                }
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            // Never fail open on OS screenshot rate-limits during rapid retries!
                            visualCaptureInFlight.set(false)
                            scheduleScreenshotFailureRetry(pkg, captureEpoch, showVeil, isImageSearchOrPreview)
                        }
                    }
                )
            } catch (_: Throwable) {
                visualCaptureInFlight.set(false)
                scheduleScreenshotFailureRetry(pkg, captureEpoch, showVeil, isImageSearchOrPreview)
            }
        } else {
            if (showVeil) overlayManager.dismissTransientInspectionVeil()
            visualCaptureInFlight.set(false)
        }
    }

    /**
     * Prevents repeated-attempt bypasses when rapid retries hit Android's `takeScreenshot()`
     * rate limit (`ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT`): marks the package for forced
     * revalidation and schedules a bounded retry instead of silently failing open.
     */
    private fun scheduleScreenshotFailureRetry(
        pkg: String,
        captureEpoch: Long,
        veilShown: Boolean,
        isImageSearchOrPreview: Boolean
    ) {
        val failures = (consecutiveScreenshotFailures + 1).coerceAtMost(6)
        consecutiveScreenshotFailures = failures
        tabRevalidationState.markPendingRevalidation(pkg, captureEpoch)
        val retryDelayMs = when (failures) {
            1 -> 380L
            2 -> 720L
            else -> 1_060L
        }
        if (veilShown && (!isImageSearchOrPreview || failures >= 2)) {
            overlayManager.dismissTransientInspectionVeil()
        }
        if (activeVisualForegroundPkg == pkg) {
            mainHandler.removeCallbacks(screenshotRetryRunnable)
            mainHandler.postDelayed(screenshotRetryRunnable, retryDelayMs)
        }
    }

    private suspend fun processCapturedVisualFrame(
        bitmap: Bitmap,
        pkg: String,
        captureEpoch: Long,
        includeQuadrants: Boolean,
        bypassStaticSkip: Boolean,
        analysisContext: VisualAnalysisContext,
        isYouTubeClient: Boolean,
        ytScreenMode: YouTubeStudyEngine.ScreenMode?,
        ytMiniBounds: Rect?,
        isVideoLikely: Boolean,
        burstServiceActive: Boolean,
        sessionId: Long,
        screenWidth: Int,
        screenHeight: Int,
        isNativeThirdPartyApp: Boolean,
        accessibilityImageRegions: List<VisualRegionAnalyzer.PixelRect> = emptyList(),
        captureElapsedMs: Long = 0L,
        contentTransitionKey: String = "",
        recentTransitionOrScroll: Boolean = false,
        veilShown: Boolean = false,
        semanticEvaluation: SemanticEvaluationResult? = null,
        videoPlayerBounds: VisualRegionAnalyzer.PixelRect? = null,
        isPortraitWatchLayout: Boolean = false,
        activeMediaTitle: String? = null,
        isPictureInPictureWindow: Boolean = false
    ) {
        val container = (applicationContext as? FreedomApplication)?.container ?: run {
            if (veilShown && !tabRevalidationState.isEpochStale(captureEpoch)) {
                overlayManager.dismissTransientInspectionVeil()
            }
            return
        }
        val result = container.visualClassifier.analyzeBitmap(
            sourceBitmap = bitmap,
            packageName = pkg,
            includeQuadrants = includeQuadrants,
            strictRomanticKissingEnabled = analysisContext.strictRomanticKissingEnabled,
            bypassStaticSkip = bypassStaticSkip,
            accessibilityImageRegions = accessibilityImageRegions,
            captureElapsedMs = captureElapsedMs,
            isVideoPlayback = isVideoLikely,
            videoPlayerBounds = videoPlayerBounds,
            isPortraitWatchLayout = isPortraitWatchLayout
        )

        // Discard stale result if user switched apps OR switched tabs inside the same app!
        // Never dismiss a newer tab's inspection veil when an older epoch's scan finishes late.
        if (activeVisualForegroundPkg != pkg) {
            if (veilShown) overlayManager.dismissTransientInspectionVeil()
            return
        }
        if (tabRevalidationState.isEpochStale(captureEpoch)) {
            tabRevalidationState.markPendingRevalidation(pkg, tabRevalidationState.currentEpoch())
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        // Live temporal video tracking: detects sharp mid-video scene cuts, static lecture backoff,
        // and brief unsafe flashes appearing IN BETWEEN normal scenes inside a 12-second window.
        val temporalEval: TemporalVisualRiskTracker.TemporalEvaluation? =
            if (isVideoLikely && result is VisualFrameAnalysisResult.Analyzed && result.temporalSignature != null) {
                val scores = result.scores
                val isRelProtected = com.example.vision.VisualContentDecisionEngine.isReligiousDevotionalProtected(
                    scores = scores,
                    religiousTextCue = com.example.vision.VisualContentDecisionEngine.hasReligiousDevotionalText(analysisContext.contextSnippets),
                    explicitTextCue = analysisContext.hasExplicitTextCue
                )
                val isMaleExempt = com.example.vision.VisualContentDecisionEngine.isMaleUpperBodyModestExempt(
                    scores = scores,
                    contextSnippets = analysisContext.contextSnippets,
                    explicitTextCue = analysisContext.hasExplicitTextCue
                )
                val frameRisk = TemporalVisualRiskTracker.computeFrameRiskScore(
                    scores = scores,
                    strictRomanticKissingEnabled = analysisContext.strictRomanticKissingEnabled,
                    isReligiousProtected = isRelProtected,
                    isMaleUpperBodyExempt = isMaleExempt
                )
                val tEval = container.temporalVisualRiskTracker.observeFrame(
                    packageName = pkg,
                    signature = result.temporalSignature,
                    frameRiskScore = frameRisk,
                    nowElapsedMs = nowElapsed
                )
                isStaticVideoBackoffActive = tEval.samplingAdvice == TemporalVisualRiskTracker.SamplingAdvice.STATIC_LECTURE_BACKOFF
                pendingVideoSceneCutBurst = tEval.samplingAdvice == TemporalVisualRiskTracker.SamplingAdvice.IMMEDIATE_SCENE_CUT_BURST
                tEval
            } else {
                null
            }

        val multimodalVerdict = container.visualSemanticEngine.interpretAndFuse(
            frameResult = result,
            visualContext = analysisContext,
            decisionEngine = container.visualDecisionEngine,
            semanticResult = semanticEvaluation,
            nowElapsedMs = nowElapsed,
            temporalEvaluation = temporalEval
        )

        // Tier-1 privacy-safe caption/title + temporal sequence fusion (zero microphone/audio!)
        val fusedVideoVerdict = if (isVideoLikely) {
            val captionMeta = MultimodalCaptionAndContextFusion.CaptionAndMediaMetadata(
                visibleCaptionLines = analysisContext.contextSnippets.take(4),
                mediaTitle = activeMediaTitle.orEmpty()
            )
            MultimodalCaptionAndContextFusion.fuse(
                visualVerdict = multimodalVerdict,
                temporalEvaluation = temporalEval,
                captionMetadata = captionMeta,
                semanticEngine = container.semanticIntentEngine,
                packageName = pkg,
                nowElapsedMs = nowElapsed
            )
        } else {
            null
        }

        val baseEvaluation = multimodalVerdict.evaluation
        val effectiveVerdict = if (fusedVideoVerdict?.verdict == AiVerdict.UNSAFE) {
            AiVerdict.UNSAFE
        } else {
            baseEvaluation.verdict
        }
        val decision = if (effectiveVerdict == AiVerdict.UNSAFE && baseEvaluation.decision !is VisualDecision.BlockImmediate) {
            VisualDecision.BlockImmediate(
                reason = "Mid-video unsafe sequence or caption confirmed on-device",
                notificationText = "Inappropriate mid-video scene was blocked on-device.",
                category = (baseEvaluation.decision as? VisualDecision.EscalateBorderlineBurst)?.category
                    ?: VisualCategory.INTIMATE_SUGGESTIVE,
                confidence = fusedVideoVerdict?.confidence ?: 0.88f,
                zeroDelayExplicit = false
            )
        } else {
            baseEvaluation.decision
        }
        container.visualClassifier.recordPolicyOutcome(
            verdict = effectiveVerdict,
            blockCategory = (decision as? VisualDecision.BlockImmediate)?.category
        )

        // The companion receives only the final abstract protection outcome. It never receives
        // the inspected frame, accessibility text, page title, URL, or semantic input text.
        if (effectiveVerdict != AiVerdict.SAFE) {
            val companionDecision = container.companionCore.onProtectionEvaluated(
                signal = if (effectiveVerdict == AiVerdict.UNSAFE) {
                    CompanionProtectionSignal.BLOCK_CONFIRMED
                } else {
                    CompanionProtectionSignal.BORDERLINE_UNCERTAIN
                },
                elapsedRealtimeMs = nowElapsed
            )
            if (companionDecision.intervention != CompanionIntervention.NONE) {
                CompanionNudgeNotifier.show(this@FreedomAccessibilityService, companionDecision)
            }
        }

        // Record perceptual fingerprint verdict in bounded RAM cache:
        // - UNSAFE hashes (full frame + dominant tile) are persisted in RAM so retries NEVER bypass!
        // - SAFE hashes are cached ONLY when non-blurred & verified; UNCERTAIN is NEVER cached.
        if (result is VisualFrameAnalysisResult.Analyzed) {
            val block = decision as? VisualDecision.BlockImmediate
            container.visualClassifier.recordVerdictFingerprint(
                packageName = pkg,
                fullFrameHash = result.fullFrameHash,
                peakTileHash = result.peakTileHash,
                verdict = effectiveVerdict,
                category = block?.category,
                confidence = block?.confidence ?: result.scores.peakExplicitScore,
                reason = block?.reason ?: "",
                notificationText = block?.notificationText ?: "",
                sharpnessScore = result.scores.sharpnessScore,
                isBlurredPreview = result.scores.isBlurredPreview,
                nowElapsedMs = nowElapsed
            )
        }

        when (effectiveVerdict) {
            AiVerdict.UNSAFE -> {
                val blockDecision = decision as? VisualDecision.BlockImmediate ?: run {
                    if (veilShown) overlayManager.dismissTransientInspectionVeil()
                    return
                }
                mainHandler.removeCallbacks(visualRecheckRunnable)
                mainHandler.removeCallbacks(delayedImageRecheckRunnable)
                mainHandler.removeCallbacks(screenshotRetryRunnable)
                mainHandler.post {
                    if (activeVisualForegroundPkg != pkg) {
                        overlayManager.dismissTransientInspectionVeil()
                        return@post
                    }
                    enforceVisualBlockDecision(
                        pkg = pkg,
                        decision = blockDecision,
                        isYouTubeClient = isYouTubeClient,
                        ytScreenMode = ytScreenMode,
                        ytMiniBounds = ytMiniBounds,
                        sessionId = sessionId,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        isNativeThirdPartyApp = isNativeThirdPartyApp,
                        isPictureInPictureWindow = isPictureInPictureWindow
                    )
                    overlayManager.dismissTransientInspectionVeil()
                }
            }

            AiVerdict.UNCERTAIN -> {
                val delayMs = AdaptiveVisualScheduler.requiredIntervalMs(
                    isBurstEscalated = true,
                    isMediaProjectionActive = burstServiceActive,
                    isVideoPlaybackLikely = isVideoLikely
                )
                if (veilShown) {
                    overlayManager.dismissTransientInspectionVeil()
                }

                if (result is VisualFrameAnalysisResult.SkippedStatic) {
                    // Static frame whose previous verdict was NOT confirmed SAFE -> force up to 2
                    // fresh scans (never fails open / never cached SAFE, and never spins infinitely!).
                    if (uncertainStaticRecheckCount < 2) {
                        uncertainStaticRecheckCount++
                        tabRevalidationState.onForegroundTransition(pkg, forceVisualBypass = true)
                        container.visualClassifier.invalidateFrameCache(pkg)
                        mainHandler.removeCallbacks(visualRecheckRunnable)
                        mainHandler.postDelayed(visualRecheckRunnable, delayMs.coerceAtMost(480L))
                    } else if (isVideoLikely && activeVisualForegroundPkg == pkg) {
                        val nextVideoDelayMs = AdaptiveVisualScheduler.requiredIntervalMs(
                            isBurstEscalated = false,
                            isMediaProjectionActive = burstServiceActive,
                            isVideoPlaybackLikely = true,
                            isStaticVideoBackoff = true
                        )
                        mainHandler.removeCallbacks(visualRecheckRunnable)
                        mainHandler.postDelayed(visualRecheckRunnable, nextVideoDelayMs)
                    }
                } else if (decision is VisualDecision.EscalateBorderlineBurst) {
                    uncertainStaticRecheckCount = 0
                    mainHandler.removeCallbacks(visualRecheckRunnable)
                    mainHandler.postDelayed(visualRecheckRunnable, delayMs)
                } else if (analysisContext.isImageSearchOrPreview && activeVisualForegroundPkg == pkg) {
                    // Unavailable / blank frame during image preview -> bounded retry rather than
                    // failing open or spinning endlessly on FLAG_SECURE / blank frames.
                    if (uncertainStaticRecheckCount < 2) {
                        uncertainStaticRecheckCount++
                        mainHandler.removeCallbacks(visualRecheckRunnable)
                        mainHandler.postDelayed(visualRecheckRunnable, delayMs.coerceAtMost(700L))
                    }
                } else if (isVideoLikely && activeVisualForegroundPkg == pkg) {
                    val nextVideoDelayMs = AdaptiveVisualScheduler.requiredIntervalMs(
                        isBurstEscalated = pendingVideoSceneCutBurst,
                        isMediaProjectionActive = burstServiceActive,
                        isVideoPlaybackLikely = true,
                        isStaticVideoBackoff = isStaticVideoBackoffActive
                    )
                    mainHandler.removeCallbacks(visualRecheckRunnable)
                    mainHandler.postDelayed(visualRecheckRunnable, nextVideoDelayMs)
                }
            }

            AiVerdict.SAFE -> {
                uncertainStaticRecheckCount = 0
                if (veilShown) overlayManager.dismissTransientInspectionVeil()
                val wasBlurred = (result as? VisualFrameAnalysisResult.Analyzed)?.scores?.isBlurredPreview == true
                if (!isVideoLikely &&
                    (analysisContext.isImageSearchOrPreview || wasBlurred || recentTransitionOrScroll) &&
                    contentTransitionKey.isNotEmpty() &&
                    delayedImageRecheckPendingKey != contentTransitionKey &&
                    activeVisualForegroundPkg == pkg
                ) {
                    // Schedule ONE bounded delayed-load recheck so lazily loaded or blur->clear
                    // thumbnails are automatically re-scanned as soon as network decoding finishes!
                    delayedImageRecheckPendingKey = contentTransitionKey
                    val delayMs = if (burstServiceActive) {
                        AdaptiveVisualScheduler.DELAYED_IMAGE_LOAD_PROJECTION_RECHECK_MS
                    } else {
                        AdaptiveVisualScheduler.DELAYED_IMAGE_LOAD_RECHECK_MS
                    }
                    mainHandler.removeCallbacks(delayedImageRecheckRunnable)
                    mainHandler.postDelayed(delayedImageRecheckRunnable, delayMs)
                } else if (isVideoLikely && activeVisualForegroundPkg == pkg) {
                    // ALWAYS keep continuous mid-video monitoring alive (600ms MediaProjection /
                    // 1,050ms Accessibility during motion; 320ms/1,020ms on sharp scene cuts;
                    // 2,400ms backoff ONLY when static lecture slides are confirmed!).
                    val nextVideoDelayMs = AdaptiveVisualScheduler.requiredIntervalMs(
                        isBurstEscalated = pendingVideoSceneCutBurst,
                        isMediaProjectionActive = burstServiceActive,
                        isVideoPlaybackLikely = true,
                        isStaticVideoBackoff = isStaticVideoBackoffActive
                    )
                    mainHandler.removeCallbacks(visualRecheckRunnable)
                    mainHandler.postDelayed(visualRecheckRunnable, nextVideoDelayMs)
                }
            }
        }
    }

    private fun enforceVisualBlockDecision(
        pkg: String,
        decision: VisualDecision.BlockImmediate,
        isYouTubeClient: Boolean,
        ytScreenMode: YouTubeStudyEngine.ScreenMode?,
        ytMiniBounds: Rect?,
        sessionId: Long,
        screenWidth: Int,
        screenHeight: Int,
        isNativeThirdPartyApp: Boolean,
        isPictureInPictureWindow: Boolean = false
    ) {
        if (isYouTubeClient && isPictureInPictureWindow) {
            closeCurrentYouTubePipWindow(pkg, sessionId, screenWidth, screenHeight)
            return
        }
        if (isYouTubeClient) {
            val cutAction = when (ytScreenMode) {
                YouTubeStudyEngine.ScreenMode.WATCH_PLAYER,
                YouTubeStudyEngine.ScreenMode.LIVE_PLAYER ->
                    YouTubeStudyEngine.PlaybackCutAction.CLOSE_WATCH_AND_MINIPLAYER
                YouTubeStudyEngine.ScreenMode.MINI_PLAYER ->
                    YouTubeStudyEngine.PlaybackCutAction.CLOSE_MINIPLAYER_ONLY
                YouTubeStudyEngine.ScreenMode.SHORTS_PLAYER ->
                    YouTubeStudyEngine.PlaybackCutAction.EXIT_SHORTS_TO_HOME
                else -> YouTubeStudyEngine.PlaybackCutAction.EXIT_SEARCH_RESULTS
            }
            enforceYouTubeInAppVideoCut(
                blockedPackage = pkg,
                root = rootInActiveWindow,
                cutAction = cutAction,
                reason = decision.reason,
                notificationText = decision.notificationText,
                sessionId = sessionId,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                miniPlayerBounds = ytMiniBounds
            )
            return
        }

        // For Google App, browsers, and video/social apps: request transient audio focus pause + evict cleanly
        requestTransientAudioPauseForVisualBlock()
        enforceContentProtectionEviction(
            blockedPackage = pkg,
            navigateHome = false,
            reason = decision.reason,
            notificationText = decision.notificationText,
            sessionId = sessionId,
            isNativeThirdPartyApp = isNativeThirdPartyApp
        )
    }

    private fun closeCurrentYouTubePipWindow(
        pkg: String,
        sessionId: Long,
        screenWidth: Int,
        screenHeight: Int
    ) {
        val allWindows = runCatching { windows }.getOrNull().orEmpty()
        val targetWindow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            allWindows.firstOrNull { window ->
                if (!window.isInPictureInPictureMode) return@firstOrNull false
                val root = runCatching { window.root }.getOrNull()
                root?.packageName?.toString() == pkg
            }
        } else {
            null
        }
        val targetRoot = targetWindow?.let { runCatching { it.root }.getOrNull() }
        if (targetWindow != null && targetRoot != null) {
            val bounds = Rect()
            targetWindow.getBoundsInScreen(bounds)
            closeYouTubePipWindow(
                pkg = pkg,
                targetRoot = targetRoot,
                targetBounds = bounds,
                allWindows = allWindows,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                sessionId = sessionId
            )
        } else {
            // If the OEM hides the PiP window from Accessibility enumeration, fail closed:
            // stop audio and evict the client rather than leaving an unsafe floating player alive.
            stopBackgroundYouTubePlayback(pkg, sessionId, notify = false)
            performGlobalAction(GLOBAL_ACTION_HOME)
            scheduleBackgroundProcessKill(pkg)
            scheduleThrottledRecheck(420L)
        }
    }

    private fun requestTransientAudioPauseForVisualBlock() {
        runCatching {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                am.requestAudioFocus(req)
                mainHandler.postDelayed({ runCatching { am.abandonAudioFocusRequest(req) } }, 450L)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        }
    }

    /**
     * Cuts playback INSIDE YouTube / Morphe YT / ReVanced without exiting YouTube into Android PiP:
     *  - Watch/Live: Pause -> Back (collapses to miniplayer) -> multi-pass Miniplayer Close (×) + gesture fallback.
     *  - Miniplayer: Immediately clicks Miniplayer Close (×) or taps its right-edge Close button.
     *  - Shorts: Clicks bottom Home tab (or Back if unavailable) while keeping YouTube open.
     *  - Unverifiable 3P Client (Strict Mode): Evicts app to Home.
     */
    private fun enforceYouTubeInAppVideoCut(
        blockedPackage: String,
        root: AccessibilityNodeInfo?,
        cutAction: YouTubeStudyEngine.PlaybackCutAction,
        reason: String,
        notificationText: String,
        sessionId: Long,
        screenWidth: Int,
        screenHeight: Int,
        miniPlayerBounds: Rect? = null
    ) {
        val key = "ytcut:$blockedPackage:${cutAction.name}"
        val throttleMs = if (cutAction == YouTubeStudyEngine.PlaybackCutAction.EXIT_SEARCH_RESULTS) 500L else 340L
        if (shouldThrottle(key, throttleMs)) {
            scheduleThrottledRecheck(throttleMs + 40L)
            return
        }

        when (cutAction) {
            YouTubeStudyEngine.PlaybackCutAction.CLOSE_WATCH_AND_MINIPLAYER -> {
                YouTubeAccessibilityInspector.tryPauseActiveVideo(root)
                // Anti-bounce lockout: if Watch was JUST collapsed (<1.5s ago), do NOT press Back
                // a second time immediately, but ALWAYS schedule a follow-up recheck once the
                // lockout clears so repeatedly reopening an unapproved video NEVER stays open!
                if (!isWithinWatchCollapseBackLockout(blockedPackage)) {
                    lastWatchCollapseCutPkg = blockedPackage
                    lastWatchCollapseCutTimeMs = SystemClock.elapsedRealtime()
                    performGlobalAction(GLOBAL_ACTION_BACK)
                } else {
                    scheduleThrottledRecheck(450L)
                }
                scheduleMiniPlayerClosePasses(blockedPackage, screenWidth, screenHeight, miniPlayerBounds)
            }

            YouTubeStudyEngine.PlaybackCutAction.CLOSE_MINIPLAYER_ONLY -> {
                // Pause FIRST, even when the close button is immediately available.
                YouTubeAccessibilityInspector.tryPauseActiveVideo(root)
                val closed = YouTubeAccessibilityInspector.tryCloseMiniPlayer(root, screenWidth, screenHeight)
                if (!closed) {
                    val liveBounds = miniPlayerBounds
                        ?: YouTubeAccessibilityInspector.findLiveMiniPlayerBounds(root, screenWidth, screenHeight)
                    if (liveBounds != null && liveBounds.width() > 0) {
                        val tapX = (liveBounds.right - (26f * resources.displayMetrics.density))
                            .coerceIn(liveBounds.left + 8f, screenWidth - 8f)
                        val tapY = liveBounds.exactCenterY().coerceIn(8f, screenHeight - 8f)
                        dispatchTapGesture(tapX, tapY)
                    }
                    scheduleMiniPlayerClosePasses(blockedPackage, screenWidth, screenHeight, liveBounds)
                }
            }

            YouTubeStudyEngine.PlaybackCutAction.EXIT_SHORTS_TO_HOME -> {
                val switchedTab = YouTubeAccessibilityInspector.tryNavigateShortsToHome(
                    root = root,
                    screenHeight = screenHeight,
                    screenWidth = screenWidth
                )
                if (!switchedTab) {
                    if (!isWithinWatchCollapseBackLockout(blockedPackage)) {
                        lastWatchCollapseCutPkg = blockedPackage
                        lastWatchCollapseCutTimeMs = SystemClock.elapsedRealtime()
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    } else {
                        scheduleThrottledRecheck(450L)
                    }
                }
            }

            YouTubeStudyEngine.PlaybackCutAction.EXIT_SEARCH_RESULTS -> {
                if (!isWithinWatchCollapseBackLockout(blockedPackage)) {
                    lastWatchCollapseCutPkg = blockedPackage
                    lastWatchCollapseCutTimeMs = SystemClock.elapsedRealtime()
                    performGlobalAction(GLOBAL_ACTION_BACK)
                } else {
                    scheduleThrottledRecheck(450L)
                }
            }

            YouTubeStudyEngine.PlaybackCutAction.CLOSE_PIP_WINDOW -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }

            YouTubeStudyEngine.PlaybackCutAction.EVICT_CLIENT_HOME -> {
                stopBackgroundYouTubePlayback(blockedPackage, sessionId, notify = false)
                performGlobalAction(GLOBAL_ACTION_HOME)
                scheduleBackgroundProcessKill(blockedPackage)
            }
        }

        showThrottledBlockedAlert(blockedPackage, notificationText)

        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(blockedPackage)
        recordThrottledBlockEvent(
            sessionId = sessionId,
            blockedPackage = blockedPackage,
            appLabel = appLabel,
            reason = reason
        )
    }

    /**
     * Immediately stops background audio playback (e.g., Morphe YT / ReVanced / YouTube Premium
     * when the user taps an unapproved video and immediately presses Home before it finishes loading).
     */
    private fun stopBackgroundYouTubePlayback(
        ytPackage: String,
        sessionId: Long,
        notify: Boolean = true
    ) {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null) {
            runCatching {
                val now = SystemClock.uptimeMillis()
                am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
                am.dispatchMediaKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
                am.dispatchMediaKeyEvent(KeyEvent(now + 40, now + 40, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP, 0))
                am.dispatchMediaKeyEvent(KeyEvent(now + 40, now + 60, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP, 0))
            }
            // Grab transient audio focus briefly so background players immediately yield & pause
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setOnAudioFocusChangeListener { }
                        .build()
                    am.requestAudioFocus(req)
                    mainHandler.postDelayed({ runCatching { am.abandonAudioFocusRequest(req) } }, 450L)
                } else {
                    @Suppress("DEPRECATION")
                    am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                }
            }
        }
        scheduleBackgroundProcessKill(ytPackage)

        if (notify) {
            FreedomBlockNotifier.showBlockedAlert(
                context = this,
                message = "Unverified background YouTube playback stopped by Freedom."
            )
            val container = (applicationContext as? FreedomApplication)?.container ?: return
            val appLabel = container.installedAppsProvider.getAppLabel(ytPackage)
            serviceScope.launch {
                container.repository.recordBlockEvent(
                    sessionId = sessionId,
                    packageName = ytPackage,
                    appLabel = appLabel,
                    reason = "Unverified background YouTube playback stopped"
                )
            }
        }
    }

    /**
     * Rapidly clicks YouTube / Morphe YT's bottom miniplayer Close ("×") button right after
     * collapsing a blocked Watch player so video & audio stop completely INSIDE the app.
     * Re-scans the LIVE Accessibility tree on every pass to locate the freshly rendered
     * miniplayer bar coordinates (never relies solely on stale Watch-screen bounds!).
     */
    private fun scheduleMiniPlayerClosePasses(
        ytPackage: String,
        screenWidth: Int,
        screenHeight: Int,
        fallbackMiniBounds: Rect? = null
    ) {
        val delays = longArrayOf(150L, 350L, 620L, 960L)
        var miniPlayerConfirmedClosed = false
        for ((idx, delayMs) in delays.withIndex()) {
            mainHandler.postDelayed({
                if (miniPlayerConfirmedClosed) return@postDelayed
                val activeRoot = runCatching { rootInActiveWindow }.getOrNull() ?: return@postDelayed
                if (activeRoot.packageName?.toString() != ytPackage) return@postDelayed

                val closed = YouTubeAccessibilityInspector.tryCloseMiniPlayer(activeRoot, screenWidth, screenHeight)
                if (closed) {
                    miniPlayerConfirmedClosed = true
                    return@postDelayed
                }

                // Dynamically re-locate the freshly rendered miniplayer bar on screen
                val liveBounds = YouTubeAccessibilityInspector.findLiveMiniPlayerBounds(
                    root = activeRoot,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight
                ) ?: if (idx == 0) fallbackMiniBounds else null

                if (liveBounds == null) {
                    // After the initial 150ms settle window, absence of any live miniplayer means it's closed!
                    if (idx >= 1) miniPlayerConfirmedClosed = true
                    return@postDelayed
                }

                YouTubeAccessibilityInspector.tryPauseActiveVideo(activeRoot)

                if (liveBounds.width() > 0 && (idx == 1 || idx == 2)) {
                    val density = resources.displayMetrics.density
                    val rightInsetDp = if (idx == 1) 26f else 36f
                    val tapX = (liveBounds.right - (rightInsetDp * density))
                        .coerceIn(liveBounds.left + 8f, screenWidth - 8f)
                    val tapY = liveBounds.exactCenterY().coerceIn(8f, screenHeight - 8f)
                    dispatchTapGesture(tapX, tapY)
                } else if (idx == 3) {
                    // Final safety pass: ensure audio is silenced if OEM blocked gesture
                    val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    if (am != null) {
                        runCatching {
                            val now = SystemClock.uptimeMillis()
                            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
                            am.dispatchMediaKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
                        }
                    }
                }
            }, delayMs)
        }
    }

    /**
     * Safety net: if a YouTube client enters Picture-in-Picture with an unapproved video,
     * immediately dismisses/closes the PiP window so playback cannot continue in the corner.
     */
    private fun closeYouTubePipWindow(
        pkg: String,
        targetRoot: AccessibilityNodeInfo?,
        targetBounds: Rect,
        allWindows: List<AccessibilityWindowInfo>,
        screenWidth: Int,
        screenHeight: Int,
        sessionId: Long
    ) {
        val key = "ytpip:$pkg"
        if (shouldThrottle(key, 360L)) {
            scheduleThrottledRecheck(400L)
            return
        }

        // Use the same system-safe PiP dismissal path as focus-session app blocking.
        // Do not drag across the display: that can interact with system navigation/shade UI.
        attemptDismissPictureInPicture(
            targetRoot = targetRoot,
            targetBounds = targetBounds,
            allWindows = allWindows
        )

        showThrottledBlockedAlert(pkg, "Unapproved YouTube PiP playback stopped by Freedom.")

        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(pkg)
        recordThrottledBlockEvent(
            sessionId = sessionId,
            blockedPackage = pkg,
            appLabel = appLabel,
            reason = "Unapproved YouTube PiP stopped"
        )
    }

    /**
     * Strictly single-shot, loop-free SafeSearch enforcement:
     *  - Deduplicates per `(browserPackage, providerId, normalizedQuery)` for 10 minutes so even if
     *    Bing, Brave Search, or Google strips the query parameter from the address bar after load,
     *    Freedom NEVER reloads again or spams new tabs!
     *  - Uses Freedom's own `packageName` as `Browser.EXTRA_APPLICATION_ID` so Chrome reuses its
     *    single Freedom tab instead of spawning extra tabs.
     *  - Returns true if a redirect was dispatched, false if already enforced for this query.
     */
    private fun enforceSafeSearchUrlRedirectOnce(
        browserPackage: String,
        providerId: String,
        providerName: String,
        searchQuery: String?,
        enforcedUrl: String,
        sessionId: Long
    ): Boolean {
        val now = SystemClock.elapsedRealtime()
        val normQuery = searchQuery?.trim()?.lowercase().orEmpty()
        val dedupKey = "$browserPackage:$providerId:${normQuery.hashCode()}"
        val lastAt = recentEnforcedSafeSearchQueries[dedupKey]
        if (lastAt != null && (now - lastAt) < 600_000L) {
            return false
        }
        // Keep dedup cache tiny in memory
        if (recentEnforcedSafeSearchQueries.size > 64) {
            val cutoff = now - 600_000L
            recentEnforcedSafeSearchQueries.entries.removeIf { it.value < cutoff }
        }
        recentEnforcedSafeSearchQueries[dedupKey] = now

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(enforcedUrl)).apply {
            setPackage(browserPackage)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        }
        val launched = runCatching {
            startActivity(intent)
            true
        }.getOrDefault(false)

        if (!launched) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }

        FreedomBlockNotifier.showBlockedAlert(
            context = this,
            message = "$providerName enforced by Freedom."
        )

        val container = (applicationContext as? FreedomApplication)?.container ?: return true
        val appLabel = container.installedAppsProvider.getAppLabel(browserPackage)
        serviceScope.launch {
            container.repository.recordBlockEvent(
                sessionId = sessionId,
                packageName = browserPackage,
                appLabel = appLabel,
                reason = "$providerName enforced"
            )
        }
        return true
    }

    private fun invalidateProtectionStateAfterEviction(blockedPackage: String) {
        tabRevalidationState.onContentEvicted(blockedPackage)
        lastVisualContentKey = ""
        delayedImageRecheckPendingKey = ""
        (applicationContext as? FreedomApplication)?.container?.visualClassifier?.invalidateFrameCache(blockedPackage)
    }

    /**
     * Clean eviction for SafeSearch tampering, browser YouTube links, and In-App Adult Protection.
     * Never logs URLs, search queries, or explicit titles, and never attaches a floating mask overlay.
     *
     * Bug 2 anti-bypass guarantee:
     *  - Uses a tight 320ms anti-double-back debounce (instead of 1,200ms) so rapid repeated attempts
     *    cannot slip through a long throttle window.
     *  - Always invalidates static/SAFE caches while PRESERVING cached UNSAFE fingerprints.
     *  - Always schedules a single bounded 420ms follow-up recheck (including on Google App &
     *    repeated attempt #2..#50) so returning to or retrying unsafe content NEVER bypasses blocking.
     */
    private fun enforceContentProtectionEviction(
        blockedPackage: String,
        navigateHome: Boolean,
        reason: String,
        notificationText: String,
        sessionId: Long,
        isNativeThirdPartyApp: Boolean = false
    ) {
        val key = "cp:$blockedPackage"
        val throttleMs = 320L
        if (shouldThrottle(key, throttleMs)) {
            // Even when debouncing duplicate Back presses within 320ms, NEVER drop verification!
            scheduleEvictionFollowUpRecheck(360L)
            return
        }

        invalidateProtectionStateAfterEviction(blockedPackage)

        if (navigateHome) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            scheduleBackgroundProcessKill(blockedPackage)
        } else {
            val now = SystemClock.elapsedRealtime()
            if (blockedPackage == lastEvictionRecheckPkg && (now - lastEvictionTimeMs) < 2_200L) {
                lastEvictionRecheckCount++
            } else {
                lastEvictionRecheckPkg = blockedPackage
                lastEvictionRecheckCount = 1
            }
            lastEvictionTimeMs = now

            performGlobalAction(GLOBAL_ACTION_BACK)
            // Always schedule ONE bounded follow-up recheck after eviction (both browsers AND
            // Google App, regardless of retry count) so repeated attempts 10x/20x/50x can never
            // land back on the unsafe tab/thumbnail without immediate re-verification.
            scheduleEvictionFollowUpRecheck(420L)
        }

        showThrottledBlockedAlert(blockedPackage, notificationText)

        val container = (applicationContext as? FreedomApplication)?.container ?: return
        val appLabel = container.installedAppsProvider.getAppLabel(blockedPackage)
        recordThrottledBlockEvent(
            sessionId = sessionId,
            blockedPackage = blockedPackage,
            appLabel = appLabel,
            reason = reason
        )
    }

    /**
     * Launches a bounded, non-blocking IO lookup for [videoId] with timeout safety.
     * Binds the result to [videoId] via [ytVerificationTracker] and discards any stale
     * completion if the user already switched to a different video.
     */
    private fun launchVideoChannelVerification(videoId: String) {
        val cleanVid = videoId.trim()
        if (!YouTubeStudyEngine.isValidVideoId(cleanVid)) return
        val container = (applicationContext as? FreedomApplication)?.container ?: return
        serviceScope.launch {
            var resolvedCid: String? = null
            var failureReason: String? = null
            try {
                resolvedCid = withTimeoutOrNull(8_000L) {
                    container.repository.verifyAndCacheDirectVideoChannel(cleanVid)
                }
                if (resolvedCid == null) {
                    failureReason = "Timed out or unresolvable channel metadata"
                }
            } catch (e: Exception) {
                failureReason = e.message ?: "Verification error"
            }
            val completion = ytVerificationTracker.completeAsyncLookup(
                videoId = cleanVid,
                resolvedChannelId = resolvedCid,
                failureReason = failureReason,
                nowMs = SystemClock.elapsedRealtime()
            )
            // Discard stale results completely if the user switched videos before completion!
            if (completion.appliedToCurrentVideo) {
                mainHandler.post { recheckActiveWindowsNow() }
            }
        }
    }

    /**
     * Resolves actual Android display dimensions from WindowManager / DisplayMetrics —
     * NEVER inferred from AccessibilityNodeInfo root bounds (which may only cover a partial window).
     */
    private fun getActualDisplayDimensions(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val bounds = runCatching { wm?.currentWindowMetrics?.bounds }.getOrNull()
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    override fun onInterrupt() {
        mainHandler.removeCallbacks(floatingWatchdogRunnable)
        mainHandler.removeCallbacks(throttledEnforcementRecheckRunnable)
        mainHandler.removeCallbacks(trailingContentRecheckRunnable)
        mainHandler.removeCallbacks(evictionFollowUpRecheckRunnable)
        throttledRecheckGate.cancel()
        trailingContentRecheckGate.cancel()
        evictionRecheckGate.cancel()
        mainHandler.removeCallbacks(visualRecheckRunnable)
        mainHandler.removeCallbacks(delayedImageRecheckRunnable)
        mainHandler.removeCallbacks(visualIdleUnloadRunnable)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissTransientInspectionVeil()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterTimeAndScreenReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        throttledRecheckGate.cancel()
        trailingContentRecheckGate.cancel()
        evictionRecheckGate.cancel()
        ytVerificationTracker.clearAllCache()
        (applicationContext as? FreedomApplication)?.container?.let { container ->
            container.visualDecisionEngine.reset()
            container.semanticIntentEngine.clearContext()
        }
        runCatching { visualScreenshotCallbackExecutor.shutdownNow() }
        if (::overlayManager.isInitialized) {
            overlayManager.dismiss()
        }
        _isRunning.value = false
        if (instance === this) instance = null
        serviceScope.cancel()
    }

    companion object {
        private const val COMPANION_EVALUATION_INTERVAL_MS = 60_000L
        private const val CANDIDATE_PREFETCH_COOLDOWN_MS = 30_000L
        private const val CANDIDATE_PREFETCH_CACHE_TTL_MS = 10 * 60_000L
        private const val CANDIDATE_PREFETCH_TIMEOUT_MS = 5_000L

        @Volatile
        private var instance: FreedomAccessibilityService? = null

            private set

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun triggerImmediateWindowCheck() {
            val svc = instance ?: return
            svc.mainHandler.post { svc.recheckActiveWindowsNow() }
        }

        fun isApprovedYouTubeSessionActive(pkg: String): Boolean {
            val svc = instance ?: return false
            return svc.isRecentApprovedYouTubeWatch(pkg)
        }

        fun requestStopUnapprovedYouTubeAudio(pkg: String) {
            val svc = instance ?: return
            svc.mainHandler.post {
                svc.stopBackgroundYouTubePlayback(pkg, sessionId = 0L, notify = true)
            }
        }

        fun onScheduleTransitionUpdated(nextTransitionWallMs: Long) {
            val svc = instance ?: return
            svc.mainHandler.post { svc.armNextScheduleTransitionTimer(nextTransitionWallMs) }
        }

        /**
         * Pure decision helper controlling bounded unknown-URL classification:
         *  - Always classifies a newly navigated URL on first observation.
         *  - Allows ONE bounded follow-up classification if the initial pass occurred before
         *    the WebView DOM finished loading (`lastEvidenceCount < 6`) and meaningful DOM/card
         *    evidence has now arrived (`currentEvidenceCount >= 6`).
         */
        internal fun shouldEvaluateUnknownSiteClassification(
            isNewUrl: Boolean,
            lastEvidenceCount: Int,
            lastAttempts: Int,
            currentEvidenceCount: Int
        ): Boolean {
            if (isNewUrl) return true
            return lastAttempts < 2 && lastEvidenceCount < 6 && currentEvidenceCount >= 6
        }
    }
}
