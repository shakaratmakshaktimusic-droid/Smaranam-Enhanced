# AI Integration Requirements — Krishna Smaranam

This document defines the mandatory technical, privacy, and architectural requirements for on-device visual AI protection inside **Krishna Smaranam** (`applicationId = "com.aistudio.aicontentguard.qvzmxr"`).

## 1. Architectural Integration
- Visual AI MUST run strictly as a sub-layer inside the existing Smaranam protection engine (`FreedomAccessibilityService`, `FreedomContainer`, `Blocking Settings`).
- Do **NOT** create a separate AI Content Guard app, secondary blocking engine, VPN blocker, or artificial "Krishna Mode".
- All enforcement actions (in-app YouTube video cut, browser/app eviction, transient audio focus pause, notification alert, and privacy-preserving block event recording) MUST flow through the existing Smaranam blocker.

## 2. Privacy & Offline Execution
- **100% On-Device Inference**: All visual models MUST execute locally via LiteRT (`com.google.ai.edge.litert:litert`) on a dedicated background ML thread (`SmaranamVisionML`).
- **Zero Cloud Uploads**: Screenshots, bitmaps, video frames, accessibility trees, URLs, and search queries MUST NEVER be uploaded to Gemini, Firebase, or any remote API.
- **Zero Disk Persistence of Frames**: Captured bitmaps MUST live strictly in volatile RAM and be recycled immediately in `finally` blocks after inference.
- **Zero Private Content Logging**: Logs MUST NEVER contain URLs, search queries, page text, or frame contents.

## 3. Normalized 3-Verdict Policy Contract
Inference results MUST be translated through an explicit, deterministic 3-verdict policy layer (`VisualContentDecisionEngine.evaluateAnalysisResult`):
- **`AiVerdict.SAFE`**: Frame evaluated cleanly with no violation (including protected religious/devotional art/architecture when no hard-explicit pornography or explicit text cues are present).
- **`AiVerdict.UNSAFE`**: Confirmed visual or fail-protective explicit-text violation triggering immediate enforcement by `FreedomAccessibilityService`.
- **`AiVerdict.UNCERTAIN`**: Missing/corrupt model, runtime inference error, `FLAG_SECURE`/blank DRM frame, or borderline frame awaiting burst confirmation.
  - Failures and `FLAG_SECURE`/blank frames MUST ALWAYS yield `AiVerdict.UNCERTAIN` — NEVER a fabricated `AiVerdict.SAFE`.
  - When visual inference is `UNCERTAIN`, deterministic URL, domain-hash, SafeSearch, YouTube Study Mode, and explicit-text guards MUST remain active and block immediately if explicit text cues appear.

## 4. Detection Capabilities & Anti-Loophole Rules
- **Stage 1 (`nsfw_explicit_int8.tflite`)**: Zero-delay Frame-1 immediate block for high-confidence explicit nudity/pornography, including optional 2x2 quadrant thumbnail scans in Google App and browsers.
- **Stage 2 (`blaze_face_short_range.tflite` + `BlazeFaceDecoder`)**: Lip-kissing and close romantic face proximity geometry with 2–3 frame burst confirmation when strict romantic/kissing guard is enabled.
- **Stage 3 (`scene_context_int8.tflite`)**: Religious/devotional art & architecture protection, suggestive apparel/bedroom cues, and sexualized anime/cartoon domain detection.
- **Strict Religious Exception Only**: Protects legitimate temples, deities, churches, mosques, scriptures, and devotional artwork against skin-tone false positives, while NEVER exempting hard explicit pornography (`>= 0.93`), explicit adult text cues, or non-religious medical/anatomy nudity.

## 5. Performance, Integrity & Lifecycle
- Validate `.tflite` FlatBuffer `"TFL3"` magic headers before calling `CompiledModel.create(...)`; reject and delete corrupt/truncated staged copies safely without crashing.
- Skip static frames via sub-millisecond 64-bit perceptual dHash and pause all capture when screen is off (`isInteractive == false`).
- Unload idle LiteRT models cleanly via idle timer (`AdaptiveVisualScheduler.IDLE_UNLOAD_MS`) and `Application.onTrimMemory(...)` under OS memory pressure.
- Surface degraded or unavailable model states honestly in Settings UI (`VisualRuntimeStats.initError` / `degradedReason`).
