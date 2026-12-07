# Milestone 11 — Reliability, Privacy and Performance Plan

This milestone establishes the system-wide verification contract. Ordinary bugs are recorded during feature development and fixed together after Milestones 1–10. Security, privacy, data-integrity and build-blocking failures are exceptions and must be addressed immediately.

## Privacy boundaries

- The local companion receives only coarse activity categories, screen-interactive state, focus-session state and abstract protection verdicts.
- Accessibility trees, screenshots, page text, raw URLs, typed text from other apps and browsing history must never be forwarded to cloud AI.
- Web research runs only after an explicit request in the companion. Only the user's submitted search query is sent to the configured search provider.
- Search results are labelled as excerpts until full pages are fetched and verified.
- Gemini remains disabled until the Firebase project configuration is explicitly confirmed. The local model remains the default brain.
- Memory is created only through explicit user commands. It stores short notes in app-private preferences, not raw conversations, and is excluded from Android cloud backup and device transfer.
- Deterministic protection enforcement remains authoritative; language models cannot override a block decision.

## Storage and performance constraints

| Area | Constraint |
|---|---|
| Companion memory | Maximum 48 notes, maximum 240 characters each |
| Search | Maximum 240-character query, 5 default results, 8 hard maximum |
| Search response | Bounded response body; short connect/read timeouts |\n| Page inspection | Maximum 3 pages per request, HTTPS-only redirects, 512 KB HTML cap and 6,000 extracted characters per page |
| Conversation model | Downloaded separately to app-private storage; not packaged in the APK |
| Protection retry | Coalesced, non-resetting recheck gates |
| UI | Network, model inference and image inference must not run on the main thread |
| Cloud data | No private screen or browsing context |

The limits above are implementation caps, not measured device performance claims. Continuous learning initially means compact user-approved memory and retrieval/adaptation, not neural-weight retraining. Memory is capped at roughly 12 KB of note text before small metadata overhead; it does not store whole conversations.

## Consolidated verification matrix

After feature milestones are complete, test:

1. Fresh install, upgrade, app restart, process death and device reboot.
2. Offline startup, slow network, DNS failure, search-provider rate limiting and malformed search results.
3. Empty, ambiguous, multilingual and obfuscated content queries.
4. Repeated browser/Google/YouTube taps and rapid navigation retries.
5. YouTube feed, search, playlist, watch, mini-player and system PiP transitions.
6. Safe educational, devotional and ordinary content to detect false positives.
7. Local model download interruption, low storage, CPU fallback and GPU initialization failure.
8. Memory save, duplicate update, retrieval, selective deletion, clear-all and backup exclusion.
9. Scripture exact-reference lookup, thematic lookup, missing passages and citation integrity.
10. Screen-off, screen-on, focus-session start/end and unknown activity categories.
11. Battery use, memory use, app size, latency and responsiveness on the target Vivo T4x class device.

## Performance measurements to collect

- Candidate-visible → preflight decision latency.
- Repeated-event → next completed protection recheck latency.
- Local model cold-start and warm inference latency.
- Search request latency and timeout rate.
- CPU/GPU model memory and battery impact.
- APK size excluding separately downloaded model weights.

No zero-lag or universal pre-click interception claim is accepted without real-device evidence.

## Bug register policy

For every non-critical issue, record: milestone, affected component, reproduction steps, severity, suspected shared cause, and whether it blocks later work. Consolidate fixes by root cause during the stabilization phase rather than repeatedly patching individual symptoms.
