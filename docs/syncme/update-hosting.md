# Update distribution

This repository publishes official Android packages through [GitHub Releases](https://github.com/DrEsmaily/Syncme/releases). A GitHub release does not automatically change any self-hosted update endpoint.

Do not offer a package to existing installations unless its application ID and signing certificate are compatible and its version code is higher. The updater validates the SHA-256, file size, package identity, version code and signing certificate before handing off to Android's installer. A download succeeding does not prove that Android will accept an upgrade.

For a new signing identity, use the [release checklist](../engineering/release-process.md) and [installation guidance](../install_from_github_release.md). Do not point an older updater at an APK its installed app cannot accept.
