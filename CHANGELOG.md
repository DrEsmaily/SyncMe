# Changelog

All notable changes to **SyncMe for Android** are documented in this file.
Official signed ARM64 packages and exact build-source archives are published on [GitHub Releases](https://github.com/DrEsmaily/SyncMe/releases).

## [1.5.12] - Build 294 (2026-12-30)

### Added
- **In-app Change password (`Settings → Moderation & safety → Account`):** Add native Matrix password change via `POST /_matrix/client/v3/account/password` supporting `m.login.password` and `m.login.dummy` User-Interactive Authentication, Custom Root CA TLS configuration (with cleared interceptors and disabled redirects), live `PasswordStrengthEstimator` feedback, mismatch/same-as-current validation, optional sign-out of other devices (defaulting to off for E2EE safety), token-refresh retry on `M_UNKNOWN_TOKEN`, and Chrome Custom Tab fallback when the homeserver exposes an OIDC/MAS account management URL.

### Fixed
- **Reply quote close button overlap:** Replace the overlaid `Box` in `ComposerModeView.ReplyToModeView` with a `Row` giving `InReplyToView` `weight(1f)` so the close icon never covers sender names or text in RTL or LTR layouts.
- **Reaction, RTL text, caption, and thread alignment:** Render reactions in the full bubble-width `TimestampPosition.Below` column aligned strictly to the message ownership edge (`AbsoluteAlignment.Left` outgoing, `AbsoluteAlignment.Right` incoming) across replies, narrow media, `MIN_BUBBLE_WIDTH`, and threads; widen `EqualWidthColumn` for thread responses without `inReplyTo`; preserve app layout direction on reaction `Show more`/`Show less` buttons; and add Unicode code-point-aware `isFirstStrongRtl` detection so emoji-prefixed Persian messages and captions align right instead of treating UTF-16 surrogates as LTR.

## [1.5.11] - Build 293 (2026-12-30)

### Added
- **Offline Persian & English voice-to-text transcription:** Bundle the verified `Apache-2.0` TinyASR (`en-fa`) model pack (`en-fa.tzf`, `silero_vad.onnx`, `tinylid.bin`, and `tinypar.tpar`) directly inside the APK for 100% offline voice-message transcription across DMs, groups, channels, encrypted rooms, and threads (voice messages only).
- **Telegram-style voice transcript UI:** Add a compact `→A` pill button beside voice waveforms in `TimelineItemVoiceView` with animated loading border, live-streaming text reveal, automatic RTL/LTR `TextDirection.Content`, language badge (`FA`/`EN`), one-tap copy confirmation, collapse/expand toggle, and no-speech/error retry.
- **Native ARM64 engine & resource hygiene:** Vendor zero-dependency Rust `dkaraush/tinyasr` (`c2e03f26`) with a 16 KB page-aligned C JNI bridge (`libtinyasr_jni.so`), Android big-core thread pinning, `MediaExtractor` + `MediaCodec` decoding with Media3 `OggExtractor` fallback for API 24–28, room-name/topic context biasing, per-session transcript caching cleared on logout, and automatic model unloading after 60 seconds idle or memory-trim callbacks.

## [1.5.10] - Build 292 (2026-12-29)

### Fixed
- **Full-height Custom Root CA sheet:** Configure `CustomCaManagerSheet` with `enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)` so the modal opens fully expanded from both login screens and **Settings → Custom Root CA** instead of stopping halfway.
- **Adaptive Custom CA login button & clean tap feedback:** Replace the truncated `TextButton` in `CustomCaLoginButton` with a full-width, Compose-clipped pill button using responsive font sizing (falling back to two centered lines on extreme font scales) and an animated press state with zero unclipped rectangular ripple artifacts.

### Changed
- **Branding cleanup:** Remove the legacy `"by 0x07c4"` label from the welcome/add-account screen and the settings version footer.
- **CI test reliability:** Use deterministic PIN creation/deletion in `DefaultLockScreenServiceTest` to eliminate a background `Dispatchers.IO` key-cleanup race, replace brittle `skipItems` assertions in `DeviceUnlockPresenterTest` with `consumeItemsUntilPredicate`, and route both Gradle Maven Central dependency resolution and Robolectric runtime `android-all` downloads through Google's GCS Maven Central mirror first (with `mavenCentral()` fallback).

## [1.5.9] - Build 291 (2026-12-28)

### Security
- **Strict system-only TLS in release builds:** Remove `<certificates src="user" />` from `network_security_config.xml` `<base-config>` (moving user CAs to `<debug-overrides>`), remove unauthenticated LAN cleartext domain suffixes, and switch `CertificateVerifier` from unfiltered `AndroidCAStore` to `TrustManagerFactory.init(null)` so release builds strictly honor `NetworkSecurityConfig` system CAs.
- **Custom Root CA hardening:** Upgrade `CompositeX509TrustManager` to `X509ExtendedTrustManager` for real SNI `peerHost` validation, enforce validity dates across the entire verified chain, auto-expire in-memory CA snapshots at runtime (`earliestNotAfterMillis`), verify non-root CA signatures against matching issuers in imported bundles and stored CAs, narrow R8 keep rules to exact JNI/reflective entrypoints, and fix Compose lifecycle (`rememberSaveable`), `NonCancellable` off-main-thread IO, and partial-duplicate import feedback.
- **In-app updater hardening:** Enforce strict `java.net.URI` HTTPS authority/path validation without percent-encoded traversal, scope custom CA `SSLSocketFactory` strictly to explicitly configured custom update hosts (never GitHub/CDN hosts), stage completed `DownloadManager` APKs into `0600` internal storage before verification and install, reject multi-signer archives, and pin the official production release signing certificate SHA-256.
- **Incoming shares, media & FileProviders:** Sanitize provider-supplied and attachment filenames, confine post-processed uploads inside per-upload directories under `cacheDir/uploads/`, reject self-app internal URIs outside `/cache/temp/media/`, scope `DefaultOnSharedData` deletions to `/cache/temp/media/`, remove stale `startup_trace` from `file_providers.xml`, and narrow `notifications_provider_paths.xml` to `temp/notif/`.
- **Element Call WebView & manifest hardening:** Disable file/content access, scope `WebViewAssetLoader` strictly to `element-call/`, enforce HTTPS trusted-origin checks on navigation (`shouldOverrideUrlLoading`), camera/mic permissions, `WebMessageListener`, JS bridge fallback, and `JSONObject.quote` `postMessage`; set explicit `exported="false"` and app-scoped `taskAffinity`; parse OAuth redirect query parameters properly.
- **Privacy, logging, diagnostics & lock screen:** Disable upstream third-party Element Rageshake defaults, redact `Authorization`/`Proxy-Authorization`/`Cookie`/`Set-Cookie` headers and restrict HTTP body logging to debuggable builds, switch `DecryptionDiagnostics` to per-install keyed HMAC-SHA256, rotate SQLite database keys per login session, mark diagnostic clipboard copies sensitive (`EXTRA_IS_SENSITIVE`), fix `TlsAudit` disabled log path and `StartupTrace.clearReports()`, and harden app lock (`FLAG_SECURE` on all APIs, `BIOMETRIC_STRONG` only, zeroed PIN buffers, fail-closed verification at 0 remaining attempts).

### Fixed
- **Presence & rate limiting:** Make `RustPresenceService` scheduler cooldown-aware, avoid evicting fresh cached presence on HTTP 429, stamp `lastAttemptAtNanos` after waiting out cooldown, fix `RustPresenceServiceTest` CI races, stop inactive search polling in `DefaultUserListPresenter`, skip self-polling in `UserProfilePresenter`, immediately revalidate on DM activity in `RoomListPresenter`, and track all Activities with `IdentityHashMap` via `Application.ActivityLifecycleCallbacks`.
- **Media uploads & previews:** Replace broken singleton `ongoingUploadJobs[Job]` keying in `DefaultMediaSender` with per-handler tracking across single and gallery uploads, cancel native handlers on coroutine cancellation, and clean up transcoded temp files on partial album failure, cancellation, and dismiss from `Failure`/`Uploading`.
- **Close Group & Personal Tags:** Require `canOwnUserBan()` for Close Group, handle `targets.isEmpty()` cleanly, invoke `leaveRoomState.eventSink` on `Main`, isolate legacy personal tags per account on read, keep **View chats** from toggling off an active tag, preserve icons in rename preview, and add `verticalScroll` to `SyncMeTagManager`.

### Changed
- **CI/CD & repository engineering:** Upgrade `actions/checkout` (`v7.0.1`) and `actions/cache` (`v6.1.0`) to `node24` SHAs, cache full Gradle `modules-2` metadata in `android-candidate.yml` with `paths-ignore` for docs-only pushes, expand `android-pr.yml` unit test suites, add `concurrency` to `repository-checks.yml`, validate Fastlane 500-byte changelog limits and Markdown `#fragment` anchors (excluding code spans) in `check-repository.py`, and refresh docs (`SECURITY.md`, `docs/debug_proxying.md`, `docs/continuous_integration.md`, `docs/engineering/development.md`, `docs/installing_from_ci.md`, `full_description.txt`, `bug.yml`).

## [1.5.8] - Build 290 (2026-12-25)

### Added
- **Opt-in Custom Root CA support for self-hosted servers:** Import private X.509v3 Root and Intermediate CA certificates (`.crt`, `.pem`, `.cer`, `.der`, multi-CA PEM bundles, or pasted PEM text) directly inside SyncMe without installing an OS-wide Android user certificate. Long-lived private PKI lifetimes (such as 10–20 years) are fully supported while keeping system WebPKI validation, certificate expiry, `serverAuth` EKU, and Rust RFC 6125 SAN hostname verification strictly enforced.
- **Instant enable/disable toggle & hot-reloadable TLS:** Wire the opt-in CA repository through both the vendored `rustls-platform-verifier` JNI path (Matrix Rust SDK, Sliding Sync, E2EE, media, and native RTC) and a dynamic composite `X509TrustManager`/`SSLSocketFactory` for `OkHttpClient` (and custom self-hosted updater builds). Toggling trust off or removing a CA updates trust snapshots immediately and calls `connectionPool.evictAll()` to close active keep-alive TLS sockets without restarting the app.
- **Pre-login & Settings management UI:** Access the shared Custom Root CA manager from both **App Settings → Custom Root CA** and the **Welcome / Account Provider** login screens, with an explicit master Enable/Disable switch, preview confirmation dialog, Root/Intermediate/Expired badges, copyable `SHA-256` fingerprints, and one-tap or bulk removal.
- **Strict CA validation & hardened local storage:** Reject private keys, malformed payloads, oversized inputs (>256 KB or >32 certificates), non-CA leaf certificates missing `BasicConstraints: CA:TRUE`, CA certificates with `KeyUsage` missing `keyCertSign`, expired/not-yet-valid certificates, weak RSA (<2048-bit) or SHA-1/MD5 signatures, and tampered self-signatures. Store DER files atomically in app-private internal storage with owner-only permissions and SHA-256 integrity checks on reload (excluded from Android backups).

### Changed
- **CI test coverage:** Run `:libraries:network:testDebugUnitTest` (including real local HTTPS `OkHttpClient` hot-reload and connection-eviction tests) alongside `:libraries:rustls-tls:testDebugUnitTest` on every pull request.

## [1.5.7] - Build 289 (2026-12-22)

### Fixed
- **Stationary user-list presence updates across Home, People, Search, and Start Chat:** Make `observePresence` lifecycle-aware inside Appyx `Node.launchMolecule` hosts so stashed screens release stale registrations immediately and revalidate visible users as soon as the screen returns, without requiring a scroll gesture.
- **Visible-range tracking & DM activity nudges:** Ignore empty transient `LazyListState` layout frames in `OnVisibleRangeChangeEffect`, pad and clamp `RoomListPresenter` visible ranges across banners and filter switches, fall back to `inviter.userId` for DM invites without heroes, track initial visible rows in `RoomMemberListPresenter` (joined and invited), and call `MatrixClient.refreshPresence` when Sliding Sync reports new activity in a visible DM whose peer is not currently `Online`.
- **Activity-adaptive priority polling & jitter-free caching:** Decouple `MEDIUM` polling intervals from `LOW` background group-member samples, tighten active foreground cadence (`HIGH` 6 s, `MEDIUM` 8/12/20 s, `LOW` 90 s) while relaxing intervals by 2.5× after 3 minutes of inactivity and waking immediately on renewed user interaction, generalize immediate fetch to any priority upgrade, and coalesce `UserPresence.Offline` timestamp jitter below 30 seconds to avoid unnecessary list recompositions.
- **Activity recreation foreground race:** Track started `Activity` instances in `SyncMeAppVisibility` so overlapping `NewActivity.onStart()` → `OldActivity.onStop()` transitions never flip foreground state to `false` while an `Activity` remains visible.
- **Consistent presence indicators:** Wire `observePresence` into `RoomListSearchPresenter`, `GlobalSearchPresenter`/`GlobalSearchView`, `DefaultUserListPresenter`, `StartChatView`, `UserListView`, and `CheckableUserRowData.Resolved`.

## [1.5.6] - Build 288 (2026-12-15)

### Changed
- **Presence accuracy, caching, and battery optimization:** Replace uniform polling with `HIGH`/`MEDIUM`/`LOW` priority tiers (preserving caller order without alphabetical bias), retain fresh cached states across transient HTTP/429 glitches and brief background transitions (`stale-while-revalidate`), detect local foreground inactivity to publish `unavailable` (Away) and honor `sharePresence` opt-out (`offline`), map sustained idle server responses to `Away`, retry once on HTTP 401 after token refresh, reuse the shared `OkHttpClient` TLS/proxy configuration, and format minute-level last-seen labels via Android plural resources with a live 1-minute ticker.
- **Group closure safety (`Close group for everyone`):** Require a complete `Ready` member snapshot (loading full membership even in rooms above 128 members for moderators), run bans in `sessionCoroutineScope` so screen departure cannot abort mid-operation, report structured partial failures without leaking raw exception text, and only leave once all moderatable members are banned.
- **In-app updater reliability:** Move `SharedPreferences` and `PackageManager` initialization off the main thread, coordinate `task` and `downloadId` thread-safely, throttle automatic foreground checks to 6 hours with `ETag`/`If-None-Match` (`304`) caching, parse predeclared `versionCode` from GitHub Release notes, allow redirects to custom `SYNCME_UPDATE_APK_PREFIX` hosts, preserve `acknowledged_prompt` across download/verify failures while acknowledging installs only after launcher start, and clean up obsolete APKs.
- **Per-account personal tags & localization:** Isolate custom room tags and active tag selections per `SessionId` (migrating legacy tags once to the first active account), enforce the 3-tag limit atomically with unified 20-code-point emoji-safe truncation, localize SyncMe tag-manager and group-closure strings, and fix multi-item gallery upload progress calculation in `TimelinePresenter`.
- **Diagnostics, TLS, formatter performance, and CI:** Isolate opt-in TLS/reset native Rust traces outside `cache/logs` so Rageshake reports never include them while restoring default upstream logging when diagnostics are off, evaluate stapled OCSP responses strictly offline, cache `PersianDateFormatter` calendars per thread and day, clean up unused `rustls-platform-verifier` build configuration, enforce monotonic `versionCodeBase` in `check-repository.py`, and expand PR CI to run `matrixui`, `preferences:impl`, `roomdetails:impl`, and `messages:impl` test suites.

## [1.5.5] - Build 287 (2026-12-08)

### Changed
- **Direct GitHub Releases updater:** Query the official `DrEsmaily/SyncMe` latest stable GitHub Release directly with verified SHA-256 digest, asset size, package identity, monotonic `versionCode`, signing-certificate verification, and resumable `objects.githubusercontent.com` CDN transfers (no custom update server hardcoded in public builds).
- **Unified package identity:** Standardize base Android `applicationId` on `io.syncme.app` (`io.syncme.app.syncmerelease` for production releases; requires a one-time clean install when migrating from an earlier package identifier).
- **Diagnostics security & lifecycle hardening:** Authorize `MainActivity` diagnostic dialogs via single-use 256-bit `SecureRandom` in-process capability tokens and guard `AlertDialog` presentation against destroyed/finishing Activity states.
- **Branding & architectural consistency:** Align `ApplicationConfig` (`SyncMe`), cobalt notification accent (`#FF1D4ED8`), Gradle root project naming (`SyncMe`), Fastlane metadata, AGPLv3 file headers, and full architectural/unit test verification in CI.

## [1.5.4] - Build 286 (2026-12-08)

### Added
- **Personal conversation tags:** Create, rename, assign, and filter conversations by up to three personal tags without altering Matrix room state or history.
- **In-chat upload progress:** Real-time percentage, transferred byte count, cancellation, and progress bar bound per `TransactionId` inside outgoing media bubbles.
- **Media album composition:** Multi-item photo/video selection with ordering, shared captions, quality selection, and aspect-ratio-aware album rows.
- **Shared presence and last-seen indicators:** Consistent Online, Away (`unavailable`), and bounded last-seen status across direct chats, profiles, People search, and group member counts.
- **Persian calendar and bidirectional RTL layout:** Selectable Jalali (Solar Hijri) date formatting and mixed-direction RTL/LTR layout handling across previews, bubbles, replies, captions, and reaction rows.
- **Verified GitHub Releases updater:** Resumable HTTPS update downloads from GitHub Releases with strict size, SHA-256, package identity, monotonic `versionCode`, and signing-certificate verification prior to launching the Android package installer.
- **Opt-in field diagnostics:** Bounded startup, SSL/TLS, and decryption diagnostics (disabled by default, omitting message plaintext, credentials, and keys).

### Changed
- **Offline Android TLS verification:** Checked-in `rustls-platform-verifier` Android module retaining system CA trust, expiry, EKU, and Rust hostname verification while omitting synchronous JNI OCSP/CRL network lookups.
- **Identity reset completion:** Follow Matrix Rust SDK authentication result directly without blocking on independent key-backup activation state.
- **Push registration resilience:** Reject blank cached/emitted Firebase tokens and bound token wait duration cleanly.
- **Visual identity:** SyncMe cobalt color palette, launcher and welcome artwork, and contrast-verified message bubble timestamps across Light, Dark, and Black themes.

---

## Earlier Milestones

- **1.1.0 (Build 255):** Added hour-level and multi-month/year elapsed last-seen formatting with boundary unit tests ([notes](docs/syncme/build-255-last-seen.md)).
- **Build 257:** Timeline scroll-anchor stabilization, immediate PNG/JPEG avatar decoding, and 5 GiB media cache budget ([notes](docs/syncme/build-257-combined-fixes.md)).
- **1.0.0 (Build 254) and earlier fork history:** Cumulative foundation notes in [docs/syncme/cumulative-release-notes.md](docs/syncme/cumulative-release-notes.md) and root-cause analyses in [docs/syncme/root-cause-review.md](docs/syncme/root-cause-review.md) and [docs/syncme/presence-review.md](docs/syncme/presence-review.md).
