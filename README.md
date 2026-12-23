# Nova

A Viber client for Android, written from scratch in Kotlin.

- Chats and groups: replies, edits, reactions, mentions, forwarding, polls, disappearing messages
- Photos, videos, files, voice and video messages, stickers, GIFs, locations, contacts
- Voice and video calls, one-to-one and in groups
- Search, chat export, archive, linked devices, safety numbers
- Its own connection in the background instead of push messages, with its state always visible
- App lock, hidden notification contents, text size and spacing, storage and download settings
- No ads and no tracking

## Structure

| Module | Content |
| --- | --- |
| `protocol` | Wire format, encryption, sign-in and connection. Plain Kotlin without Android, tested on its own. |
| `app` | Database, services and the user interface in Jetpack Compose. |

[docs/DESIGN.md](docs/DESIGN.md) explains how the parts work together and why.

## Building

Needs JDK 17 or later and the Android SDK 35.

```
./gradlew :app:assembleRelease
./gradlew :protocol:test :app:testDebugUnitTest
```

A release is signed with the debug key unless `nova.keystore`, `nova.keystorePassword`, `nova.keyAlias` and
`nova.keyPassword` are set in `~/.gradle/gradle.properties`.

## Signing in

Register the phone number with a code by SMS or call, or import a session file that another installation of Nova
exported. A number can be signed in on one phone at a time, as in the official app.

Nova is not made or supported by Viber.
