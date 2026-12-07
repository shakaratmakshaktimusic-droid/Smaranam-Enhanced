# Smaranam: Predictive Content Protection and Retry Reliability

Status: design and implementation work in the experimental branch only.

## Objective

Move protection earlier in the navigation path. Prefer identifying and suppressing unsafe content while it is still a visible candidate (search result, thumbnail, recommendation, playlist item, preview, or link card), rather than waiting for the user to open it and then trying to close the destination.

This is a layered system. It must not claim that Android AccessibilityService can intercept every click before the target app processes it. Where pre-activation interception is not supported, use safe pre-scanning and immediate, bounded post-transition verification as a fallback.

## 1. Preflight pipeline

1. Observe permitted, on-device UI signals in supported target apps.
2. Extract bounded candidate metadata locally: visible title/snippet, destination host or video ID when exposed, thumbnail/image region, app package, and a short-lived content fingerprint.
3. Run cheap deterministic checks first: known blocked hosts/categories, approved YouTube channel state, user allowlists, explicit text patterns, and cached decisions.
4. Run lightweight local semantic classification for ambiguous text.
5. Run local LiteRT image/scene classification for visible thumbnails or preview regions when metadata is insufficient.
6. Cache decisions by a short-lived fingerprint. Cache only the minimum necessary result and expiry; do not persist raw screenshots, page text, full URLs, or search queries.
7. Mark known unsafe candidate regions before activation where the app UI allows a stable, accurate protective overlay or navigation suppression. Never tap/click a user's links automatically.
8. If the candidate cannot be confidently classified in time, apply the configured conservative fallback. Do not silently mark an unknown item safe.

## 2. Fast path and latency

- Cache known safe/unsafe fingerprints in memory with short TTLs.
- Use deterministic text/host/channel checks before any model inference.
- Pre-warm small local models when protection is enabled; avoid loading the large conversational LLM for content enforcement.
- Crop and classify only visible candidate regions, not the entire screen where unnecessary.
- Keep expensive analysis off the accessibility event callback thread.
- Coalesce repeated events without postponing the next required scan.
- A content transition invalidates stale SAFE decisions; a still-valid UNSAFE fingerprint must not be cleared by a retry.
- Use a brief, stable inspection shield only where required; avoid flashing overlays and avoid delaying known-safe navigation.

## 3. Reliability under repeated attempts

- A duplicate enforcement action may be debounced, but the verification scan must never be dropped.
- A single pending recheck is coalesced; new events during the scan may request one trailing pass.
- Do not reset a pending recheck timer on every event. Continuous retries must not starve the scan.
- Every scan/result is bound to the current package and content epoch. Stale results are discarded.
- Re-entering the same unsafe target must be revalidated, not treated as safe because a previous eviction completed.
- Model timeout, screenshot failure, missing accessibility nodes, or unknown destination must not convert an unsafe/unknown candidate into SAFE.
- Repeated enforcement must be bounded and rate-limited for expensive side effects, not for the actual protection decision.

## 4. YouTube, mini-player and PiP

- Pre-scan visible search cards, Shorts/recommendations, playlist entries and thumbnails before the user selects them whenever those candidates are exposed by the accessibility tree or image regions.
- Resolve channel approval metadata asynchronously and bind every result to its exact video ID. Ignore late results for a different current video.
- Maintain the existing Watch -> pause/collapse -> mini-player close sequence, but re-check the live mini-player tree and PiP windows after every transition.
- Retry loops must have a bounded schedule and a non-resetting recheck gate.
- Do not rely on a stale mini-player rectangle after layout changes.
- If the PiP close action is not confirmed, re-inspect active windows and retry through the supported system-safe dismissal path; do not assume one Back press succeeded.

## 5. Google and browser search

- Pre-scan visible search result titles, snippets, destination hosts and image thumbnails before opening results.
- Re-check after query submission, tab changes, image preview opening, scrolling, and browser back navigation.
- Keep SafeSearch enforcement independent from adult image/scene classification.
- Cache by normalized content identity only in RAM. Never upload raw query text, page text, URLs, screenshots or accessibility trees to Gemini or another remote service.
- Online metadata lookup may be added only for public, non-sensitive identifiers (for example, a video ID), with strict timeouts and a local-only fallback. It must never be required for immediate enforcement.

## 6. Privacy and user control

- Core detection remains on-device and works offline.
- Network access is optional enrichment, not the protection decision-maker.
- No automated clicking, account interaction, form submission, purchases, or navigation on the user's behalf.
- Never send screen pixels, accessibility trees, typed text, raw URLs, search queries, or personal browsing history to cloud AI.
- Keep a clear distinction between verified metadata, local model inference, and uncertainty.
- False positives must be reviewable and correctable without weakening unrelated protection rules.

## 7. Verification matrix

Test on real Android devices and supported apps:
- Rapidly reopen the same blocked browser result 1, 5, 20 and 50 times.
- Rapidly tap blocked Google search/image results and return to the same result list.
- Reopen blocked YouTube Watch items and mini-player repeatedly.
- Enter and re-enter YouTube PiP repeatedly.
- Switch between approved and unapproved channels while a previous metadata lookup is still pending.
- Scroll result lists so new thumbnails become visible.
- Simulate slow screenshots, model timeout, stale callbacks and missing accessibility nodes.
- Confirm known-safe devotional, educational and ordinary content remains usable.
- Measure time from candidate visibility to preflight decision and from a retry event to the next completed recheck.

## Current implementation note

The experimental branch now:
- Uses non-resetting gates for throttled enforcement, content-transition, and eviction rechecks so rapid attempts cannot starve verification.
- Extracts canonical public video IDs exposed by visible YouTube candidate cards and best-effort prefetches channel metadata for a small bounded set when the user has configured a YouTube Data API key. Metadata is stored in the existing local cache; unresolved channels remain unapproved.
- Pre-scans up to nine visible YouTube thumbnail/image regions on feed, search-result, and playlist surfaces with the existing on-device visual classifier.
- Continues using the existing Google/browser visible-image-region scan and local semantic checks.

This is an incremental preflight improvement, not proof that every target app exposes enough metadata for pre-activation blocking. Android AccessibilityService does not provide a universal, guaranteed way to intercept every third-party app's tap before that app acts. For candidates that load too quickly or expose no stable identifiers, the system must use immediate, bounded post-transition verification without failing open. Physical-device tests on YouTube, Google, Chrome and Vivo PiP/freeform windows remain essential.
