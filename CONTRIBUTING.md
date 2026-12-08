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

## Review and verification

State the user impact, how to reproduce the issue, what changed, what ran, and any remaining risk. Include before/after screenshots for visible changes. For Android code, run focused tests and relevant build/lint checks. For documentation-only changes, check local links and images. A skipped check is not a pass.

For UI changes, verify TalkBack where relevant, dynamic text, right-to-left layout, and light and dark themes. Do not describe a clean installation as a verified upgrade.

See [Development](docs/engineering/development.md), [Architecture](docs/engineering/architecture.md) and [Release process](docs/engineering/release-process.md).
