# Nova

A Viber client for Android with its own interface, no ads and no tracking. It speaks Viber's own protocol,
so chats, groups and calls work with people who use the official app.

## Modules

`protocol` is plain Kotlin without Android. It knows the wire format, the login, the encryption and every
message Nova sends or reads. It keeps no state except the connection, and never touches storage.

`app` is the Android application: storage, the services that use the protocol, and the interface.

## Protocol module

| Package | Contents |
| --- | --- |
| `wire` | Byte order, strings, lists, `Frame` |
| `crypto` | X25519, Salsa20 and the message cipher |
| `transport` | Login, the encrypted channel, `ViberConnection` |
| `client` | `ViberClient`: stays connected, matches replies to requests, dispatches the rest |
| `e2e` | Pre-keys, peer sessions, group keys, encrypted messages |
| `chat` | Message contents and actions, reactions, deletion, receipts |
| `group`, `contact`, `device` | Group management, people and presence, linked devices |
| `media` | File encryption, upload and download |
| `call` | Call signalling, one to one and in groups |
| `account` | Phone number activation |

Outgoing messages are functions that return a `Frame`. Incoming messages are classes with a `TYPE` constant
and a `read(body)` function. They expose only fields the app uses and skip the rest with a short comment.
All JSON goes through kotlinx.serialization.

## App module

| Package | Contents |
| --- | --- |
| `data` | The Room database, one DAO per area |
| `account` | The stored account, sign-in, import |
| `engine` | Key exchange, receiving, the outbox, receipts |
| `chat`, `group`, `contact`, `media`, `call` | One service each, used by the interface |
| `connection` | Network changes, the keep-alive alarm, the connection's state in words |
| `notification` | Notifications and the background connection |
| `ui` | Compose screens, one package per screen with its view model |

`AppContainer` builds everything by hand. `AccountSession` holds what exists only while signed in.

The interface reads from the database through flows and calls services to change something. Services never
hold a copy of what the database knows.

## Decisions

- **The database is the truth.** An incoming message is decrypted, and the message and the advanced key state
  are stored in one transaction before it is acknowledged. If the process dies earlier, the server delivers
  it again; a duplicate is recognised by its token.
- **The outbox keeps finished packets.** Encrypting twice would use up another key step, so a packet is stored
  when it is made and the same bytes are sent again after a reconnect.
- **One handler per message type, run in order.** Work that waits for the server is launched separately.
- **Secrets.** The account's keys are encrypted with an Android Keystore key. The database lives in the app's
  private storage and is excluded from backups.
- **A call is a queue of steps.** The user, the server and WebRTC all act on a call at any time. Each action
  becomes a step, and a call works through its steps one after the other, so none of them needs a lock. Ending
  a call is visible at once, and the last step tells the server and frees the microphone and the camera.
- **Staying connected.** A foreground service holds the connection. A new network or the app coming to the front
  tries again at once, and an exact alarm every five minutes wakes a phone that dozes. The server asks for a sign of
  life only every ten minutes, but connections that quiet die without either side being told. Whatever arrives keeps
  the phone awake for a moment, and files and calls do until they are done. The state, the server, the delay and the
  last error are shown under Settings, Connection.
- **Media requests have sorted parameters.** The media server answers HTTP 425 to any other order.
- **One account per installation.**
