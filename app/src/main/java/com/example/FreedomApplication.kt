package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import com.example.blocker.FreedomMonitorService
import com.example.assistant.CompanionCore
import com.example.blocker.PermissionStatusChecker
import com.example.blocker.SessionAlarmScheduler
import com.example.data.local.FastBlockStateStore
import com.example.data.local.FreedomDatabase
import com.example.data.repository.FreedomRepository
import com.example.data.repository.InstalledAppsProvider
import com.example.data.sync.FilterListSyncEngine
import com.example.domain.CompactDomainIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FreedomContainer(app: Application) {
    // Shared in-process coordinator for privacy-safe signals from all Smaranam capabilities.
    val companionCore: CompanionCore = CompanionCore()
    val companionActivityClassifier: com.example.assistant.CompanionActivityClassifier =
        com.example.assistant.CompanionActivityClassifier()
    val database: FreedomDatabase = FreedomDatabase.getInstance(app)
    val fastStore: FastBlockStateStore = FastBlockStateStore(app)
    val domainIndex: CompactDomainIndex = CompactDomainIndex()
    val installedAppsProvider: InstalledAppsProvider = InstalledAppsProvider(app)
    val alarmScheduler: SessionAlarmScheduler = SessionAlarmScheduler(app)
    val permissionChecker: PermissionStatusChecker = PermissionStatusChecker(app)
    val youtubeChannelResolver: com.example.data.remote.YouTubeChannelResolver =
        com.example.data.remote.YouTubeChannelResolver()
    val filterSyncEngine: FilterListSyncEngine = FilterListSyncEngine(
        context = app,
        dao = database.freedomDao(),
        fastStore = fastStore,
        domainIndex = domainIndex
    )
    val repository: FreedomRepository = FreedomRepository(
        context = app,
        dao = database.freedomDao(),
        fastStore = fastStore,
        installedAppsProvider = installedAppsProvider,
        alarmScheduler = alarmScheduler,
        filterSyncEngine = filterSyncEngine,
        youtubeChannelResolver = youtubeChannelResolver
    )
    val visualClassifier: com.example.vision.OnDeviceVisualClassifier =
        com.example.vision.OnDeviceVisualClassifier(app)
    val visualDecisionEngine: com.example.vision.VisualContentDecisionEngine =
        com.example.vision.VisualContentDecisionEngine()
    val semanticIntentEngine: com.example.semantic.SemanticIntentEngine =
        com.example.semantic.SemanticIntentEngine()
    val visualSemanticEngine: com.example.vision.VisualSemanticEngine =
        com.example.vision.VisualSemanticEngine()
    val temporalVisualRiskTracker: com.example.vision.TemporalVisualRiskTracker =
        com.example.vision.TemporalVisualRiskTracker()
}

class FreedomApplication : Application() {

    lateinit var container: FreedomContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        FreedomMonitorService.ensureNotificationChannels(this)
        container = FreedomContainer(this)
        appScope.launch {
            container.repository.initialize()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::container.isInitialized) return
        val shouldUnloadModels = container.visualClassifier.resourceProfile.onTrimMemory(level)
        if (shouldUnloadModels) {
            com.example.diagnostics.ProtectionLatencyProfiler.recordMemoryPressureEvent()
            container.semanticIntentEngine.clearContext()
            appScope.launch {
                container.visualClassifier.releaseIdleModels(force = true)
            }
        }
    }
}
