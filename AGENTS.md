# SyncMe repository instructions

This file applies to work in `DrEsmaily/Syncme`. SyncMe is an Android Matrix
client based on Element X. Preserve the license, upstream notices, and
attribution. Use the actual project paths and workflows; do not assume upstream
automation is available here.

## Make changes safely

- Begin from the latest `main`; keep the request scoped and do not overwrite
  unrelated work. Name short-lived branches `feat/<name>`, `fix/<name>`,
  `docs/<name>`, or `ci/<name>`. Use `release/<version>` for release
  stabilization, for example `release/1.5.5`.
- Never push directly to `main`, force-push shared history, move a published
  tag, or bypass a required check. Open one focused PR to `main`.
- Give the PR a descriptive title and explain the change, test results, and
  remaining risks. Include screenshots for visible changes. Respect repository
  review requirements and any separate maintainer instruction about merging.
  After verification and approval, squash-merge and retire the topic branch.

## Verify the change

- Run repository metadata and link checks and report the exact outcome.
- For Android changes, run the debug build and lint, plus relevant module tests.
  For visible or behavioral changes, test the affected flow on Android where
  practical. A green build is not proof of working behavior.
- Do not skip, weaken, or hide failing tests. Say which checks passed, failed,
  were not run, or require device verification.
- Use [developer setup](docs/engineering/development.md) and
  [CI](docs/continuous_integration.md) for executable commands and workflow scope.

## Release and recover

- Verify an unsigned candidate on `release/<version>`, then test installation
  and launch with an appropriately signed test build. Do not distribute unsigned
  artifacts as APK updates or use the production key in pull-request CI.
- After merge, build the exact approved `main` commit. Publish only after
  maintainer approval and verification of the signed APK, package identity,
  version code, ABI, certificate, checksum, install/launch, and public download.
  Check upgrade separately when applicable.
- Use a new versioned tag. Keep release notes, checksums, and exact build source
  with the release. Never commit signing material or write it to logs.
- Roll back by opening a revert PR, not by resetting history or replacing a
  published asset. If users have installed the affected Android build, ship the
  reverted code as a new release with the same application ID, approved signing
  identity, and a higher Android versionCode.
- Follow the [release checklist](docs/engineering/release-process.md).

## Android conventions

- Respect `.editorconfig`, module boundaries, and Kotlin conventions. Keep UI
  state in presenters and reuse existing Compose components and design tokens.
- Use Timber. Do not log credentials, recovery material, message contents, or
  unnecessary identifiers. Use test accounts and redact diagnostics.
- Preserve generated localization files. Follow the established string resource
  naming scheme, numbered placeholders, accessibility, and RTL conventions.
- Add previews for changed UI states using the existing day/night preview
  patterns; use focused tests for new behavior.
