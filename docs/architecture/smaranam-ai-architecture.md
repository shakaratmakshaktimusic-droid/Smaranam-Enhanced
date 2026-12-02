# Smaranam Enhanced — AI Architecture Decision

**Status:** Accepted direction; implementation staged  
**Date:** 2026-12-02  
**Scope:** Smaranam-Enhanced only. The original Smaranam repository remains independent and is not modified by this decision.

## Accepted decisions

1. **Reasoning provider:** Google Gemini first.
2. **Managed infrastructure:** Use Firebase AI Logic as the initial Android-to-Gemini integration. Do not operate a GPU server or self-host a foundation model for the first release.
3. **Offline strategy:** Hybrid. Core app features, local tools, cached/curated scripture content, and structured user data remain available locally. Cloud reasoning is used only when connectivity is available and the task benefits from it.
4. **Replaceability:** Keep the agent core independent of Gemini. Provider-specific SDK code belongs behind an app-owned model-provider interface.
5. **Scope control:** Stabilise and polish the core app before shipping a user-facing AI companion. The existing agent foundation can be hardened in parallel, but do not add a large model, always-on inference, vision runtime, or unnecessary background service.

## Target architecture

```text
Android / Jetpack Compose UI
          |
          v
Conversation + Assistant ViewModel
          |
          v
Agent Orchestrator (app-owned, deterministic)
   |          |             |
   |          |             +--> Permission / approval policy
   |          +----------------> Narrow app tools
   |                              - local reminders
   |                              - focus sessions
   |                              - scripture retrieval
   |                              - selected app context
   |
   +--> AgentModelProvider interface
             |
             +--> Gemini provider adapter
                       |
                       v
                Firebase AI Logic
                       |
                       v
                 Gemini service

Local data:
- Room / local storage for app-owned structured data
- Curated, versioned scripture index and downloaded text
- Explicit, minimal user memory with review/delete controls
- No automatic upload of the complete conversation history
```

Firebase AI Logic is the preferred first integration because it provides Android client SDKs and a managed proxy path to Gemini. App Check should be configured and enforced for production. No Gemini API key or service credential is to be embedded in the APK or committed to source control.

## Runtime boundaries

### Model responsibilities
- Understand the user's natural-language request.
- Draft a bounded plan or response.
- Suggest calls to registered tools using a strict structured schema.
- Explain uncertainty and identify when source evidence is insufficient.

### App responsibilities
- Own the tool registry and actual tool implementations.
- Validate model output and reject unknown tools, malformed arguments, duplicate action IDs, and oversized plans.
- Enforce permissions and per-action approval in Kotlin before any side effect.
- Keep sensitive data local unless the user has a clear reason to send it.
- Limit model context, output tokens, request frequency, and tool-call count.
- Respect coroutine cancellation and network timeouts.
- Never provide unrestricted shell, arbitrary code execution, or unrestricted Android intents to the model.

### Approval policy
- Read-only tools may run only with the relevant capability grant.
- Local mutations, sensitive access, and external transmission require explicit user approval.
- Preflight the complete plan before executing any action. If any action needs approval or is denied, do not execute earlier actions from that same plan.
- Re-check permissions at execution time; a model response is untrusted input, not authorisation.

## Offline and device strategy

- **All supported Android versions (minSdk 24):** Keep ordinary app behaviour, local tools, timers, reminders, cached scripture lookup, and saved user settings functional without a network.
- **Cloud reasoning:** Attempt only when online; provide a clear offline response and never silently queue sensitive prompts.
- **Optional on-device model:** Evaluate separately after the core experience is stable. Any on-device inference feature must be capability-gated and optional; the current app minSdk is 24, while the Firebase AI Logic on-device SDK documentation currently specifies API 26 or higher. Do not make this dependency part of the base APK until size, device compatibility, RAM, battery, and latency are measured.
- Do not run generative inference continuously in the background. Screen understanding and other multimodal features are explicit, on-demand features in a later phase.

## Scripture knowledge and answer integrity

Build a curated retrieval layer rather than treating the language model as a scripture authority.

- Preserve source identity, book/canto/chapter/verse, translator, commentator, edition, and licensing/permission metadata.
- Prioritise the requested Gaudiya Vaishnava source hierarchy: Bhagavad-gita, Srimad-Bhagavatam, Sri Caitanya-caritamrta, Upadesamrta, and attributable teachings/commentaries of recognised Vaishnava acharyas.
- Retrieve relevant passages first, then ask the model to explain only what the retrieved evidence supports.
- Show precise references; distinguish direct quotation, translation, commentary, and the model's own explanation.
- If no reliable passage is found, say so. Never fabricate a verse, reference, or acharya attribution.
- Store a compact searchable index locally where licensing permits; synchronise curated content as versioned data, not as an unverified web scrape.

## Cost, privacy, and abuse controls

