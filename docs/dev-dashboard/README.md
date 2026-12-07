# Smaranam Development Dashboard

The dashboard source is in `index.html`. It reads public repository commit and Actions metadata and refreshes every five minutes. It does not access device content.

## One-time publishing step

The connected GitHub integration cannot change repository Pages settings. A repository owner must:

1. Open **Settings → Pages** in the Krishna-Smaranam repository.
2. Under **Build and deployment**, set **Source** to **GitHub Actions**.
3. Open **Actions → Publish Smaranam Development Dashboard → Run workflow**.

The workflow then publishes the dashboard at the repository's GitHub Pages URL. Until Pages is enabled by an owner, the dashboard is available as source only and is not a live hosted site.

The preview in the dashboard is intentionally labelled as a mockup. A real emulator stream requires a running Android emulator and a separate streaming host; GitHub Actions does not provide a persistent interactive Android device.
