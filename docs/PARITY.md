# Compared with the development client

What `viber-client-code` could do, and where it is in Nova. "Live" means tried against the real server.

| Feature | Nova | Live |
|---|---|---|
| Text, replies, forwards, mentions, edits, deleting for everyone | conversation | text |
| Viber's six reactions, purple heart first; every other emoji | message menu, double tap | yes |
| Stickers: receiving, sending the seven free packs, recent ones | composer | yes |
| Polls: making, voting, options that arrive separately | attachment sheet | sending |
| Links with previews, in all three forms the official apps use | conversation | |
| Photos, videos, GIFs, files, voice and video messages | attachment sheet, composer | |
| Location, contact cards | attachment sheet | |
| Saving files to the phone, sharing them | message menu, viewer | |
| Message info: sent, delivered, read, seen by | message menu | |
| Groups: making, renaming, members, roles, invite links, joining | chat info, new group | reading |
| Disappearing messages | chat info | |
| Voice and video calls, group calls, adding people | call screen | |
| Server choice, reconnecting, state of the connection | settings, connection | yes |
| Safety numbers, repairing broken sessions, asking for a message again | encryption, automatic | yes |
| Linked devices | settings | |
| Sign-in by phone number or session file | sign-in | session file |

Left out on purpose: the diagnostics card and call statistics, which were tools for development, and the hook
for a GIF search, which never had a service behind it. GIFs come from the gallery or the keyboard.

Not possible, or not known how: uploading a group picture, unlinking a device, playing the old Speex voice messages.
