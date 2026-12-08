# Android architecture

SyncMe is a modular Kotlin application based on Element X Android. The application assembles feature and service modules; UI state and domain behavior remain in the corresponding modules rather than in the application entry point.

| Layer | Responsibility |
| --- | --- |
| [Application](../../app) and [configuration](../../appconfig) | Android entry point, app identity, build variants and composition. |
| [Features](../../features) | Conversation list, messaging, settings and other user flows. |
| [Libraries](../../libraries) | Matrix integration, media, UI primitives, date formatting and shared foundations. |
| [Services](../../services) | Shared services that connect application features. |
| [Tests](../../tests) | Shared test infrastructure and architectural checks. |

## Data flow and validation

The Matrix Rust SDK supplies timeline and send-queue state through the Android Matrix integration. The messaging presenter associates upload state with its transaction ID so simultaneous uploads remain separate. Conversation filters belong to the home feature; localized date calculation belongs to the date formatter rather than the UI. See [subsystems and verification](subsystems.md) for implementation and regression-test references.

## Change boundaries

Keep platform, SDK and UI behavior separate. Changes involving app identity, encryption, room state, media delivery or the updater require a written compatibility assessment and explicit verification. Record the decision, tradeoffs and reversal plan in the pull request or a linked design document.
