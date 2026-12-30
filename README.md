# SyncMe for Android

**An Android Matrix messenger built for everyday conversations.** SyncMe makes conversations easier to organize, media transfers easier to follow, and the interface easier to use in right-to-left languages. It is an independent fork of Element X Android, maintained by DrEsmaily.

[Releases](https://github.com/DrEsmaily/SyncMe/releases) · [Changelog](CHANGELOG.md) · [Architecture](docs/engineering/architecture.md) · [Documentation](docs/README.md) · [Release process](docs/engineering/release-process.md) · [Issues](https://github.com/DrEsmaily/SyncMe/issues)

## Install or update

Download the signed ARM64 APK and its SHA-256 checksum from the [latest stable release](https://github.com/DrEsmaily/SyncMe/releases/latest). It requires Android 7.0 or later. See [installation and signature guidance](docs/install_from_github_release.md). A GitHub Actions build is not an official update. If SyncMe is already installed, **do not uninstall it** to resolve a signature or update error; uninstalling removes the app's local data.

## What SyncMe changes

The table describes additions and adaptations in this SyncMe source compared with the Element X Android baseline used by the fork. Matrix synchronization, encryption, room and account support, and the underlying media transport are inherited foundations. Server-dependent features reflect the homeserver's capabilities and permissions.

| Area | SyncMe changes |
| --- | --- |
| **Home and chat organization** | Create, rename, assign, and filter by up to three personal tags without changing room membership or history. Tag assignments and the selected filter survive restarts. The conversation list uses a floating new-chat action and a simplified filter and navigation layout. |
| **Presence and last seen** | Shared Online, Away, and approximate last-seen information across direct chats, profiles, and People. Group headers show online-member counts and qualify incomplete results as “at least” rather than presenting them as exact. |
| **Media composition** | Select and order photos and videos, add one caption, and choose a quality setting or send originals. Mixed media albums size rows by aspect ratio and let users open individual items directly. |
| **Upload and retry** | See real percentage, transferred bytes, and a progress bar inside the outgoing bubble. Progress follows the SDK send queue; pending sends can be cancelled, and failed sends retain edited originals for retry. |
| **Receipts, unread state, and reactions** | Open a message's **Seen by** view with reactions next to each reader. Reader avatars follow the latest relevant read position. Automatic acknowledgements follow the active chat and visible event, handle retry, and respect thread boundaries and receipt preferences. |
| **Timeline navigation** | Opening a conversation does not wait for a synchronous room lookup on the tap path. Incoming messages preserve whether the user was following the live end or reading history. Unread navigation and return-to-latest controls are separate. |
| **Persian calendar and RTL** | A selectable Persian calendar and bidirectional layout handling for conversation previews, media captions, replies, timestamps, and reaction placement. Mixed-direction content is handled separately from the direction of the surrounding message bubble. |
| **Visual design and accessibility** | SyncMe launcher artwork, welcome screen, cobalt accents, and revised conversation and settings surfaces. Messages distinguish sent and received bubbles across Light, Dark and Black themes; standard bubble timestamp colors are tested for contrast. |
| **Onboarding, settings, and group management** | A focused sign-in flow, simplified entry points, consistent settings touch targets, Custom Root CA management from both pre-login screens and App settings, Change password under **Settings → Moderation & safety → Account** (native Matrix UIAA plus OIDC/MAS fallback), and a dedicated update screen in App settings. Group managers have an explicit confirmation step for closing a group; actions remain subject to Matrix permissions. |
| **Encryption recovery** | Identity reset follows the SDK result across authentication flows instead of waiting for key backup to become enabled. Retries and superseded attempts are handled separately; completing reset does not force key backup on. |
| **Custom Root CA (private PKI)** | Opt-in, toggleable support for private X.509v3 Root and Intermediate CAs (including 10–20+ year self-hosted PKI) via `.crt`/`.pem`/`.cer`/`.der` import or PEM paste, without installing an OS-wide Android user certificate. Changes apply immediately across both `rustls` and `OkHttp` and evict active keep-alive sockets when disabled or removed, while keeping WebPKI defaults, expiry, `serverAuth` EKU, and RFC 6125 SAN checks enforced. |
| **Offline voice-to-text** | Built-in, 100% offline Persian and English (`en-fa`) transcription for voice messages powered by the bundled `Apache-2.0` TinyASR engine and models, with automatic language detection, live streaming reveal, RTL/LTR layout, one-tap copy, per-account caching cleared on logout, and zero idle model RAM. |
| **Connectivity and push registration** | The Android TLS verifier retains platform trust and hostname checks while avoiding online OCSP/CRL lookups, an explicit revocation-checking trade-off. Push registration rejects blank Firebase tokens and bounds the wait for a usable one. |
| **Verified in-app updates** | Check the latest stable GitHub Release directly, resume interrupted downloads, and verify file size, SHA-256, app identity, monotonic `versionCode`, and signing certificate before offering installation. No custom update host is hardcoded in public source. |
| **Opt-in diagnostics** | Version-menu access to bounded startup, TLS, and decryption diagnostics for investigating field reports. Decryption reports omit message content, credentials, and encryption keys. |

See [subsystem notes](docs/engineering/subsystems.md) for implementation and verification references, the [engineering review](docs/syncme/root-cause-review.md) for network and recovery trade-offs, and the [release process](docs/engineering/release-process.md) for distribution controls.

## Self-hosted private PKI (Custom Root CA)

SyncMe supports private 10–20+ year Root and Intermediate Certificate Authorities as a completely optional feature—off by default—so self-hosted Matrix homeservers do not require Let's Encrypt or an OS-wide Android user certificate.

- **Where to manage:** Before first sign-in, tap **Private server certificate (Custom CA)** on the Welcome or Account Provider screens. After signing in, open **Settings → Custom Root CA**. Use the **Enable custom CA trust** switch to enable or pause custom trust anytime without deleting saved certificates, preview and copy `SHA-256` fingerprints, and remove individual or all certificates immediately.
- **Certificate requirements:** Root and Intermediate CAs must be X.509v3 with `BasicConstraints: CA:TRUE` (and `keyCertSign` when `KeyUsage` is present), RSA ≥ 2048 or ECDSA P-256+, and SHA-256 or stronger signatures. Server leaf certificates signed by your CA must include `Subject Alternative Name (SAN)` matching the homeserver domain or IP and `ExtendedKeyUsage = serverAuth`. For long-lived private Root CAs, adding `nameConstraints = critical, permitted;DNS:example.com, permitted;DNS:.example.com` is recommended to cryptographically scope the CA to your own domain.
- **Scope boundaries:** Direct Matrix, media, presence, and native RTC connections honor SyncMe's Custom Root CA store. External browser tabs (Chrome Custom Tabs for web SSO) and Android WebView continue to use Android's system trust store. Official GitHub Release update checks remain strictly isolated on system WebPKI CAs and pinned APK signing certificates.

## Offline voice-to-text (TinyASR)

SyncMe bundles the pure-Rust [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) engine and verified `TelegramMessenger/TinyASR` models (`en-fa.tzf`, `silero_vad.onnx`, `tinylid.bin`, and `tinypar.tpar`) directly inside the ARM64 APK for 100% offline transcription.

- **How to use:** Tap the `→A` button beside any voice message (DMs, groups, channels, encrypted rooms, and threads) to reveal a live-streaming transcript with automatic Persian/English (`FA`/`EN`) detection, RTL/LTR layout, one-tap copy, and collapse/expand toggle. Regular audio file attachments are unaffected.
- **Privacy & memory hygiene:** Audio never leaves the device. Cached transcripts are scoped per account and wiped on logout. Models are extracted into app-private storage on first use and unloaded automatically after 60 seconds idle or on Android memory-trim signals.

## Screenshots

| Organize chats | Follow an upload | See who is available |
| --- | --- | --- |
| <img src="docs/syncme/images/home-tags.jpg" width="210" alt="Conversation list filtered by a personal tag" /> | <img src="docs/syncme/images/upload-progress.jpg" width="210" alt="An outgoing attachment with a progress bar and transferred bytes" /> | <img src="docs/syncme/images/home-presence.jpg" width="210" alt="Conversation list showing Online and Away presence" /> |

## Engineering

Built with Kotlin, Jetpack Compose and the Matrix Rust SDK. The [subsystem notes](docs/engineering/subsystems.md) explain how the timeline associates uploads with individual messages, how conversation filters are tested, and why Persian calendar calculations and RTL layout need separate verification.

To build the open-source debug variant, install JDK 21, Android SDK Platform 37.0, Build Tools 37.0.0, NDK 28.2.13676358, and the Rust `aarch64-linux-android` target, then run:

```sh
./gradlew :app:assembleGplayDebug
```

See the [developer guide](docs/engineering/development.md) for tests and branch conventions. Debug builds are for development, not customer updates.

## License and credits

SyncMe is free and open-source software distributed under the terms of the **GNU Affero General Public License v3.0** (see [LICENSE](LICENSE)). Original upstream work from Element X Android and the Matrix ecosystem retains its respective copyright notices and file headers; SyncMe additions and modifications by DrEsmaily are licensed under `AGPL-3.0-or-later`. Bundled offline speech recognition uses [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) and [`TelegramMessenger/TinyASR`](https://huggingface.co/TelegramMessenger/TinyASR) models under the **Apache License 2.0** (see [`third_party/tinyasr/LICENSE`](third_party/tinyasr/LICENSE)). See [AUTHORS.md](AUTHORS.md) and the notices in individual source files for contributor credits.
