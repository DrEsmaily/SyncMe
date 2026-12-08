# Developer onboarding

1. Read the [architecture overview](engineering/architecture.md) and [subsystem notes](engineering/subsystems.md) for the application boundaries and SyncMe-specific behavior.
2. Follow the [development guide](engineering/development.md) for the Android toolchain, debug build, and focused tests.
3. Follow the [contribution guide](../CONTRIBUTING.md) when opening a pull request.
4. Read the [CI overview](continuous_integration.md) before relying on a check result, and the [release process](engineering/release-process.md) before preparing production artifacts.

The Android application is written in Kotlin and Jetpack Compose. SyncMe uses the Matrix Rust SDK for protocol and messaging foundations. This repository maintains the Android client, not the homeserver or the upstream SDK.
