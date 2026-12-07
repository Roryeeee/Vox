# How to test Vox

## What the Warhammer words mean

| In the app | Plain meaning |
|---|---|
| **Vox Channels** | The chat list (home screen) |
| **Open Vox-Net** | Public chat: everyone nearby can read it |
| **Auspex** | The "Nearby" tab: the people your phone has found |
| **Cogitator Rites** | Settings |
| **Designation** | Your nickname. **Inscribe** = save it |
| **Vox ident** | Your ID (a code that identifies your phone) |
| **Gene-seal** | Your fingerprint: compare it with a friend in person to be sure it is really them |
| **Muster a squad** | Create a group chat. **Commander** = the group's owner |
| **Squad roster** | Group info. **Excommunicate** = remove someone from the group |
| **Transmit** | Send |
| **Pict** | Send a photo |
| **Hold to Vox** | Hold the button and talk to record a voice note (release to send) |
| **Vox-clip** | A voice note |
| **Vox-Link** | Voice call. **Open link** = answer, **Sever link** = hang up, **Decline** = reject |
| **Vox-Horn** | Speakerphone |
| **Astropathic Relay** | The internet fallback |
| **Cipher litany** | The shared passphrase for the internet fallback |
| **Relay shrine** | The server address for the internet fallback. **Bind relay** = apply |
| **Exterminatus** | Erase everything (identity, chats, files) and close the app |
| **ONLINE / NO RETURN** | Contact is in range / not heard from recently |

**Message status:** `TRANSMITTING…` = sending · `SENT +` = left your phone · tick + `RECEIVED ++` = the other phone confirmed it · `SIGNAL LOST` = failed.

## Before you start
1. Install the Android APK from the **Android** GitHub Actions run, and the IPA from **iOS (unsigned IPA)**, sideloaded (see `docs/setup.md`).
2. Turn **Bluetooth on** (no need to turn Wi-Fi off). Open Vox and **allow** the permissions it asks for (Bluetooth, microphone, notifications).
3. **Keep Vox open on the screen** for tests. (iPhones hide the app from other phones once it is in the background.)

## Test 0: one phone alone (2 minutes)
- You should see the green screen warm up and the eagle spin, with text typing at the bottom. Tap to skip.
- You land on **Vox Channels**. Tap through the three tabs: Channels, **Auspex**, **Rites**.
- In **Rites**, change your **Designation** and tap **Inscribe**.
- If anything looks broken here (crashes, missing fonts, white screen), stop and send me a screenshot.

## Test 1: two phones in the same room (Bluetooth)
Keep them 1–3 m apart.
1. **Find each other:** open **Auspex**. Within about 30 seconds each phone lists the other as **ONLINE**.
2. **Public chat:** Channels → **Open Vox-Net**. Type something, tap **Transmit**. The other phone should show it.
3. **Private chat:** Auspex → tap the other person → send a message. Watch it go `TRANSMITTING…` → `SENT +` → `RECEIVED ++`.
4. **Delivery later:** on phone B turn Bluetooth off. On A send a message (stays at `SENT +` or `TRANSMITTING…`). Turn B's Bluetooth on: within about 30 seconds it should arrive and A shows `RECEIVED ++`.
5. **Photo:** tap **Pict**, choose a picture. The other phone shows "RECEIVING PICT… n%" and then a green-tinted photo.
6. **Voice note:** hold **Hold to Vox** for 2–5 seconds, release. The other phone taps ▶.
7. **Squad:** Channels → **+ Muster a squad**, name it, tick the other person, **Muster**. Both phones get the squad; send messages in it. The commander opens **Roster** and uses **Excommunicate**; after that the removed phone must not receive new messages.
8. **Call:** open the private chat, tap **Vox-Link**. The other phone shows **Open link**. Talk, try **Vox-Horn**, then **Sever link**.
   Note how clear it sounds and how long the delay is. It sounds like a phone line; that is expected.

## Test 2: different places (internet)
On **both** phones: **Rites → Astropathic Relay**: switch it on, type the **same long Cipher litany** (for example four random words), leave the shrine as it is, tap **Bind relay**.
- Status should read **RELAY: CONNECTED** on both.
- Within about 30 seconds each phone lists the other in **Auspex**. Repeat steps 2, 3, 5, 6, 7 and 8 of Test 1.

## Test 3: three phones in a line (relay)
Place phones A and C so they cannot reach each other directly (different rooms or far apart), with B in the middle within range of both. A message from A to C should still arrive, passing through B.

## Android ↔ iPhone
Repeat Tests 1 and 2 with one Android and one iPhone. This is the most likely place for surprises.

## If something fails, tell me
- Which test and step, and what you expected.
- What each phone shows in **Auspex** (the status line at the top) and in **Rites → Relay**.
- Which phone models (Android version / iOS version).
- The first error line if a GitHub build failed.
