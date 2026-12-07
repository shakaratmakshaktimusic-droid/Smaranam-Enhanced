# Smaranam Enhanced — Milestone Implementation Status

This register distinguishes code implementation from verification and external approval. It is maintained on the isolated `development/milestone-first` branch. It does not authorize production integration.

| Milestone | Implementation present | Remaining completion gate |
|---|---|---|
| 1. Companion foundation | Assistant UI, local-first capability routing and safe context contracts | Full end-to-end UX verification |
| 2. Local intelligence | Downloadable local model, GPU/CPU initialization fallback, bounded eight-turn prompt reconstruction | Target-device cold-start, latency, memory and thermal tests |
| 3. Unified intelligence | Shared capability plan for local responses, scripture, research, device context and protection explanations; memory/feedback commands integrated in the assistant | Consolidate adapter lifecycle/error handling and verify multi-capability conversations |
| 4. Proactive behaviour | Local activity rules, cooldown-limited nudges and confirmed-block follow-up | Tune thresholds and verify notification behaviour on-device |
| 5. Natural interaction | User-triggered on-device speech recognition and offline TTS selection; no online speech fallback | Verify available languages, permission denial, interruption and OEM behaviour |
| 6. Spiritual knowledge | Verified offline passage bank; 108 curated canonical references; exact-reference online retrieval; bounded app-private scripture cache | Expand offline text only from verified source material; validate source parsing and thematic relevance |
| 7. Awareness and perception | Coarse device/focus signals and local visual SAFE/UNSAFE/UNCERTAIN pipeline with deterministic enforcement | Physical-device screenshot/MediaProjection, DRM, false-positive and OEM lifecycle validation |
| 8. Memory and continuous learning | Explicit local memories, selective deletion, bounded feedback/preferences, relevant-memory retrieval and cached verified passages | Verify backup exclusion, retention and UX on-device; no neural-weight retraining is claimed |
| 9. Internet research | Explicit-request search, bounded HTTPS page inspection, local-model synthesis when installed, extractive fallback and source links | Live provider resilience, prompt-injection and factual/source validation |
| 10. Gemini specialist | Explicit-only specialist contract and privacy boundary | Remains disabled until Firebase project configuration is confirmed and approved |
| 11. Reliability, privacy and performance | Unit tests, privacy constraints, bounded inputs/storage and consolidated verification plan | Complete consolidated bug-fix pass and measured device performance matrix |
| 12. Production integration | Non-destructive integration checklist | Requires successful stabilization, device validation and explicit user approval |

## Non-negotiable constraints

- The deterministic protection engine remains the only authority for allow/block decisions.
- No screenshots, page text, accessibility trees, raw URLs, typed content or notifications are sent to cloud AI.
- Gemini/Firebase AI remains disabled until project configuration is explicitly confirmed.
- The local language model is not retrained from private conversations. Learning means user-approved local memory and aggregate preference adaptation.
- The original production Smaranam repository is not modified by this development branch.
- Do not claim universal pre-click interception; Android/OEM behaviour must be verified on the target device.
