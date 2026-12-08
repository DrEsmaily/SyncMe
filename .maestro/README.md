# Maestro Android flows

This directory contains inherited Android UI test flows. They are not run by the default SyncMe pull-request workflow. Start from the [developer setup](../docs/engineering/development.md), install a debug build on an emulator, and inspect [the flow entry point](allTests.yaml) before running tests.

Use a dedicated test homeserver account and an isolated room. Some flows send messages or modify rooms. Do not use a production account or commit fixture credentials. Set the application ID to the installed debug APK and supply only the test variables required by the selected flow.
