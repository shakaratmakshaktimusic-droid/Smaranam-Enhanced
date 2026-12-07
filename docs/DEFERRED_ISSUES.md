# Deferred Issues and Verification Register

This file records non-critical gaps without interrupting feature-milestone development. They are to be handled in the consolidated stabilization phase unless they become security, privacy, data-integrity or build blockers.

| Area | Current limitation / verification needed | Phase |
|---|---|---|
| Research source links | URLs are displayed as text in the chat; a dedicated in-app open-link interaction is not yet wired | Stabilization |
| Web research | DuckDuckGo HTML markup can change or rate-limit requests; verify on real network and add provider fallback if needed | Stabilization |
| Web research | Current evidence extraction is extractive and source-linked; full generative synthesis and source cross-checking remain to be validated | Later research refinement |
| Scripture | Offline retrieval searches the verified passages already present in the app catalog; expand corpus only from source-verified material | Knowledge expansion |
| Local model | Verify model download, cold start, CPU fallback, GPU path, cancellation and memory use on the target device | Device verification |
| Memory | Verify user commands, duplicate update, selective deletion, clear-all and backup exclusions on-device | Device verification |
| Awareness | Verify screen-on/off and focus-session transitions across process death, OEM background limits and reboot | Device verification |
| Predictive protection | Repeat Google/browser/YouTube taps, thumbnail scanning, mini-player and PiP scenarios on-device | Consolidated stabilization |
| False positives | Confirm safe devotional, educational and ordinary content remains accessible | Consolidated stabilization |
| Performance | Measure latency, battery, RAM, storage and APK size; no zero-lag claim until measured | Consolidated stabilization |
| Dashboard hosting | GitHub Pages is not enabled for the repository; source and automatic deployment workflow are ready, but owner enablement is required | One-time hosting setup |

## Immediate-fix exceptions

Do not defer a confirmed privacy leak, credential exposure, data corruption, unsafe protection bypass, or build-breaking issue.
