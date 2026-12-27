# Nova

An unofficial Viber client for Android, written from scratch in Kotlin and Jetpack Compose.

Nova signs in to a normal Viber account and talks to the same servers as the official app, so you can message and call anyone who uses Viber.

## What it does

- Chats and groups with replies, edits, reactions, mentions, polls and disappearing messages
- Photos, videos, round video messages, voice messages, files, stickers and GIFs
- Voice and video calls, one to one and in groups
- Link previews, and YouTube, TikTok, Spotify and a few other players right in the chat
- Read receipts, typing and online status, each with its own switch, plus an invisible mode
- App lock and screenshot blocking; trackers are cut from links and location data from sent files
- Direct share targets, search, chat export, archive and linked devices

There is no push service behind it. Nova keeps its own connection open in the background, and Settings > Connection shows what that connection is doing.

## Install

Get the APK from [Releases](../../releases) and open it on the phone. Needs Android 8.0 or newer.

## Signing in

- **QR code.** Nova shows a code, and Viber on your other phone scans it under More > QR code scanner. Nova then counts as a linked computer, and Viber on the other phone stays signed in.
- **Phone number**, with a code by SMS or call. A number can be active on one phone at a time, same as with the official app, so Viber is signed out on the phone that had it before.
- **Session file**, exported from another Nova install.

## Building

JDK 17 or newer and the Android SDK 35:

```
./gradlew :app:assembleRelease
./gradlew :protocol:test :app:testDebugUnitTest
```

Release builds use the debug key unless `nova.keystore`, `nova.keystorePassword`, `nova.keyAlias` and `nova.keyPassword` are set in `~/.gradle/gradle.properties`.

`protocol` is plain Kotlin without Android: wire format, encryption, sign-in and the connection. `app` has the database, the background services and the UI. [docs/DESIGN.md](docs/DESIGN.md) explains how the two fit together.

## Disclaimer

Nova is not made, endorsed or supported by Viber or Rakuten. An unofficial client may go against Viber's terms of service, so use it at your own risk.

## License

MIT, see [LICENSE](LICENSE).
