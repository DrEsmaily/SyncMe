# Contributing to SyncMe

Start from `main` unless fixing an active stabilization branch. Keep each pull request focused on one change. Do not include production signing files, tokens, or real user data in code, fixtures, logs or screenshots.

| Branch | Use | Example |
| --- | --- | --- |
| `main` | Integration baseline for approved changes | `main` |
| `feat/<area>-<change>` | Product functionality | `feat/media-upload-queue` |
| `fix/<area>-<issue>` | Defects and regressions | `fix/timeline-read-receipts` |
| `ci/<scope>` | Build and verification automation | `ci/android-verification` |
| `docs/<scope>` | Technical and contributor documentation | `docs/project-governance` |
| `release/<version>` | Short stabilization and release verification | `release/1.5.4` |

Use lowercase kebab-case for branch names. Merge through a reviewed pull request. Retire topic branches after merge unless needed for an active release. Avoid a long-lived `develop` branch unless there is a specific integration need.

Follow the [code of conduct](CODE_OF_CONDUCT.md) in project spaces.

## Engineering conventions

- **Architecture & UI state:** Respect `.editorconfig`, module boundaries, and Kotlin conventions. Keep UI state inside Presenters and reuse existing Compose components and design tokens.
- **Logging & privacy:** Use `Timber`. Never log credentials, access tokens, recovery keys, message plaintext, or unnecessary personal identifiers. Redact diagnostic exports and use dedicated test accounts for reproductions.
- **Localization & previews:** Preserve generated localization files, follow the established string resource naming scheme and numbered placeholders, and add Day/Night Compose previews (`@PreviewsDayNight`) alongside focused unit tests for behavioral or visual changes.
- **Rollbacks:** Roll back regressions through a reviewed revert pull request rather than force-pushing shared history or replacing published release assets. If users have installed an affected build, ship the reverted source as a forward release with the same application ID, approved signing certificate, and a higher `versionCode`.

## Review and verification

State the user impact, how to reproduce the issue, what changed, what ran, and any remaining risk. Include before/after screenshots for visible changes. For Android code, run focused unit tests and relevant build/lint checks. For documentation-only changes, check local links and images. A skipped check is not a pass.

For UI changes, verify TalkBack where relevant, dynamic text, right-to-left layout, and light and dark themes. Do not describe a clean installation as a verified upgrade.

See [Development](docs/engineering/development.md), [Architecture](docs/engineering/architecture.md) and [Release process](docs/engineering/release-process.md).
