# Changelog

All notable changes to **SyncMe for Android** are documented in this file.
Official signed ARM64 packages and exact build-source archives are published on [GitHub Releases](https://github.com/DrEsmaily/SyncMe/releases).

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
