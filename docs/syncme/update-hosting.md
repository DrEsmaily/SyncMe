# Update distribution

SyncMe publishes official signed Android packages through [GitHub Releases](https://github.com/DrEsmaily/SyncMe/releases), and the in-app updater queries the latest stable GitHub Release (`https://api.github.com/repos/DrEsmaily/SyncMe/releases/latest`) directly by default. No private or custom server domain is hardcoded in public builds; custom enterprise or mirror builds can optionally override the endpoint at build time via `-PsyncmeUpdateMetadataUrl` / `-PsyncmeUpdateApkPrefix` (or `SYNCME_UPDATE_METADATA_URL` / `SYNCME_UPDATE_APK_PREFIX`).

Drafts, pre-releases, and unsigned artifacts (`-UNSIGNED.apk`) are ignored by the updater. Before handing any downloaded APK to Android's package installer, the updater verifies its exact byte size, SHA-256 digest, package identity, higher Android `versionCode`, and matching signing certificate.

For signing and migration procedures, follow the [release checklist](../engineering/release-process.md) and [installation guidance](../install_from_github_release.md).
