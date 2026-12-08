# Authentication

Sign-in capabilities depend on the selected Matrix homeserver. SyncMe uses the Matrix SDK authentication flow; the Android app handles the user interaction and incoming callback. For client boundaries, start with [Architecture](engineering/architecture.md).

Use a dedicated test identity for login and recovery tests. Do not copy real authorization URLs, state values, access tokens, or recovery material into issues, logs, screenshots, or fixtures.
