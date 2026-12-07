# Testing Vox together (checklist)

You need: two phones (Android and/or iPhone) with Vox installed, within a few metres, Bluetooth on, Vox open on screen on both.
For the relay test you need a third phone.

1. **Discovery** – Nearby tab: each phone shows the other as "online" within ~30 s. (Settings shows your ID; compare the fingerprint in person if you care.)
2. **Mesh chat** – Chats → "Mesh": a message sent on one phone appears on the other.
3. **Private chat** – Nearby → tap the person → send text. It shows "sending…", then "sent", then "delivered".
4. **Offline delivery** – walk the phone out of range (or turn Bluetooth off), send a message, come back: it should be delivered within ~30 s.
5. **Photo** – send a photo; the other side shows "Receiving photo… n%" then the picture.
6. **Voice note** – hold "Hold to talk", speak 2–5 s, release; the other side taps Play.
7. **Group** – Chats → New group, pick the people. Both get the group. Send messages. The owner opens Info and removes someone; that person no longer receives new messages.
8. **Call** – open a private chat, tap Call. The other phone shows Answer/Decline. Talk; check delay and clarity. Try with the phones 1 m, 5 m and 10 m apart.
9. **Relay** (3 phones) – put A and C out of each other's range with B in the middle; A's message should still reach C.
10. **Android ↔ iPhone** – repeat 1–8 across platforms.

## Testing over the internet (different places)

1. On both phones: Settings → Internet fallback. Turn it on, type the **same long passphrase**, leave the server as is, tap **Apply**.
2. Status should say **Connected** on both. Within ~30 s each phone lists the other under Nearby.
3. Repeat checks 2–8 above. Everything works the same; it just travels over the internet.
4. With the internet link on, Bluetooth still works. When you are together, both are used.

If something fails, note what you did, what each phone's Nearby/log status said, and send it over.
Unit tests (packet format, crypto, ADPCM, mesh routing, relay) run in GitHub Actions after each build.
