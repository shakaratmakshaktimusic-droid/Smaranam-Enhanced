# Smaranam Enhanced Development Dashboard

The dashboard is served from `index.html`. It reads public commit and GitHub Actions metadata from the Smaranam Enhanced development branch and refreshes every five minutes. It does not access device content.

## Publishing

The dashboard deploys automatically whenever its source or publishing workflow changes on `development/milestone-first`. The first deployment attempts to enable GitHub Pages using the workflow's Pages permission. If GitHub blocks first-time enablement, a repository owner must open **Smaranam-Enhanced → Settings → Pages**, set **Build and deployment → Source** to **GitHub Actions**, and rerun the publishing workflow once.

Direct browser address:
`https://shakaratmakshaktimusic-droid.github.io/Smaranam-Enhanced/`

The phone preview is intentionally labelled as a mockup. A real emulator stream requires a running Android emulator and a separate streaming host; the GitHub build runner does not provide a persistent interactive device.
