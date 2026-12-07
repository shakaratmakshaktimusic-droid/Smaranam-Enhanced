# Application Audit — Krishna Smaranam

**Application ID:** `com.aistudio.aicontentguard.qvzmxr` (verified unchanged)  
**Namespace:** `com.example` (verified unchanged)  
**App Name:** `Smaranam` (synced across `strings.xml` and `metadata.json`)

---

## 1. Feature Inventory & Implementation Status

| Feature Area | Key Files | Status | Notes |
| :--- | :--- | :--- | :--- |
| Devotional Home & Scripture Cards (4 Books, 108 Refs, Vedabase + Offline Fallback, Full Reader) | `TodayScreen.kt`, `FreedomViewModel.kt`, `KrishnaSmaranamCatalog.kt`, `VedabaseVerseService.kt` | Implemented & Unit-Tested | All 4 books (`BG`, `SB`, `CC`, `NOI`) rotate cleanly; `verseRequestSeq` prevents stale async overwrites; 9 unit tests pass |
| Daily Sadhana Checklist & New-Day Auto-Reset | `TodayScreen.kt`, `FastBlockStateStore.kt` | Implemented | Preserves custom titles across days while resetting completion checkmarks |
| Focus Sessions, Quick Presets, Schedules & Strict/Locked Mode | `SessionsScreen.kt`, `ScheduleCalculator.kt`, `StrictModePolicy.kt`, `SettingsWaitStateMachine.kt` | Fixed & Unit-Tested | Fixed `FlowRow` `NoSuchMethodError` crash via Compose BOM `2025.09.00` alignment; 18 engine unit tests pass |
| App & Website Blocklists + Category Filter Sync | `BlocklistsScreen.kt`, `CompactDomainIndex.kt`, `FilterListSyncEngine.kt`, `DomainBlockMatcher.kt` | Fixed & Unit-Tested | Fixed multi-feed partial failure hash wipe, empty HTTP 200 overwrite, and offline `lastSyncedMs` overwrite |
| Browser URL/DOM Protection, SafeSearch, Mature Media & Piracy Detection | `BrowserUrlExtractor.kt`, `SafeSearchEngine.kt`, `InAppAdultFilterEngine.kt`, `UnknownSiteClassifier.kt`, `MatureMediaCatalog.kt` | Implemented & Unit-Tested | Verified via `ContentProtectionUnitTest` (25 tests pass) |
| YouTube Study Mode, Live, Shorts, Miniplayer, PiP & Subscription Sync | `YouTubeStudyEngine.kt`, `YouTubeAccessibilityInspector.kt`, `YouTubeChannelVerificationTracker.kt`, `YouTubeSubscriptionSyncEngine.kt`, `YouTubeChannelResolver.kt`, `FreedomAccessibilityService.kt` | Fixed & Unit-Tested | Fixed `PURE_COUNT_OR_TIME_REGEX`, approved `MINI_PLAYER` continuation, Live opt-out miniplayer guard, noisy subscription row filtering, and handle->title fallback |
| On-Device Visual Protection (LiteRT 3-Stage Pipeline) | `vision/*`, `assets/ml/*`, `FreedomAccessibilityService.kt`, `FreedomApplication.kt`, `SettingsScreen.kt` | Hardened & Unit-Tested | Added `AiVerdict` 3-verdict contract, `TFL3` header validation, `onTrimMemory` unload, honest degraded UI status; 17 unit tests pass |
| Permissions, Notifications, DND & Theme (Light/Dark/System) | `SettingsScreen.kt`, `PermissionStatusChecker.kt`, `FreedomMonitorService.kt`, `FreedomNotificationListenerService.kt`, `Theme.kt` | Implemented | Requires physical Android device to verify runtime OS permission handoffs |
| Backup & Sensitive State Privacy | `backup_rules.xml`, `data_extraction_rules.xml` | Fixed | Explicitly excludes `freedom_fast_state.xml` from cloud backup and device transfer |

---

## 2. Critical Defects & Root Causes Fixed

1. **Runtime Crash — `NoSuchMethodError: FlowLayoutKt.FlowRow(...)` (`SessionsScreen.kt:439, 619`)**:
   - *Cause*: `composeBom = "2024.09.00"` compiled against `foundation-layout:1.7.0` while `debugRuntimeClasspath` resolved `1.9.0` transitively and lacked `platform(libs.androidx.compose.bom)` on `debugImplementation`/`testImplementation`.
   - *Fix*: Upgraded `composeBom = "2025.09.00"` in `gradle/libs.versions.toml` and added `platform(libs.androidx.compose.bom)` to `debugImplementation` and `testImplementation` in `app/build.gradle.kts`. Verified via `gradle :app:dependencyInsight` that compile and runtime classpaths both resolve identical `foundation-layout-android:1.9.1`.
