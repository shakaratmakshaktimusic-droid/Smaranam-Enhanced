# Smaranam AI Integration — Non-Negotiable Product Specification

## 1. Preserve the real Smaranam application
- Keep application ID exactly `com.aistudio.aicontentguard.qvzmxr`.
- This is the original Smaranam app, not a new AI Content Guard app.
- Preserve Today, Sessions, Blocklists and Settings, devotional/scripture cards, themes, focus sessions, schedules, app/website blocking, browser inspection, YouTube Study Mode, approved-channel verification, subscription synchronization, notifications and existing persistence.
- Do not replace the original app shell, navigation, screens, database or enforcement engine with the separate AI Content Guard architecture.
- AI is additive. Port compatible AI components into Smaranam deliberately; do not drop in a second app or duplicate enforcement engine.

## 2. Model contract
The model-facing result must normalize to exactly three verdicts:
- `SAFE`
- `UNSAFE`
- `UNCERTAIN`

Keep inference, policy and enforcement separate. A model may provide confidence and diagnostics internally, but Smaranam's deterministic policy decides allow/block/recheck. Never let free-form model prose directly trigger enforcement.

## 3. Privacy and Gemini boundaries
- Local LiteRT inference is the default for image/video recognition.
- Do not upload screenshots, screen recordings, sampled frames, raw accessibility trees, notification contents or private on-screen content to Gemini or any external service.
- Do not give Gemini/model code direct access to Android AccessibilityService permissions, AccessibilityNodeInfo trees or notification-listener permissions.
- Keep the existing AccessibilityService as a separate enforcement and URL/visible-text signal layer. Only pass minimal normalized signals to deterministic policy code; never expose raw node trees to the model.
- No Firebase AI Logic or live Gemini network integration until the owner confirms the Firebase project/configuration and explicitly approves the privacy/data-flow design.
- Never put API keys, service credentials or secrets in the APK, source code, logs or Git history. Any later cloud integration must use an approved server-side boundary and a strictly minimized input contract.
- Process image/frame buffers in memory only; never persist captures. Any MediaProjection must be explicit, user-consented, visible, optional and revocable.

## 4. Detection requirements
### Visual
- Detect explicit nudity/pornography, including explicit illustrated/anime content.
- Detect kissing and romantic/intimate scenes separately from explicit nudity.
- High-confidence, unambiguous explicit content blocks immediately on the first analyzed frame.
- Borderline kissing/suggestive scenes use short consecutive-frame confirmation to reduce false positives.
- Protect genuine devotional/religious artwork and scripture imagery. Religious keywords must never bypass high-confidence explicit visual or explicit text signals.
- Ground devotional classification in Gaudiya Vaishnava principles and the intended scripture corpus: Bhagavad Gita, Srimad Bhagavatam, Chaitanya Charitamrita and Upadesamrita. Do not substitute a generic keyword-only religious classifier.
- For human anatomy/biology/medical searches, real photographs depicting human anatomy/nudity are UNSAFE; only clearly drawn or illustrated educational diagrams may be allowed. Explicit imagery is never exempt, even when educational keywords are present.
- Pre-scan thumbnails/previews before opening wherever source/platform APIs permit it. Do not claim universal pre-open coverage where Android does not expose it.
### Text and URLs
- Preserve Smaranam's existing URL/domain, browser and visible-text protections.
- Improve obfuscation and multilingual normalization without broad false positives.
- Preserve existing allowlist and verified educational/devotional exceptions where appropriate.
- A missing text signal is never proof that an image is safe.
### Temporal
- Consecutive-frame analysis is only for borderline scenes.
- A safe/neutral frame resets the borderline streak.
- Package switch, screen-off, capture revocation or stale timestamps reset/stop temporal state.
- Static-frame skipping must not suppress a changed frame or immediate explicit decision.

## 5. Performance and model lifecycle
- Prefer compact quantized models and CPU inference as the reliable baseline.
- Lazy-load heavy models, bound inference threads, reuse buffers and unload idle models.
- Run inference off the main thread.
- Do not add duplicate model copies, oversized models or unnecessary ML dependencies.
- Report readiness, latency and errors without collecting user content.
- Missing/corrupt/incompatible/failed model files must return `UNCERTAIN`, never fabricated `SAFE`.
- Keep install size and memory footprint lean; document model sizes and licenses.

## 6. Enforcement and UX
- Preserve the original Smaranam block overlay, focus-session rules and enforcement behavior.
- AI must not independently kill apps, lock the device, grant permissions or start capture.
- Route decisions through the existing Smaranam enforcement path.
- Keep settings understandable and avoid noisy popups or unnecessary animations.

## 7. Completion gates
1. Application ID is exact.
2. Original Smaranam screens/navigation remain intact.
3. Existing tests for sessions, blocklists, browser behavior, YouTube verification/sync and scripture selection pass.
4. Tests cover all three verdicts, missing/corrupt models, first-frame explicit blocking, borderline confirmation, safe-frame reset, package-switch reset and devotional-art false-positive protection.
5. No screenshot/frame/accessibility-tree upload exists.
6. No secrets/API keys are embedded.
7. Accessibility and MediaProjection boundaries are reviewed.
8. Debug APK builds and GitHub Actions passes.
9. Platform limitations are documented honestly.

## 8. Engineering instruction
Treat Gemini-generated AI Content Guard code as reference material, not a drop-in replacement. Port only compatible components. Resolve type/package mismatches deliberately, add adapters/tests, and do not delete or rewrite existing Smaranam functionality just to make AI code compile.

Do NOT transplant the separate AI Content Guard dashboard, `GuardAccessibilityService`, `ScreenCaptureMonitorService`, `StrictDecisionEngine`, `ModelFileManager`, `OnDeviceOcrEngine` or `TemporalVideoAnalyzer` verbatim. They introduce a second accessibility/capture/enforcement architecture, a four-state verdict model and device-lock behavior that do not match this product. Smaranam already has its own accessibility enforcement service, optional consent-based burst capture, bundled LiteRT models and temporal visual decision engine. Reuse only isolated utilities after checking their privacy boundary, verdict mapping, policy behavior and compatibility with the existing Smaranam engine.
