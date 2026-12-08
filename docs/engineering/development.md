# Development

This repository is the maintained Android source for SyncMe.
SyncMe is based on Element X Android by Element and upstream contributors. See the [license](../../LICENSE) and [authors](../../AUTHORS.md).
The original repositories retain the historical commits, contributors, published releases,
and notices. Keep the existing license and per-file attribution when editing this repository.

## Working model

See [Contributing](../../CONTRIBUTING.md) for branch naming, review and quality requirements. For the release checklist, see [Release process](release-process.md).

## Source baseline

The starting point is a source snapshot, not a mirror. Seven media test fixtures and
eight documentation images were imported from LFS, with byte counts and SHA-256 verified.
Historical screenshot goldens are deliberately not included; use the pinned original repo
to run the complete Paparazzi suite. No private enterprise submodule or production signing
credentials were transferred. Debug builds use a local development signing key.
GitHub Actions for the original repo remain with that repo.

## Source map

- Product entry points: [features](../../features/README.md), [application navigation](../../appnav/README.md), and [configuration](../../appconfig/README.md).
- Shared code: [libraries](../../libraries/README.md) and [application services](../../services/README.md).
- Build and tests: [Gradle toolchain](../../gradle/README.md), [build conventions](../../plugins/README.md), and [test infrastructure](../../tests/README.md).

## FOSS checks

Use JDK 21, Android SDK Platform 37.0 and Build Tools 37.0.0. From the repository root:

```sh
./gradlew :app:assembleGplayDebug :app:lintGplayDebug
./gradlew :libraries:mediaupload:impl:testDebugUnitTest :features:messages:impl:testDebugUnitTest
```

Successful checks should be linked from the PR; do not treat these commands as a claim
that every upstream test or visual baseline passed.
