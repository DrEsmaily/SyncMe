# Subsystems and verification

SyncMe is an Android Matrix client based on Element X. The notes below document selected production code paths and the checks that exercise them. See [development](development.md) for source provenance and local commands.

## In-conversation upload progress

A waiting bubble cannot distinguish a slow upload from a stalled one. The timeline stores progress by `TransactionId` and passes it into the corresponding message row, keeping transfer state separate from the room and from other simultaneous sends.

- [Timeline state](../../features/messages/impl/src/main/kotlin/io/element/android/features/messages/impl/timeline/TimelineState.kt) and [binding](../../features/messages/impl/src/main/kotlin/io/element/android/features/messages/impl/timeline/TimelinePresenter.kt).
- [Sender tests](../../libraries/mediaupload/impl/src/test/kotlin/io/element/android/libraries/mediaupload/impl/DefaultMediaSenderTest.kt) cover the sending path, not pixel rendering of the progress bubble.
- Device check: send two large files, leave and reopen the conversation, then interrupt the network. Confirm the progress belongs to the correct bubble and that cancellation or retry remains available. No throughput benchmark is claimed.

## Personal conversation tags

Conversation organization belongs in the conversation list, without making users rename rooms or alter their chat history. Personal tags and the selected list filter are separate concerns. Review tag creation, assignment, filtering, and deletion as distinct transitions.

- [Filter presenter](../../features/home/impl/src/main/kotlin/io/element/android/features/home/impl/filters/RoomListFiltersPresenter.kt) and [presenter regression tests](../../features/home/impl/src/test/kotlin/io/element/android/features/home/impl/filters/RoomListFiltersPresenterTest.kt).
- Device check: tag two conversations, switch filters, relaunch, and remove a tag. Verify the conversations and their history remain available.

## Persian calendar and RTL review

Persian calendar conversion is tested independently of screen layout. Calendar correctness around Nowruz and local midnight does not imply that mixed Persian, Latin and numeric text is visually ordered correctly.

- [Persian formatter](../../libraries/dateformatter/impl/src/main/kotlin/io/element/android/libraries/dateformatter/impl/PersianDateFormatter.kt) and [timezone and boundary tests](../../libraries/dateformatter/impl/src/test/kotlin/io/element/android/libraries/dateformatter/impl/PersianDateFormatterTest.kt).
- Device check: use Persian with a Latin username, a Persian message, a numeric timestamp and media size in one conversation. Verify alignment and reading order while flipping system layout direction.

## Opt-in Custom Root CA

Self-hosted Matrix servers using private 10–20+ year X.509v3 certificate authorities can be trusted inside SyncMe without installing an OS-wide Android user certificate. Custom trust is disabled by default and hot-reloads across both TLS stacks—the vendored `rustls-platform-verifier` JNI path and `OkHttpClient`—without restarting the app.

- Validation and storage: [CustomCaParser](../../libraries/rustls-tls/src/main/kotlin/org/rustls/platformverifier/CustomCaParser.kt) and [CustomCaStore](../../libraries/rustls-tls/src/main/kotlin/org/rustls/platformverifier/CustomCaStore.kt) enforce X.509v3 CA constraints, key strength, SHA-256 integrity on reload, and atomic owner-only persistence.
- Dual-stack TLS wiring: [DynamicCompositeTls](../../libraries/rustls-tls/src/main/kotlin/org/rustls/platformverifier/DynamicCompositeTls.kt) and [CertificateVerifier](../../libraries/rustls-tls/src/main/kotlin/org/rustls/platformverifier/CertificateVerifier.kt) check Android system CAs first and fall back to the active custom snapshot only when enabled, preserving expiry, `serverAuth` EKU, offline stapled OCSP, and Rust RFC 6125 SAN checks. Disabling or removing a CA triggers `connectionPool.evictAll()` on `OkHttpClient`.
- Shared UI: [CustomCaManagerSheet](../../features/preferences/api/src/main/kotlin/io/element/android/features/preferences/api/tls/CustomCaManagerSheet.kt) serves both **Settings → Custom Root CA** and the pre-login welcome and homeserver setup screens.
- Automated tests: [CustomCaParserTest](../../libraries/rustls-tls/src/test/kotlin/org/rustls/platformverifier/CustomCaParserTest.kt), [CustomCaStoreAndVerifierTest](../../libraries/rustls-tls/src/test/kotlin/org/rustls/platformverifier/CustomCaStoreAndVerifierTest.kt), and [CustomCaOkHttpIntegrationTest](../../libraries/network/src/test/kotlin/io/element/android/libraries/network/CustomCaOkHttpIntegrationTest.kt) cover 20-year Root CAs, 15-year SAN leaves, 3-tier chains, tamper rejection, live toggle, and keep-alive socket eviction.
- Device check: import a private Root CA on the homeserver setup screen, sign in, toggle **Enable custom CA trust** off, confirm subsequent direct requests fail TLS immediately, toggle it back on, and remove the certificate.

## Review evidence

Reviewed builds are listed on the [Releases page](https://github.com/DrEsmaily/SyncMe/releases). Check the CI attached to a pull request before treating the imported source as a tested build. Manual device checks above are acceptance procedures, not completed test reports.
