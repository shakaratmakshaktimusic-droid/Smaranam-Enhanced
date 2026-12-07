# Smaranam Enhanced Development Dashboard

The dashboard lives in `index.html`. It reads public commit and GitHub Actions metadata from the Smaranam Enhanced development branch and refreshes every five minutes. It does not access device content.

## Publishing

The dashboard deploys automatically whenever its source or publishing workflow changes on `development/milestone-first`.

If the first deployment reports that Pages is not enabled, a repository owner must open **Smaranam-Enhanced → Settings → Pages** and set **Build and deployment → Source** to **GitHub Actions**. Then rerun **Publish Smaranam Enhanced Development Dashboard** once. After that, future dashboard changes publish automatically.

Expected browser address:
`https://shakaratmakshaktimusic-droid.github.io/Smaranam-Enhanced/`

The dashboard labels the phone preview as a mockup. A real emulator stream requires a running Android emulator and a separate streaming host; the GitHub build runner does not provide a persistent interactive device.
