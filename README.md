# SyncMe for Android

**An Android Matrix messenger built for everyday conversations.** SyncMe makes conversations easier to organize, media transfers easier to follow, and the interface easier to use in Persian and other right-to-left languages. It is an independent fork of Element X Android, maintained by DrEsmaily.

[Releases](https://github.com/DrEsmaily/Syncme/releases) · [Changelog](CHANGELOG.md) · [Architecture](docs/engineering/architecture.md) · [Documentation](docs/README.md) · [Release process](docs/engineering/release-process.md) · [Issues](https://github.com/DrEsmaily/Syncme/issues)

## Install or update

Download the signed ARM64 APK and its SHA-256 checksum from the [latest stable release](https://github.com/DrEsmaily/Syncme/releases/latest). It requires Android 7.0 or later. See [installation and signature guidance](docs/install_from_github_release.md). A GitHub Actions build is not an official update. If SyncMe is already installed, **do not uninstall it** to resolve a signature or update error; uninstalling removes the app's local data.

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
| **Onboarding, settings, and group management** | A focused sign-in flow, simplified entry points, consistent settings touch targets, and a dedicated update screen in App settings. Group managers have an explicit confirmation step for closing a group; actions remain subject to Matrix permissions. |
| **Encryption recovery** | Identity reset follows the SDK result across authentication flows instead of waiting for key backup to become enabled. Retries and superseded attempts are handled separately; completing reset does not force key backup on. |
| **Connectivity and push registration** | The Android TLS verifier retains platform trust and hostname checks while avoiding online OCSP/CRL lookups, an explicit revocation-checking trade-off. Push registration rejects blank Firebase tokens and bounds the wait for a usable one. |
| **Verified in-app updates** | Check the latest stable GitHub Release directly, resume interrupted downloads, and verify file size, SHA-256, app identity, monotonic `versionCode`, and signing certificate before offering installation. No custom update host is hardcoded in public source. |
| **Opt-in diagnostics** | Version-menu access to bounded startup, TLS, and decryption diagnostics for investigating field reports. Decryption reports omit message content, credentials, and encryption keys. |

See [subsystem notes](docs/engineering/subsystems.md) for implementation and verification references, the [engineering review](docs/syncme/root-cause-review.md) for network and recovery trade-offs, and the [release process](docs/engineering/release-process.md) for distribution controls.

## Screenshots

| Organize chats | Follow an upload | See who is available |
| --- | --- | --- |
| <img src="docs/syncme/images/home-tags.jpg" width="210" alt="Conversation list filtered by a personal tag" /> | <img src="docs/syncme/images/upload-progress.jpg" width="210" alt="An outgoing attachment with a progress bar and transferred bytes" /> | <img src="docs/syncme/images/home-presence.jpg" width="210" alt="Conversation list showing Online and Away presence" /> |

## Engineering

Built with Kotlin, Jetpack Compose and the Matrix Rust SDK. The [subsystem notes](docs/engineering/subsystems.md) explain how the timeline associates uploads with individual messages, how conversation filters are tested, and why Persian calendar calculations and RTL layout need separate verification.

To build the open-source debug variant, install JDK 21, Android SDK Platform 37.0 and Build Tools 37.0.0, then run:

```sh
./gradlew :app:assembleGplayDebug
```

See the [developer guide](docs/engineering/development.md) for tests and branch conventions. Debug builds are for development, not customer updates.

## License and credits

SyncMe is free and open-source software distributed under the terms of the **GNU Affero General Public License v3.0** (see [LICENSE](LICENSE)). Original upstream work from Element X Android and the Matrix ecosystem retains its respective copyright notices and file headers; SyncMe additions and modifications by DrEsmaily are licensed under `AGPL-3.0-or-later`. See [AUTHORS.md](AUTHORS.md) and the notices in individual source files for contributor credits.
