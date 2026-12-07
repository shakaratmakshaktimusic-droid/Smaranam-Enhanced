# AI Integration Audit — Krishna Smaranam

**Application ID:** `com.aistudio.aicontentguard.qvzmxr`  
**Audit Scope:** Full on-device visual protection pipeline (`app/src/main/java/com/example/vision/`, `app/src/main/assets/ml/`, `FreedomAccessibilityService.kt`, `FreedomApplication.kt`, `SettingsScreen.kt`)

---

## 1. Pipeline Inventory & Verification Status

| Component | Path | Status | Verification |
| :--- | :--- | :--- | :--- |
| Bundled LiteRT Models (`nsfw_explicit_int8.tflite`, `blaze_face_short_range.tflite`, `scene_context_int8.tflite`, `LICENSES.txt`) | `app/src/main/assets/ml/` | Implemented & Integrity-Checked | Verified via `VisualProtectionUnitTest` (`TFL3` header & <15 MB size budget) |
| Multi-Stage Classifier (`OnDeviceVisualClassifier`) | `vision/OnDeviceVisualClassifier.kt` | Hardened | FlatBuffer `TFL3` validation, dedicated `SmaranamVisionML` thread, reusable buffers, degraded-model reporting; live on-device inference requires physical device |
| 3-Verdict Policy Engine (`VisualContentDecisionEngine`) | `vision/VisualContentDecisionEngine.kt` | Hardened & Verified | Unit-tested across 17 tests (Frame-1 explicit, 2–3 frame burst kissing/suggestive, religious exception + anti-loophole, `SAFE`/`UNSAFE`/`UNCERTAIN` contract) |
| Adaptive Scheduler & dHash (`AdaptiveVisualScheduler`) | `vision/AdaptiveVisualScheduler.kt` | Verified | Unit-tested for dHash static skip, `FLAG_SECURE` blank frame detection, screen-off pause, burst intervals |
| Face & Kissing Geometry (`BlazeFaceDecoder`) | `vision/BlazeFaceDecoder.kt` | Verified | Unit-tested 896-anchor layout, lip-contact kissing detection, ordinary side-by-side non-false-positive |
| Optional MediaProjection Burst (`MediaProjectionBurstService`) | `vision/MediaProjectionBurstService.kt` | Implemented (Not Device-Tested) | Foreground service type `mediaProjection`, low-res <=360px `ImageReader`, explicit user consent & Stop action |
| Blocker Hook (`FreedomAccessibilityService`) | `blocker/FreedomAccessibilityService.kt` | Hardened (Not Device-Tested) | Routes every frame result through `evaluateAnalysisResult(...)` -> existing YouTube/app/browser cut actions |
| Memory-Pressure Unload (`FreedomApplication`) | `FreedomApplication.kt` | Hardened | Releases idle LiteRT models on `onTrimMemory(...)` (`TRIM_MEMORY_BACKGROUND`, `RUNNING_LOW`, `RUNNING_CRITICAL`) |
| UI Status Reporting (`SettingsScreen`) | `ui/screens/SettingsScreen.kt` | Hardened | Displays honest error/amber warning badge when `initError` or `degradedReason` is set |

---

## 2. Issues Found & Fixed During Audit

1. **Missing Normalized 3-Verdict Contract (`AiVerdict`)**:
   - *Before*: `FreedomAccessibilityService.processCapturedVisualFrame` returned early on `Unavailable` and `SkippedSecureOrBlank` without recording an explicit `UNCERTAIN` verdict or evaluating fail-protective text fallback.
   - *After*: Added `AiVerdict { SAFE, UNSAFE, UNCERTAIN }` and `VisualPolicyEvaluation` in `VisualProtectionModels.kt`, implemented `VisualContentDecisionEngine.evaluateAnalysisResult(...)`, and routed `FreedomAccessibilityService` through it. Missing/corrupt models and `FLAG_SECURE`/blank frames now explicitly record `AiVerdict.UNCERTAIN` (never fabricated `SAFE`) and still enforce immediate `UNSAFE` blocking when explicit adult text cues are present.
2. **Missing TFLite FlatBuffer Integrity Check**:
   - *Before*: `OnDeviceVisualClassifier.stageModelAsset` checked only `file.length() > 0L`, allowing truncated or corrupt staged files to hit native `CompiledModel.create(...)`.
   - *After*: Added `verifyTfliteFlatBufferHeader(file)` verifying `length >= 16` and `"TFL3"` magic bytes at offset `4..7`, automatically purging invalid staged copies and safely returning `Unavailable` -> `UNCERTAIN` without crashing.
3. **Silent Optional-Model Load Degradation**:
   - *Before*: Failures loading `blaze_face_short_range.tflite` or `scene_context_int8.tflite` logged a warning while `SettingsScreen` unconditionally displayed a green active shield.
   - *After*: `VisualRuntimeStats` now tracks `degradedReason`, `uncertainFrames`, and `lastVerdict`; `SettingsScreen` renders an amber/error warning state with honest fallback copy whenever any model is degraded or unavailable.
4. **No Memory-Pressure Model Unload Hook**:
   - *Before*: Models waited for the 90-second idle timer or screen-off broadcast to unload.
   - *After*: Added `FreedomApplication.onTrimMemory(level)` to immediately invoke `visualClassifier.releaseIdleModels(force = true)` under OS memory pressure.

---

## 3. Privacy & Security Verification
- **Zero Cloud AI Calls**: Confirmed no Gemini/Firebase/remote image upload calls exist in `vision/` or `blocker/`.
- **Zero Disk Frame Writes**: Confirmed `Bitmap` frames are processed strictly in RAM and recycled in `finally` blocks in both `FreedomAccessibilityService` and `MediaProjectionBurstService`.
- **Zero Private Logging**: Confirmed via codebase grep that `Log.*` statements never log URLs, search queries, page text, or screen contents.

---

## 4. Known Limitations Requiring Physical Device Verification
- Real-device LiteRT native `.so` latency, thermal behavior, and false-positive/false-negative calibration across Android 11–16 devices cannot be measured in this headless cloud container (no emulator/ADB).
- `AccessibilityService.takeScreenshot()` OEM throttling and `MediaProjectionBurstService` user consent/resize flows require physical Android device testing.
- DRM-protected video surfaces (`FLAG_SECURE` / Widevine) return blank black frames by Android platform security design; Smaranam classifies these as `AiVerdict.UNCERTAIN` and relies on deterministic URL, domain, SafeSearch, YouTube Study Mode, and accessibility-text protection.
