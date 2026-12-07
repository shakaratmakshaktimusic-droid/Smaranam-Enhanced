package com.example.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.FreedomApplication
import com.example.blocker.FreedomAccessibilityService
import com.example.blocker.GuardPermissionStatus
import com.example.data.local.AllowedWebsiteEntity
import com.example.data.local.ApprovedYouTubeChannelEntity
import com.example.data.local.BlockEventEntity
import com.example.data.local.BlocklistAllowedAppEntity
import com.example.data.local.BlocklistProfileEntity
import com.example.data.local.CustomBlockedWebsiteEntity
import com.example.data.local.FocusSessionEntity
import com.example.data.local.SafeSearchProviderRuleEntity
import com.example.data.local.ScheduleEntity
import com.example.data.repository.InstalledAppInfo
import com.example.data.sync.FilterSyncUiState
import com.example.data.remote.VedabaseVerseService
import com.example.domain.ChannelLookupState
import com.example.domain.ContentProtectionConfig
import com.example.domain.DailySadhanaItem
import com.example.domain.DevotionalVerse
import com.example.domain.DndMode
import com.example.domain.FilterUpdateFrequency
import com.example.domain.KrishnaSmaranamCatalog
import com.example.domain.ScriptureFilter
import com.example.domain.StrictModePolicy
import com.example.domain.ThemeMode
import com.example.domain.VerifiedYouTubeChannel
import com.example.domain.WebsiteCategory
import com.example.domain.YouTubeClientProfile
import com.example.domain.YouTubeClientRegistry
import com.example.domain.YouTubeSubscriptionSyncEngine
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
data class FreedomUiState(
    val activeSession: FocusSessionEntity? = null,
    val blocklists: List<BlocklistProfileEntity> = emptyList(),
    val allowedAppsByBlocklist: Map<Long, List<BlocklistAllowedAppEntity>> = emptyMap(),
    val allowedPackagesByBlocklist: Map<Long, Set<String>> = emptyMap(),
    val allowedWebsites: List<AllowedWebsiteEntity> = emptyList(),
    val customBlockedWebsites: List<CustomBlockedWebsiteEntity> = emptyList(),
    val autoLearnedCount: Int = 0,
    val schedules: List<ScheduleEntity> = emptyList(),
    val recentSessions: List<FocusSessionEntity> = emptyList(),
    val recentBlockEvents: List<BlockEventEntity> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = true,
    val permissions: GuardPermissionStatus? = null,
    val filterSync: FilterSyncUiState = FilterSyncUiState(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val lockedModeDefault: Boolean = true,
    val dndEnabled: Boolean = false,
    val dndMode: DndMode = DndMode.PRIORITY_ONLY,
    val hideBlockedNotifications: Boolean = false,
    val autoDetectUnknownSites: Boolean = true,
    val filterUpdateFrequency: FilterUpdateFrequency = FilterUpdateFrequency.DAILY,
    val contentProtection: ContentProtectionConfig = ContentProtectionConfig(),
    val approvedYouTubeChannels: List<ApprovedYouTubeChannelEntity> = emptyList(),
    val detectedYouTubeClients: List<YouTubeClientProfile> = emptyList(),
    val safeSearchProviderRules: List<SafeSearchProviderRuleEntity> = emptyList()
) {
    val isSessionActive: Boolean
        get() = activeSession?.active == true

    val isStrictModeActive: Boolean
        get() = activeSession?.active == true && activeSession.strictMode

    fun allowedPackagesFor(blocklistId: Long): Set<String> =
        allowedPackagesByBlocklist[blocklistId] ?: emptySet()
}

class FreedomViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as FreedomApplication).container
    private val repository = container.repository
    private val fastStore = container.fastStore
    private val vedabaseService = VedabaseVerseService()
    val permissionChecker = container.permissionChecker
    val visualRuntimeStats: StateFlow<com.example.vision.VisualRuntimeStats> =
        container.visualClassifier.stats
    val mediaProjectionBurstActive: StateFlow<Boolean> =
        com.example.vision.MediaProjectionBurstService.isActive

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val _isLoadingApps = MutableStateFlow(true)
    private val _permissions = MutableStateFlow(permissionChecker.check())

    /**
     * Isolated 1-second countdown flow so live timer ticks ONLY recompose the
     * active-session countdown label instead of the entire UI tree.
     */
    private val _remainingMillis = MutableStateFlow(0L)
    val remainingMillis: StateFlow<Long> = _remainingMillis.asStateFlow()

    /**
     * Isolated Krishna-Smaranam daily offering & online-first Vedabase verse flows
     * so typing or refreshing a verse ONLY recomposes the quiet top cards on TodayScreen.
     */
    private val _dailyOfferingText = MutableStateFlow(fastStore.getDailyOffering())
    val dailyOfferingText: StateFlow<String> = _dailyOfferingText.asStateFlow()

    private val _selectedScripture = MutableStateFlow(
        ScriptureFilter.fromPrefix(fastStore.getSelectedScripturePrefix())
    )
    val selectedScripture: StateFlow<ScriptureFilter> = _selectedScripture.asStateFlow()

    private val _currentVerse = MutableStateFlow(resolveInitialDailyVerse(_selectedScripture.value))
    val currentVerse: StateFlow<DevotionalVerse> = _currentVerse.asStateFlow()

    private val _isFetchingVerse = MutableStateFlow(false)
    val isFetchingVerse: StateFlow<Boolean> = _isFetchingVerse.asStateFlow()

    private val _dailySadhanaItems = MutableStateFlow(
        fastStore.getDailySadhanaItems(todayDateKeyAndDayOfYear().first)
    )
    val dailySadhanaItems: StateFlow<List<DailySadhanaItem>> = _dailySadhanaItems.asStateFlow()

    private var verseOffset: Int = 0
    private var verseRequestSeq: Long = 0L
    private var verseFetchJob: Job? = null

    /**
     * Selects a scripture family explicitly and persists it across tabs and restarts.
     * Immediately renders a verified or cached passage from that exact book (never
     * falling back to Bhagavad Gita when another book is selected) and guards any
     * async Vedabase fetch with a monotonic request ID to eliminate cross-book overwrites.
     */
    fun selectScripture(prefix: String) {
        selectScripture(ScriptureFilter.fromPrefix(prefix))
    }

    fun selectScripture(filter: ScriptureFilter) {
        fastStore.setSelectedScripturePrefix(filter.prefix)
        _selectedScripture.value = filter
        verseOffset = 0
        verseFetchJob?.cancel()
        val requestId = ++verseRequestSeq

        val (todayKey, dayOfYear) = todayDateKeyAndDayOfYear()
        val target = KrishnaSmaranamCatalog.refForDay(dayOfYear, offset = 0, filter = filter)
        val exactCached = fastStore.getCachedVedabaseVerse(target.id)
        val exactOffline = KrishnaSmaranamCatalog.VERIFIED_OFFLINE_VERSES
            .firstOrNull { it.id == target.id && filter.matches(it.id) }

        val instantVerse = exactCached
            ?: exactOffline
            ?: KrishnaSmaranamCatalog.offlineFallbackFor(
                refId = target.id,
                dayOfYear = dayOfYear,
                offset = 0,
                filter = filter
            )
        _currentVerse.value = instantVerse

        if (exactCached != null) {
            _isFetchingVerse.value = false
            return
        }

        verseFetchJob = viewModelScope.launch {
            _isFetchingVerse.value = true
            try {
                val live = vedabaseService.fetchLiveVerse(target)
                if (live != null &&
                    requestId == verseRequestSeq &&
                    _selectedScripture.value == filter &&
                    filter.matches(live.id)
                ) {
                    fastStore.putCachedVedabaseVerse(live)
                    fastStore.saveDailyVerseSelection(todayKey, live.id)
                    _currentVerse.value = live
                }
            } finally {
                if (requestId == verseRequestSeq) {
                    _isFetchingVerse.value = false
                }
            }
        }
    }

    fun refreshDailySadhanaIfNewDay() {
        val (todayKey, _) = todayDateKeyAndDayOfYear()
        _dailySadhanaItems.value = fastStore.getDailySadhanaItems(todayKey)
    }

    fun toggleSadhanaItem(id: String) {
        val (todayKey, _) = todayDateKeyAndDayOfYear()
        val updated = _dailySadhanaItems.value.map { item ->
            if (item.id == id) item.copy(completed = !item.completed) else item
        }
        _dailySadhanaItems.value = updated
        fastStore.saveDailySadhanaItems(todayKey, updated)
    }

    fun addSadhanaItem(rawTitle: String) {
        val cleaned = rawTitle.replace('\n', ' ').trim().take(48)
        if (cleaned.isBlank()) return
        val (todayKey, _) = todayDateKeyAndDayOfYear()
        val current = _dailySadhanaItems.value
        if (current.size >= 8) {
            _messages.tryEmit("Keep your Daily Sadhana calm and focused (up to 8 items).")
            return
        }
        val newItem = DailySadhanaItem(
            id = "sadhana_${System.currentTimeMillis()}",
            title = cleaned,
            completed = false
        )
        val updated = current + newItem
        _dailySadhanaItems.value = updated
        fastStore.saveDailySadhanaItems(todayKey, updated)
    }

    fun removeSadhanaItem(id: String) {
        val (todayKey, _) = todayDateKeyAndDayOfYear()
        val current = _dailySadhanaItems.value
        if (current.size <= 1) {
            _messages.tryEmit("Keep at least one Daily Sadhana item.")
            return
        }
        val updated = current.filterNot { it.id == id }
        _dailySadhanaItems.value = updated
        fastStore.saveDailySadhanaItems(todayKey, updated)
    }

    private val _themeMode = MutableStateFlow(repository.getThemeMode())
    private val _lockedModeDefault = MutableStateFlow(repository.isLockedModeDefault())
    private val _dndEnabled = MutableStateFlow(repository.isDndEnabled())
    private val _dndMode = MutableStateFlow(repository.getDndMode())
    private val _hideBlockedNotifications = MutableStateFlow(repository.isHideBlockedNotificationsEnabled())
    private val _autoDetectUnknownSites = MutableStateFlow(repository.isAutoDetectUnknownSitesEnabled())
    private val _filterUpdateFrequency = MutableStateFlow(repository.getFilterUpdateFrequency())
    private val _contentProtection = MutableStateFlow(repository.getContentProtectionConfig())

    private val _channelLookupState = MutableStateFlow<ChannelLookupState>(ChannelLookupState.Idle)
    val channelLookupState: StateFlow<ChannelLookupState> = _channelLookupState.asStateFlow()

    val subscriptionSyncState: StateFlow<YouTubeSubscriptionSyncEngine.SubscriptionSyncUiState> =
        repository.subscriptionSyncState

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private data class CoreDbBundle(
        val active: FocusSessionEntity?,
        val blocklists: List<BlocklistProfileEntity>,
        val allowedAppsByBlocklist: Map<Long, List<BlocklistAllowedAppEntity>>,
        val allowedPackagesByBlocklist: Map<Long, Set<String>>,
        val allowedWebsites: List<AllowedWebsiteEntity>,
        val customBlockedWebsites: List<CustomBlockedWebsiteEntity>
    )

    private data class SecondaryBundle(
        val schedules: List<ScheduleEntity>,
        val recentSessions: List<FocusSessionEntity>,
        val events: List<BlockEventEntity>,
        val autoLearnedCount: Int,
        val filterSync: FilterSyncUiState
    )

    private data class PrefsBundle(
        val themeMode: ThemeMode,
        val lockedModeDefault: Boolean,
        val dndEnabled: Boolean,
        val dndMode: DndMode,
        val hideBlockedNotifications: Boolean,
        val autoDetectUnknownSites: Boolean,
        val filterUpdateFrequency: FilterUpdateFrequency
    )

    private val coreDbFlow = combine(
        repository.activeSessionFlow,
        repository.blocklistsFlow,
        repository.allBlocklistAllowedAppsFlow,
        repository.allowedWebsitesFlow,
        repository.customBlockedWebsitesFlow
    ) { active, blocklists, apps, allowedWebs, customBlocked ->
        val grouped = apps.groupBy { it.blocklistId }
        val pkgSets = grouped.mapValues { (_, list) -> list.map { it.packageName }.toSet() }
        CoreDbBundle(
            active = active,
            blocklists = blocklists,
            allowedAppsByBlocklist = grouped,
            allowedPackagesByBlocklist = pkgSets,
            allowedWebsites = allowedWebs,
            customBlockedWebsites = customBlocked
        )
    }

    private val secondaryFlow = combine(
        repository.schedulesFlow,
        repository.recentSessionsFlow,
        repository.recentBlockEventsFlow,
        repository.autoLearnedCountFlow,
        repository.filterSyncEngine.syncState
    ) { schedules, recent, events, learnedCount, sync ->
        SecondaryBundle(schedules, recent, events, learnedCount, sync)
    }

    private val prefsFlow = combine(
        _themeMode,
        _lockedModeDefault,
        _dndEnabled,
        _dndMode,
        _hideBlockedNotifications
    ) { theme, locked, dnd, dndMode, hideNotifs ->
        PrefsBundle(
            themeMode = theme,
            lockedModeDefault = locked,
            dndEnabled = dnd,
            dndMode = dndMode,
            hideBlockedNotifications = hideNotifs,
            autoDetectUnknownSites = _autoDetectUnknownSites.value,
            filterUpdateFrequency = _filterUpdateFrequency.value
        )
    }.combine(_autoDetectUnknownSites) { bundle, autoDetect ->
        bundle.copy(autoDetectUnknownSites = autoDetect)
    }.combine(_filterUpdateFrequency) { bundle, freq ->
        bundle.copy(filterUpdateFrequency = freq)
    }

    private data class ContentProtectionBundle(
        val config: ContentProtectionConfig,
        val approvedChannels: List<ApprovedYouTubeChannelEntity>,
        val safeSearchRules: List<SafeSearchProviderRuleEntity>
    )

    private val contentProtectionFlow = combine(
        _contentProtection,
        repository.approvedYouTubeChannelsFlow,
        repository.safeSearchProviderRulesFlow
    ) { cfg, channels, ssRules ->
        ContentProtectionBundle(cfg, channels, ssRules)
    }

    private val runtimeFlow = combine(
        _installedApps,
        _isLoadingApps,
        _permissions,
        FreedomAccessibilityService.isRunning
    ) { apps, loading, perms, isServiceRunning ->
        Triple(
            apps,
            loading,
            perms.copy(accessibilityServiceConnected = isServiceRunning)
        )
    }

    val uiState: StateFlow<FreedomUiState> = combine(
        coreDbFlow,
        secondaryFlow,
        prefsFlow,
        runtimeFlow,
        contentProtectionFlow
    ) { core, sec, prefs, runtime, cp ->
        val (apps, loading, perms) = runtime
        val detectedClients = YouTubeClientRegistry.discoverInstalledClients(
            apps.map { it.packageName to it.label }
        )
        FreedomUiState(
            activeSession = core.active,
            blocklists = core.blocklists,
            allowedAppsByBlocklist = core.allowedAppsByBlocklist,
            allowedPackagesByBlocklist = core.allowedPackagesByBlocklist,
            allowedWebsites = core.allowedWebsites,
            customBlockedWebsites = core.customBlockedWebsites,
            autoLearnedCount = sec.autoLearnedCount,
            schedules = sec.schedules,
            recentSessions = sec.recentSessions,
            recentBlockEvents = sec.events,
            installedApps = apps,
            isLoadingApps = loading,
            permissions = perms,
            filterSync = sec.filterSync,
            themeMode = prefs.themeMode,
            lockedModeDefault = prefs.lockedModeDefault,
            dndEnabled = prefs.dndEnabled,
            dndMode = prefs.dndMode,
            hideBlockedNotifications = prefs.hideBlockedNotifications,
            autoDetectUnknownSites = prefs.autoDetectUnknownSites,
            filterUpdateFrequency = prefs.filterUpdateFrequency,
            contentProtection = cp.config,
            approvedYouTubeChannels = cp.approvedChannels,
            detectedYouTubeClients = detectedClients,
            safeSearchProviderRules = cp.safeSearchRules
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FreedomUiState(
            permissions = permissionChecker.check(),
            themeMode = repository.getThemeMode(),
            contentProtection = repository.getContentProtectionConfig()
        )
    )

    init {
        refreshInstalledApps()
        refreshDailyVerseIfNeeded()
        viewModelScope.launch {
            repository.reconcileSessionState()
        }
        // Only tick countdown while a focus session is active (0 recompositions when idle!)
        viewModelScope.launch {
            while (isActive) {
                val active = uiState.value.activeSession
                if (active != null && active.active) {
                    val rem = computeRemaining(active)
                    _remainingMillis.value = rem
                    if (rem == 0L) {
                        repository.reconcileSessionState()
                    }
                    delay(1_000L)
                } else {
                    if (_remainingMillis.value != 0L) {
                        _remainingMillis.value = 0L
                    }
                    val nextTransitionWallMs = fastStore.getNextScheduleTransitionWallMs()
                    if (nextTransitionWallMs > 0L && System.currentTimeMillis() >= nextTransitionWallMs) {
                        repository.reconcileSessionState()
                    }
                    delay(1_000L)
                }
            }
        }
    }

    // --- Krishna-Smaranam Daily Offering & Online-First Vedabase.io Verses ---

    private fun todayDateKeyAndDayOfYear(): Pair<String, Int> {
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR)
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        return "$year-$dayOfYear" to dayOfYear
    }

    private fun resolveInitialDailyVerse(filter: ScriptureFilter): DevotionalVerse {
        val (todayKey, dayOfYear) = todayDateKeyAndDayOfYear()
        if (fastStore.getLastDailyVerseDayKey() == todayKey) {
            val cachedId = fastStore.getCachedDailyVerseId()
            if (filter.matches(cachedId)) {
                fastStore.getCachedVedabaseVerse(cachedId)?.let { return it }
            }
        }
        val ref = KrishnaSmaranamCatalog.refForDay(dayOfYear, offset = 0, filter = filter)
        fastStore.getCachedVedabaseVerse(ref.id)?.let { return it }
        return KrishnaSmaranamCatalog.offlineFallbackFor(
            refId = ref.id,
            dayOfYear = dayOfYear,
            offset = 0,
            filter = filter
        )
    }

    fun updateDailyOffering(text: String) {
        val singleLine = text.replace('\n', ' ').take(160)
        _dailyOfferingText.value = singleLine
        fastStore.setDailyOffering(singleLine)
    }

    /**
     * Fetches today's canonical verse from vedabase.io once per day when online,
     * strictly honoring the currently selected scripture family and preventing
     * stale async responses from overwriting a newer scripture selection.
     */
    fun refreshDailyVerseIfNeeded() {
        val filter = _selectedScripture.value
        val (todayKey, dayOfYear) = todayDateKeyAndDayOfYear()
        if (!filter.matches(_currentVerse.value.id)) {
            _currentVerse.value = resolveInitialDailyVerse(filter)
        }
        val targetRef = KrishnaSmaranamCatalog.refForDay(dayOfYear, offset = verseOffset, filter = filter)
        val alreadyFetchedToday = fastStore.getLastDailyVerseDayKey() == todayKey &&
            fastStore.getCachedDailyVerseId() == targetRef.id &&
            filter.matches(targetRef.id) &&
            fastStore.getCachedVedabaseVerse(targetRef.id) != null
        if (alreadyFetchedToday) {
            fastStore.getCachedVedabaseVerse(targetRef.id)?.let { _currentVerse.value = it }
            return
        }
        if (verseFetchJob?.isActive == true) return
        val requestId = ++verseRequestSeq

        verseFetchJob = viewModelScope.launch {
            _isFetchingVerse.value = true
            try {
                val live = vedabaseService.fetchLiveVerse(targetRef)
                if (live != null &&
                    requestId == verseRequestSeq &&
                    _selectedScripture.value == filter &&
                    filter.matches(live.id)
                ) {
                    fastStore.putCachedVedabaseVerse(live)
                    fastStore.saveDailyVerseSelection(todayKey, live.id)
                    _currentVerse.value = live
                }
            } finally {
                if (requestId == verseRequestSeq) {
                    _isFetchingVerse.value = false
                }
            }
        }
    }

    /**
     * Advances to the next verse strictly inside the selected scripture family.
     * Guarantees every tap shows a visibly new passage even offline, never leaks
     * Bhagavad Gita into other books, and upgrades via live Vedabase when online.
     */
    fun nextDevotionalVerse() {
        val filter = _selectedScripture.value
        val previousId = _currentVerse.value.id
        val (todayKey, dayOfYear) = todayDateKeyAndDayOfYear()
        val refs = KrishnaSmaranamCatalog.refsFor(filter)

        verseOffset += 1
        var nextRef = KrishnaSmaranamCatalog.refForDay(dayOfYear, offset = verseOffset, filter = filter)
        if (nextRef.id == previousId && refs.size > 1) {
            verseOffset += 1
            nextRef = KrishnaSmaranamCatalog.refForDay(dayOfYear, offset = verseOffset, filter = filter)
        }

        verseFetchJob?.cancel()
        val requestId = ++verseRequestSeq

        // 1. Instant hit from local Vedabase cache for this exact reference
        fastStore.getCachedVedabaseVerse(nextRef.id)?.let { cached ->
            if (filter.matches(cached.id)) {
                _currentVerse.value = cached
                _isFetchingVerse.value = false
                return
            }
        }

        // 2. Scope the instant offline pool to the target reference's exact scripture book
        //    so selecting "All" rotates cleanly across Gita, Bhagavatam, Chaitanya C.,
        //    and Upadesamrita even before live Vedabase responses arrive or while offline.
        val effectiveBookFilter = if (filter == ScriptureFilter.ALL) {
            ScriptureFilter.forVerseId(nextRef.id) ?: filter
        } else {
            filter
        }
        val selectedOfflinePool = buildList {
            val seen = HashSet<String>()
            for (v in fastStore.getAllCachedVedabaseVerses()) {
                if (effectiveBookFilter.matches(v.id) && seen.add(v.id)) add(v)
            }
            for (v in KrishnaSmaranamCatalog.offlineVersesFor(effectiveBookFilter)) {
                if (seen.add(v.id)) add(v)
            }
        }

        val exactOffline = selectedOfflinePool.firstOrNull { it.id == nextRef.id }
        val nonRepeatingFallback = if (exactOffline != null) {
            exactOffline
        } else {
            val candidates = if (selectedOfflinePool.size > 1) {
                selectedOfflinePool.filterNot { it.id == previousId }
            } else {
                selectedOfflinePool
            }
            candidates.getOrNull(
                Math.floorMod(dayOfYear + verseOffset, candidates.size.coerceAtLeast(1))
            ) ?: KrishnaSmaranamCatalog.offlineFallbackFor(
                refId = nextRef.id,
                dayOfYear = dayOfYear,
                offset = verseOffset,
                filter = effectiveBookFilter
            )
        }
        _currentVerse.value = nonRepeatingFallback

        // 3. Best-effort guarded live upgrade from vedabase.io (non-blocking, silent fallback)
        verseFetchJob = viewModelScope.launch {
            _isFetchingVerse.value = true
            try {
                val live = vedabaseService.fetchLiveVerse(nextRef)
                if (live != null &&
                    requestId == verseRequestSeq &&
                    _selectedScripture.value == filter &&
                    filter.matches(live.id)
                ) {
                    fastStore.putCachedVedabaseVerse(live)
                    fastStore.saveDailyVerseSelection(todayKey, live.id)
                    _currentVerse.value = live
                }
            } finally {
                if (requestId == verseRequestSeq) {
                    _isFetchingVerse.value = false
                }
            }
        }
    }

    private fun computeRemaining(active: FocusSessionEntity): Long {
        val wallRem = (active.endWallMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val monoRem = if (active.endElapsedRealtimeMs > 0L) {
            (active.endElapsedRealtimeMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        } else {
            0L
        }
        return maxOf(wallRem, monoRem)
    }

    fun refreshPermissions() {
        _permissions.value = permissionChecker.check()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _isLoadingApps.value = true
            _installedApps.value = repository.loadLaunchableApps()
            _isLoadingApps.value = false
        }
    }

    // --- Sessions (Now, Later, Recurring) ---
    fun startSessionNow(
        label: String,
        blocklistId: Long,
        durationMinutes: Int,
        strictMode: Boolean
    ) {
        viewModelScope.launch {
            val perms = permissionChecker.check()
            _permissions.value = perms
            repository.startImmediateSession(label, blocklistId, durationMinutes, strictMode)
            _remainingMillis.value = durationMinutes * 60_000L
            if (!perms.isCoreBlockingReady) {
                _messages.tryEmit("Session started — enable Accessibility in Settings for real-time blocking.")
            } else {
                _messages.tryEmit(if (strictMode) "Locked session started." else "Focus session started.")
            }
        }
    }

    fun scheduleSessionLater(
        name: String,
        blocklistId: Long,
        startWallMs: Long,
        endWallMs: Long,
        strictMode: Boolean
    ) {
        viewModelScope.launch {
            when (val res = repository.scheduleLaterSession(name, blocklistId, startWallMs, endWallMs, strictMode)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Scheduled session saved.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun saveRecurringSchedule(schedule: ScheduleEntity) {
        viewModelScope.launch {
            when (val res = repository.saveRecurringSchedule(schedule)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Recurring schedule saved.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun toggleSchedule(schedule: ScheduleEntity, enabled: Boolean) {
        viewModelScope.launch {
            when (val res = repository.toggleScheduleEnabled(schedule, enabled)) {
                StrictModePolicy.GuardResult.Permitted -> Unit
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun deleteSchedule(schedule: ScheduleEntity) {
        viewModelScope.launch {
            when (val res = repository.deleteSchedule(schedule)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Schedule removed.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun stopActiveSession() {
        viewModelScope.launch {
            when (val res = repository.stopActiveSession()) {
                StrictModePolicy.GuardResult.Permitted -> {
                    _remainingMillis.value = 0L
                    _messages.tryEmit("Session ended.")
                }
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun extendActiveSession(extraMinutes: Int) {
        viewModelScope.launch {
            repository.extendActiveSession(extraMinutes)
            _remainingMillis.value = (_remainingMillis.value + extraMinutes * 60_000L)
            _messages.tryEmit("Extended by $extraMinutes min.")
        }
    }

    // --- Reusable Blocklist Profiles ---
    fun saveBlocklistProfile(
        id: Long,
        name: String,
        fullInternetBrowsingBlock: Boolean,
        blockedWebCategories: Set<WebsiteCategory>,
        allowedApps: Map<String, String>,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            when (
                val res = repository.createOrUpdateBlocklist(
                    id = id,
                    name = name,
                    fullInternetBrowsingBlock = fullInternetBrowsingBlock,
                    blockedWebCategories = blockedWebCategories,
                    allowedApps = allowedApps
                )
            ) {
                StrictModePolicy.GuardResult.Permitted -> {
                    _messages.tryEmit("Blocklist saved.")
                    onSuccess()
                }
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun deleteBlocklistProfile(profileId: Long) {
        viewModelScope.launch {
            when (val res = repository.deleteBlocklist(profileId)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Blocklist deleted.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    // --- Website Allowlist (URL Exceptions) & Custom Blocked Sites ---
    fun addAllowedWebsite(rawUrl: String) {
        viewModelScope.launch {
            when (val res = repository.addAllowedWebsite(rawUrl)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Website added to Allowlist.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun removeAllowedWebsite(pattern: String) {
        viewModelScope.launch {
            repository.removeAllowedWebsite(pattern)
            _messages.tryEmit("Removed from Allowed Websites.")
        }
    }

    fun addCustomBlockedWebsite(rawDomain: String) {
        viewModelScope.launch {
            when (val res = repository.addCustomBlockedWebsite(rawDomain)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Custom website blocked.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun removeCustomBlockedWebsite(domain: String) {
        viewModelScope.launch {
            when (val res = repository.removeCustomBlockedWebsite(domain)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Removed custom site.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    // --- Filter Sync & Settings ---
    fun updateFilterListsNow() {
        viewModelScope.launch {
            val result = repository.filterSyncEngine.syncAllFeeds(forceDownload = true)
            result.onSuccess {
                _messages.tryEmit("Website filter lists updated.")
            }.onFailure {
                _messages.tryEmit("Could not reach filter feeds — offline protection stays active.")
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        repository.setThemeMode(mode)
        _themeMode.value = mode
    }

    fun setLockedModeDefault(enabled: Boolean) {
        when (val res = repository.setLockedModeDefault(enabled)) {
            StrictModePolicy.GuardResult.Permitted -> _lockedModeDefault.value = enabled
            is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
        }
    }

    fun setDndEnabled(enabled: Boolean) {
        repository.setDndEnabled(enabled)
        _dndEnabled.value = enabled
    }

    fun setDndMode(mode: DndMode) {
        repository.setDndMode(mode)
        _dndMode.value = mode
    }

    fun setHideBlockedNotifications(enabled: Boolean) {
        repository.setHideBlockedNotificationsEnabled(enabled)
        _hideBlockedNotifications.value = enabled
    }

    fun setAutoDetectUnknownSites(enabled: Boolean) {
        when (val res = repository.setAutoDetectUnknownSitesEnabled(enabled)) {
            StrictModePolicy.GuardResult.Permitted -> _autoDetectUnknownSites.value = enabled
            is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
        }
    }

    fun setFilterUpdateFrequency(freq: FilterUpdateFrequency) {
        repository.setFilterUpdateFrequency(freq)
        _filterUpdateFrequency.value = freq
    }

    // -------------------------------------------------------------------------
    // Advanced Content Protection: YouTube Study Mode, Universal SafeSearch,
    // In-App Adult-Content Filtering
    // -------------------------------------------------------------------------

    private fun applyContentProtectionUpdate(
        transform: (ContentProtectionConfig) -> ContentProtectionConfig
    ) {
        when (val res = repository.updateContentProtectionConfig(transform)) {
            StrictModePolicy.GuardResult.Permitted -> {
                _contentProtection.value = repository.getContentProtectionConfig()
                FreedomAccessibilityService.triggerImmediateWindowCheck()
            }
            is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
        }
    }

    fun setYouTubeStudyModeEnabled(enabled: Boolean) {
        applyContentProtectionUpdate { it.copy(youtubeStudyModeEnabled = enabled) }
    }

    fun setYouTubeAllowShorts(enabled: Boolean) {
        applyContentProtectionUpdate { it.copy(youtubeAllowShortsFromApproved = enabled) }
    }

    fun setYouTubeAllowLive(enabled: Boolean) {
        applyContentProtectionUpdate { it.copy(youtubeAllowLiveFromApproved = enabled) }
    }

    fun setYouTubeAutoSyncSubscriptions(enabled: Boolean) {
        applyContentProtectionUpdate { it.copy(youtubeAutoSyncSubscriptionsEnabled = enabled) }
    }

    fun setStrictRomanticKissingEnabled(enabled: Boolean) {
        applyContentProtectionUpdate { it.copy(strictRomanticKissingEnabled = enabled) }
    }

    fun startGuidedSubscriptionScan() {
        val perms = permissionChecker.check()
        _permissions.value = perms
        if (!perms.isCoreBlockingReady) {
            _messages.tryEmit("Enable Accessibility in Settings first to scan subscriptions from YouTube.")
            return
        }
        when (val res = repository.startGuidedSubscriptionScan()) {
            StrictModePolicy.GuardResult.Permitted ->
                _messages.tryEmit("Subscription scan ready — open YouTube → Subscriptions → All and scroll slowly.")
            is StrictModePolicy.GuardResult.Denied ->
                _messages.tryEmit(res.reason)
        }
    }

    fun stopGuidedSubscriptionScan() {
        repository.stopGuidedSubscriptionScan()
        _messages.tryEmit("Subscription scan finished.")
    }

    fun importSubscriptionsCsvFromUri(uri: Uri) {
        viewModelScope.launch {
            val csvText = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    resolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        val maxBytes = 2 * 1024 * 1024 // 2 MB cap
                        while (total < maxBytes) {
                            val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            total += read
                        }
                        out.toString(StandardCharsets.UTF_8.name())
                    }
                }.getOrNull()
            }
            if (csvText.isNullOrBlank()) {
                _messages.tryEmit("Could not read that CSV file. Select subscriptions.csv from Google Takeout.")
                return@launch
            }
            val (_, summary) = repository.importSubscriptionsFromTakeoutCsv(csvText)
            _messages.tryEmit(summary)
        }
    }

    fun saveYouTubeDataApiKey(apiKey: String) {
        applyContentProtectionUpdate { it.copy(youtubeDataApiKey = apiKey.trim()) }
        _messages.tryEmit(
            if (apiKey.isBlank()) "YouTube Data API v3 fallback key cleared."
            else "YouTube Data API v3 fallback key saved locally."
        )
    }

    fun lookupYouTubeChannel(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            _channelLookupState.value = ChannelLookupState.Error(
                reason = "Enter a YouTube channel URL, video URL, @handle, or channel name.",
                suggestedFallback = "Example: https://www.youtube.com/@3blue1brown or Khan Academy"
            )
            return
        }
        viewModelScope.launch {
            _channelLookupState.value = ChannelLookupState.Loading("Verifying channel identity with YouTube…")
            _channelLookupState.value = repository.lookupYouTubeChannel(trimmed)
        }
    }

    fun verifyManualYouTubeChannelId(rawChannelId: String) {
        viewModelScope.launch {
            _channelLookupState.value = ChannelLookupState.Loading("Verifying permanent UC... Channel ID…")
            _channelLookupState.value = repository.verifyManualYouTubeChannelId(rawChannelId)
        }
    }

    fun selectSearchCandidateForConfirmation(channel: VerifiedYouTubeChannel) {
        _channelLookupState.value = ChannelLookupState.VerifiedCandidate(channel)
    }

    fun confirmApproveYouTubeChannel(channel: VerifiedYouTubeChannel) {
        viewModelScope.launch {
            when (val res = repository.approveVerifiedYouTubeChannel(channel)) {
                StrictModePolicy.GuardResult.Permitted -> {
                    _channelLookupState.value = ChannelLookupState.Idle
                    _messages.tryEmit("Approved \"${channel.title}\" for Study Mode.")
                }
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun removeApprovedYouTubeChannel(channelId: String) {
        viewModelScope.launch {
            when (val res = repository.removeApprovedYouTubeChannel(channelId)) {
                StrictModePolicy.GuardResult.Permitted -> _messages.tryEmit("Channel removed from Study Mode.")
                is StrictModePolicy.GuardResult.Denied -> _messages.tryEmit(res.reason)
            }
        }
    }

    fun resetChannelLookup() {
        _channelLookupState.value = ChannelLookupState.Idle
    }

    fun refreshSafeSearchRulesNow() {
        viewModelScope.launch {
            val added = repository.refreshSafeSearchProviderRules()
            _messages.tryEmit(
                if (added > 0) "SafeSearch provider database updated (+$added providers)."
                else "SafeSearch provider rules are up to date (${uiState.value.safeSearchProviderRules.size} providers)."
            )
        }
    }
}
