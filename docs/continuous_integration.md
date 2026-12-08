# Continuous integration

The [repository checks](../.github/workflows/repository-checks.yml) run on pull requests targeting `main` and pushes to `main`. They validate the Android release metadata, selected repository invariants and signing script syntax. The required check is **Verify repository and release metadata**. A pass is not equivalent to Android lint, unit tests or an install test.

The [ARM64 candidate workflow](../.github/workflows/android-candidate.yml) builds a production-variant APK using native/resource preparation, Kotlin and Java compilation, and R8 optimization and packaging. It verifies the package identity, version and ABI, then uploads an unsigned artifact with checksums and source provenance. The artifact is not an installable release and contains no production signing key.

The [Android pull-request workflow](../.github/workflows/android-pr.yml) runs the SyncMe unit test suites (TLS verifier, Persian calendar formatter, media upload, Matrix presence and diagnostics, conversation tag filters, and GitHub Releases updater) and assembles and lints the `GplayDebug` variant. Its required check is **Build and lint Android debug APK**. It does not publish an APK or replace physical-device verification appropriate to a UI or upgrade change.

See the [development guide](engineering/development.md) for additional Gradle checks and the [release process](engineering/release-process.md) for signing, installation verification and publication. Historical Actions runs are not active distribution channels.
