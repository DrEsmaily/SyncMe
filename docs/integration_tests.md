# Android integration tests

See [Developer setup](engineering/development.md) for the debug build and verification commands. Connected tests require a booted emulator or test device and are separate from the required repository metadata check.

The [push-store implementation](../libraries/pushstore/impl) contains Android instrumentation tests. Its connected test task is:

```sh
./gradlew :libraries:pushstore:impl:connectedDebugAndroidTest
```

For manual end-to-end testing against a homeserver, use dedicated accounts and isolated rooms. Record whether encryption, recovery, receiving notifications and media transfer were verified; an app launching does not validate those behaviors.
