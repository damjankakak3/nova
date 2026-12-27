# Compared with the development client

What `viber-client-code` could do, and where it is in Nova. "Live" means tried against the real server.

| Feature | Nova | Live |
|---|---|---|
| Text, replies, forwards, mentions, edits, deleting for everyone | conversation | yes |
| Bold, italic, struck and monospaced text, which the development client lacked | conversation | yes |
| Viber's six reactions, purple heart first; every other emoji | message menu, double tap | yes |
| Stickers: receiving, sending the seven free packs, recent ones | composer | yes |
| Polls: making, voting, options that arrive separately | attachment sheet | all but receiving one |
| Links with previews, in all three forms the official apps use | conversation | receiving |
| Playing videos and music of well-known sites, which the development client lacked | conversation | |
| Photos, videos, GIFs, files, voice and video messages | attachment sheet, composer | sent: photo, video, voice; received: all |
| Location, contact cards | attachment sheet | location, receiving |
| Saving files to the phone, sharing them | message menu, viewer | saving |
| Stopping an upload or download, sending again | conversation | uploads |
| Finding a person by number, inviting by SMS | contacts | yes |
| Message info: sent, delivered, read, seen by | message menu | sent, delivered, read |
| Groups: making, renaming, members, roles, joining by link | chat info, new group | all but joining |
| Disappearing messages | chat info | receiving a change |
| Voice and video calls, group calls, adding people | call screen | yes |
| Delay and quality of a call | call screen | |
| Video player with zoom, seeking, skipping, speed, sound and full screen | viewer | yes |
| Swapping the two pictures of a video call, moving the small one into any corner | call screen | |
| Server choice, reconnecting, state of the connection | settings, connection | yes |
| Safety numbers, repairing broken sessions, asking for a message again | encryption, automatic | yes |
| Invisible mode; links without trackers, files without the place they were made at | settings, privacy; automatic | yes |
| Sharing from other apps, straight to a person or group | share sheet of Android | yes |
| Linked devices | settings | |
| Backup into an encrypted file, moving to another phone, which the development client lacked | settings, storage; sign-in | yes |
| Messages that cannot be decrypted keep their place until they are sent again, also new | conversation | yes |
| Sign-in by phone number or session file | sign-in | yes |
| Linking to another phone by QR code, which stays signed in | sign-in; chats, sign in again | yes, except keeping the chats |

Left out on purpose: the diagnostics card and call statistics, which were tools for development, and the hook
for a GIF search, which never had a service behind it. GIFs come from the gallery or the keyboard.

Not possible, or not known how: making invite links, uploading a group picture, changing the own name or photo, unlinking a device, playing the old Speex voice messages.

Invite links: the server refuses message 487 for an encrypted group with status 6, whether it carries the real name or
none, and the development client sent the same. The official app asks for the group's details on status 6 and tries again
with a text from them. Its native library probably adds the group's key in the two fields that were sent empty.
