# Development

This repository is the maintained Android source for SyncMe.
SyncMe is based on Element X Android by Element and upstream contributors. See the [license](../../LICENSE) and [authors](../../AUTHORS.md).
Keep the existing license, upstream notices, and per-file attribution when editing this repository.

## Working model

See [Contributing](../../CONTRIBUTING.md) for branch naming, architectural conventions, review, and quality requirements. Never push directly to `main`, force-push shared history, or move a published release tag. For the release and offline signing checklist, see [Release process](release-process.md).

## Source baseline

The starting point is a source snapshot, not a mirror. Seven media test fixtures and
eight documentation images were imported from LFS, with byte counts and SHA-256 verified.
Historical screenshot goldens are not included. Debug builds use a local development signing key. Never commit production signing material, private credentials, or live user data.

## Source map

- Product entry points: [features](../../features/README.md), [application navigation](../../appnav/README.md), and [configuration](../../appconfig/README.md).
- Shared code: [libraries](../../libraries/README.md) and [application services](../../services/README.md).
- Build and tests: [Gradle toolchain](../../gradle/README.md), [build conventions](../../plugins/README.md), and [test infrastructure](../../tests/README.md).

## Verification checks

Use JDK 21, Android SDK Platform 37.0 and Build Tools 37.0.0. From the repository root:

```sh
python3 tools/release/check-repository.py
./gradlew :app:assembleGplayDebug :app:lintGplayDebug
./gradlew \
  :tests:konsist:testDebugUnitTest \
  :libraries:rustls-tls:testDebugUnitTest \
  :libraries:network:testDebugUnitTest \
  :libraries:dateformatter:impl:testDebugUnitTest \
  :libraries:mediaupload:impl:testDebugUnitTest \
  :libraries:oauth:impl:testDebugUnitTest \
  :libraries:matrix:api:testDebugUnitTest \
  :libraries:matrix:impl:testDebugUnitTest --tests "io.element.android.libraries.matrix.impl.user.*" --tests "io.element.android.libraries.matrix.impl.diagnostics.*" --tests "io.element.android.libraries.matrix.impl.auth.*" --tests "io.element.android.libraries.matrix.impl.RustMatrixClient*" \
  :libraries:matrixui:testDebugUnitTest --tests "io.element.android.libraries.matrix.ui.presence.*" --tests "io.element.android.libraries.matrix.ui.messages.reply.*" \
  :libraries:preferences:impl:testDebugUnitTest --tests "io.element.android.libraries.preferences.impl.store.DefaultAppPreferencesStoreTest" \
  :features:share:impl:testDebugUnitTest \
  :features:lockscreen:impl:testDebugUnitTest \
  :features:home:impl:testDebugUnitTest --tests "io.element.android.features.home.impl.filters.*" --tests "io.element.android.features.home.impl.components.*" --tests "io.element.android.features.home.impl.roomlist.RoomListPresenterTest" \
  :features:preferences:impl:testDebugUnitTest --tests "io.element.android.features.preferences.impl.updates.*" \
  :features:roomdetails:impl:testDebugUnitTest --tests "io.element.android.features.roomdetails.impl.RoomDetailsPresenterTest" \
  :features:messages:impl:testDebugUnitTest --tests "io.element.android.features.messages.impl.timeline.components.*" --tests "io.element.android.features.messages.impl.attachments.AttachmentsPreviewPresenterTest"
```

Successful checks should be linked from the PR; do not treat automated checks alone as a substitute for physical-device verification of UI, network, or upgrade flows.