- Start with the Gemini Developer API provider through Firebase AI Logic where the Firebase setup and current quotas permit; revisit the Agent Platform Gemini API only when production needs justify its billing requirements.
- Set conservative per-user request limits and token/output ceilings.
- Count/estimate tokens where supported; monitor usage and configure budget alerts and spend controls before enabling paid production usage.
- Avoid sending full chat transcripts by default. Send only the current request and the minimum relevant, user-approved context.
- Do not send screen contents, personal memory, or other sensitive context to a model without a clear feature need and user-facing disclosure/consent.
- Treat provider retention and data-use terms as a release requirement; Firebase does not by itself mean every payload is private or excluded from provider data processing.
- App Check is an abuse-reduction control, not a substitute for authorisation, privacy controls, or rate limits.

## Development plan and release gates

### Phase 0 — Core app first (current product priority)
- Finish the premium UI and existing feature polish.
- Validate scripture selector and offline behaviour.
- Regression-test content protection, accessibility service, focus scheduling, and permissions.
- Measure startup, memory, battery, APK size, and behaviour on real Android devices.
- Keep AI features out of the critical path for this phase.

**Exit gate:** Core app is stable, visually reviewed, and existing critical flows have regression coverage.

### Phase 1 — Harden the agent foundation (can be prepared without a model SDK)
- Preflight all proposed actions before execution.
- Add tests for mixed read/write plans, duplicate IDs, unknown tools, action limits, exceptions, and cancellation.
- Define provider-neutral request/response types, context budgeting, structured output validation, and timeout/cancellation contracts.
- Add no new heavy runtime dependencies.

**Exit gate:** Deterministic tests demonstrate that unapproved or denied plans cause zero side effects.

### Phase 2 — Gemini integration proof of concept
- Confirm the Firebase project, Android app registration, application ID, and `google-services.json` configuration with the project owner.
- Enable Firebase AI Logic and the selected Gemini Developer API provider in the Firebase console.
- Add the current compatible Firebase BoM and `firebase-ai` SDK only after verifying the project's Firebase configuration.
- Configure App Check for debug and production; do not commit debug tokens or secrets.
- Implement a small text-only conversation flow with loading, cancellation, timeout, offline, quota, and error states.
- Keep the model name/configuration remotely adjustable where supported.

**Exit gate:** A test build makes a bounded request successfully, App Check is verified, no credential is bundled, and usage limits are observable.

### Phase 3 — First useful tools and local memory
- Start with read-only scripture search and selected app-state queries.
- Add local reminders/focus actions only after approval UI and execution tests exist.
- Use explicit structured memory records with user review and deletion controls.
- Keep tool schemas narrow and versioned.

**Exit gate:** Tool actions are permission-gated, auditable, reversible where possible, and pass tests.

### Phase 4 — Scripture-grounded reasoning
- Build the licensed/approved source corpus and metadata model.
- Add local retrieval, citation rendering, source-quality checks, and unsupported-claim handling.
- Evaluate answers against a curated set of Gaudiya Vaishnava questions reviewed for source fidelity.

**Exit gate:** References are traceable and unsupported citations are rejected.

### Phase 5 — Optional multimodal and on-device capabilities
- Add voice and image/screen understanding only as explicit, on-demand features.
- Evaluate on-device inference on representative low-, mid-, and high-tier phones before shipping.
- Preserve a no-model fallback and avoid continuous background inference.

**Exit gate:** Demonstrated user value with measured APK size, RAM, latency, battery, privacy, and compatibility impact.

### Phase 6 — Scale only when justified
- Add a small backend (for example, Cloud Run) only if server-side orchestration, subscription enforcement, cross-provider routing, or protected business logic requires it.
- Add provider failover and additional models behind the same interface.
- Revisit self-hosting only with measured demand, a cost model, and operational capacity.

## Current repository observations

- The Android app currently has Google Services and Secrets Gradle plugins configured.
- The Firebase BoM, Firebase AI Logic, App Check, and Firestore dependency aliases exist in the version catalog, but the Firebase BoM and AI dependencies are commented out in `app/build.gradle.kts`.
- The Google Services plugin is configured to warn if Firebase configuration is missing.
- The app currently has `minSdk = 24`.
- Therefore, do not assume the Firebase project is already configured or add the AI SDK blindly. Confirm the Firebase project and app registration before Phase 2.

## Official implementation references

- Firebase AI Logic overview: https://firebase.google.com/docs/ai-logic
- Firebase AI Logic pricing and billing: https://firebase.google.com/docs/ai-logic/pricing
- Firebase AI Logic App Check: https://firebase.google.com/docs/ai-logic/app-check
- Android hybrid/on-device setup and compatibility: https://firebase.google.com/docs/ai-logic/hybrid/android/get-started
- Firebase AI Logic Android SDK migration/dependency guidance: https://firebase.google.com/docs/ai-logic/migrate-from-google-ai-client-sdks

These references must be rechecked against current SDK versions and project configuration when implementation begins.
