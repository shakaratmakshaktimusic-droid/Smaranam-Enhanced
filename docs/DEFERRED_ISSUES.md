# Deferred Issues and Verification Register

This file records non-critical gaps without interrupting feature-milestone development. They are to be handled in the consolidated stabilization phase unless they become security, privacy, data-integrity or build blockers.

| Area | Current limitation / verification needed | Phase |
|---|---|---|
| Research source links | HTTPS source buttons are implemented; verify external app handoff and malformed-link handling on-device | Device verification |
| Web research | DuckDuckGo HTML markup can change or rate-limit requests; verify on real network and add provider fallback if needed | Stabilization |
| Web research | Optional on-device synthesis from up to three inspected public sources is implemented; verify prompt-injection resistance and source accuracy on live pages | Stabilization |
| Scripture | Offline text bank is intentionally limited to source-verified passages; exact requests can resolve against the curated 108-reference catalog, fetch canonical text online and cache it locally | Knowledge expansion / device verification |
| Local model | Each request reconstructs only the latest eight chat turns in a fresh native conversation; verify download, cold start, CPU/GPU fallback, cancellation and memory use on the target device | Device verification |
| Memory and scripture cache | Explicit memory commands, bounded feedback and a 108-entry canonical scripture cache are implemented; verify deletion, persistence and backup exclusions on-device | Device verification |
| Awareness | Verify screen-on/off and focus-session transitions across process death, OEM background limits and reboot | Device verification |
| Predictive protection | Repeat Google/browser/YouTube taps, thumbnail scanning, mini-player and PiP scenarios on-device | Consolidated stabilization |
| False positives | Confirm safe devotional, educational and ordinary content remains accessible | Consolidated stabilization |
| Performance | Measure latency, battery, RAM, storage and APK size; no zero-lag claim until measured | Consolidated stabilization |
| Dashboard hosting | GitHub Pages is not enabled for the repository; source and automatic deployment workflow are ready, but owner enablement is required | One-time hosting setup |

## Immediate-fix exceptions

Do not defer a confirmed privacy leak, credential exposure, data corruption, unsafe protection bypass, or build-breaking issue.