2. **Build Error — KSP `NullPointerException: ApplicationManager.getApplication() is null` (`:app:kspDebugUnitTestKotlin`)**:
   - *Cause*: KSP `2.3.5` shutdown race under Kotlin `2.4.21`.
   - *Fix*: Upgraded `googleDevtoolsKsp = "2.3.14"` in `gradle/libs.versions.toml`. Both `:app:kspDebugKotlin` and `:app:kspDebugUnitTestKotlin` now succeed cleanly.
3. **YouTube Study Mode Regressions (3 Failing Unit Tests)**:
   - *Cause*: `PURE_COUNT_OR_TIME_REGEX` failed on compact counts followed by metric nouns (e.g. `"450K subscribers"`), and `ScreenMode.MINI_PLAYER` unconditionally blocked even already-approved minimized Watch/Live sessions.
   - *Fix*: Updated `PURE_COUNT_OR_TIME_REGEX` and routed `MINI_PLAYER` through `evaluateAttributionForPlayer(..., allowFallbackToRecentApprovedWatch = lastApprovedWatchActive, failClosedOnEmptyUnknown = true, cutAction = CLOSE_MINIPLAYER_ONLY)`. Also added Live opt-out check in `FreedomAccessibilityService.sameApprovedSession`.
4. **Filter List Sync Data-Loss Bug (`FilterListSyncEngine.kt`)**:
   - *Cause*: Empty HTTP 200 responses overwrote valid cached `.bin` files; forced sync wiped sibling-feed hashes in multi-feed categories (`ADULT`, `GAMBLING`, `SOCIAL`) when one feed failed or returned `304`; total offline failure still overwrote `lastFilterSyncMs`.
   - *Fix*: Rejected empty parsed feeds as `Error`, preserved existing category hashes whenever `!forceDownload || categoryHadFailure || categoryHadNotModified`, and updated `lastFilterSyncMs` only when at least one feed succeeded or confirmed `304`.
5. **YouTube Subscription Sync Noise & Fallback (`YouTubeSubscriptionSyncEngine.kt`, `FreedomRepository.kt`)**:
   - *Cause*: Space-separated subscriber counts and `"Unsubscribe from <Channel>."` strings were mishandled, video-card metadata could leak into candidate titles, and failed handle lookup did not fall back to exact title resolution.
   - *Fix*: Hardened `cleanCandidateTitle` to strip space-separated counts and reject video-card noise (`views`, `watching now`, `ago`, durations), and added handle -> exact title fallback in `FreedomRepository.resolveSubscriptionCandidate`.
6. **Cloud Backup Exposure (`backup_rules.xml`, `data_extraction_rules.xml`)**:
   - *Cause*: Empty sample backup rules allowed `freedom_fast_state.xml` (containing local lock state and optional user YouTube Data API key) to be included in Android Auto Backup.
   - *Fix*: Added explicit `<exclude domain="sharedpref" path="freedom_fast_state.xml"/>` to both XML files.

---

## 3. Build & Test Verification Summary

- **`compile_applet` (Full Debug APK Build)**: **PASSED**
- **Pure JVM Unit Tests (`gradle :app:testDebugUnitTest --tests "com.example.*UnitTest"`)**: **70 / 70 PASSED** (0 failures, 0 errors, 0 skipped):
  - `ContentProtectionUnitTest`: 25 passed
  - `FreedomEngineUnitTest`: 18 passed
  - `VisualProtectionUnitTest`: 17 passed
  - `KrishnaSmaranamUnitTest`: 9 passed
  - `ExampleUnitTest`: 1 passed
- **Robolectric Suite (`ExampleRobolectricTest`)**: **BLOCKED BY ENVIRONMENT** — `@Config(sdk = [36])` failed in `MavenArtifactFetcher` due to Maven Central HTTP 429 rate-limiting downloading Robolectric's SDK 36 runtime jar in the cloud container (not a code regression).
- **Physical Device / Emulator Verification**: Not possible in this headless cloud environment (no ADB/emulator). Live AccessibilityService traversal, YouTube/Morphe YT UI gestures, MediaProjection capture, LiteRT on-device latency, and OEM battery/permission behavior require testing on a physical Android device.
- **Git Repository Status**: This workspace container has no `.git` metadata (`git` commands fail with `not a git repository`). Push verified changes to `main` via AI Studio's GitHub export/sync flow.
