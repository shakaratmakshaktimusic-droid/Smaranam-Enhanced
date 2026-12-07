# Milestone 12 — Production Integration Checklist

Production integration is deliberately gated. The development branch remains separate until the user has tested the combined Enhanced build and explicitly approved integration.

## Required gates

- [ ] Milestones 1–10 feature work complete.
- [ ] Milestone 11 consolidated stabilization complete.
- [ ] Full unit-test and Android build checks pass on the final development commit.
- [ ] Real-device verification completed on the target Android device.
- [ ] Privacy review confirms no screen content, raw browsing data or typed content reaches cloud services.
- [ ] Memory storage, deletion and Android backup exclusion verified.
- [ ] App identity, signing, versioning and update path confirmed.
- [ ] Production app data migration is non-destructive and tested.
- [ ] User explicitly approves the exact production integration commit.

## Non-negotiable constraints

- Do not merge or overwrite the production Smaranam application without explicit approval.
- Do not replace the original devotional interface with a generic assistant shell.
- Keep the deterministic protection engine authoritative.
- Keep the local model as the default brain; Gemini is an optional, explicitly invoked specialist.
- Do not enable Firebase AI Logic until the Firebase project configuration is confirmed.
- Preserve user settings, blocklists, approved channels, schedules and session history.
