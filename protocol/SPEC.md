# Vox Wire Protocol — v0.2

Android and iOS MUST produce and parse byte-identical data. Multi-byte integers are **big-endian**.
`MAX_PACKET = 182` bytes: every packet written to Bluetooth is at most this long (fits the default 185-byte ATT MTU).

## 1. BLE transport

| Item | Value |
|---|---|
| Service UUID | `72f7ffbb-278a-4bba-b0f1-66d9528c3583` |
| Characteristic UUID | `a2e356d5-51a1-438b-bbfb-0187f102f388` (write-without-response + notify) |
| Roles | every phone is both peripheral (advertises, GATT server) and central (scans, GATT client) |
| Framing | one Vox packet per GATT write/notify |
| Duplicate links | two phones usually connect both ways. After the first ANNOUNCE on a link, the pair keeps only the link where the **lower peer ID is the central**; the other is "redundant" (not used for sending) and its central side disconnects. |

## 2. Packet

```
ver(1)=1  type(1)  ttl(1)  flags(1)  timestamp_ms(8)  sender(8)  [recipient(8)]  payload_len(2)  payload  [signature(64)]
flags: bit0 HAS_RECIPIENT, bit1 HAS_SIGNATURE
```
- `sender` = first 8 bytes of SHA-256(sender's X25519 public key).
- `timestamp_ms` is strictly increasing per sender (`max(now, last+1)`).
- Signature: Ed25519 over the packet bytes up to the end of the payload, with `ttl` set to 0 and the SIGNED flag set.
- **Dedupe key** = sender ‖ timestamp ‖ type ‖ first 6 payload bytes. Seen keys are remembered (cap 8000).
- Relay: when a packet arrives with `ttl > 1` and is not addressed to me, re-send it with `ttl-1` to every link except the one it came from. A packet sent with ttl N reaches nodes up to N hops away.

## 3. Packet types

| # | Name | Payload | Signed | Addressed |
|---|---|---|---|---|
| 1 | ANNOUNCE | `xPub(32) edPub(32) nickLen(1) nick` | yes | broadcast (ttl 7), every 10 s and on new link |
| 2 | PUBLIC_MSG | UTF-8 text | yes | broadcast |
| 3 | PRIVATE_MSG | sealed box (§5) of an *inner message* (§4) | yes | recipient |
| 4 | GROUP_MSG | `gid(8) epoch(1) nonce(12) aead(inner)` | yes | broadcast |
| 5 | FRAGMENT | `fragId(4) index(1) total(1) data` | no | broadcast |
| 6 | FILE_CHUNK | `fileId(8) index(2) aead(chunk)` | no | broadcast |
| 7 | FILE_NACK | `fileId(8) count(1) index(2)*count` | no | file sender |
| 8 | CALL | `kind(1) callId(4) [sealed key]` — kinds: 1 OFFER (with sealed 32-byte call key), 2 ANSWER, 3 REJECT, 4 END | yes | peer |
| 9 | VOICE | `callId(4) seq(4) aead(adpcm frame)` | no | peer, ttl 2 |

**Fragmentation.** A packet longer than 182 bytes is cut into pieces of 154 bytes. Each piece is sent as a FRAGMENT packet with the original sender, timestamp and ttl. Relays forward fragments individually; the destination re-assembles the inner packet (≤ 255 fragments) and handles it. Incomplete sets are dropped after 40 s.

## 4. Inner messages (inside PRIVATE_MSG or GROUP_MSG)

First byte is the kind:

| Kind | Body |
|---|---|
| 1 TEXT | `msgId(8) utf8` |
| 2 RECEIPT (private only) | `msgId(8) status(1)` (1 = delivered) |
| 3 INVITE (private only) | `msgId(8) gid(8) epoch(1) key(32) nameLen(1) name count(1) members(8×count)` |
| 4 FILE | `msgId(8) fileId(8) key(32) size(4) chunks(2) chunkSize(2) mimeLen(1) mime name(rest)` |

## 5. Cryptography

- Identity: X25519 key + Ed25519 key, generated on first run.
- **Sealed box** (private messages): ephemeral X25519 key `e`. `shared = X25519(e, recipientX)`; `key = HKDF-SHA256(ikm=shared, salt=ePub, info="vox-sealed-v1", 32)`; ChaCha20-Poly1305 with random 12-byte nonce and AAD = `senderId ‖ recipientId`. Output: `ePub(32) nonce(12) ciphertext‖tag(16)`.
- **Group**: random 32-byte key per group *epoch*. AEAD = ChaCha20-Poly1305, AAD = `gid ‖ epoch ‖ senderId`. When the owner removes a member, the epoch increases and a new key is sent (INVITE) to the remaining members.
- **File chunks**: per-file random key (sent in the FILE inner message). Chunk size 1024. Nonce = `fileId(8) ‖ index(2) ‖ 00 00`, AAD = `fileId`.
- **Voice**: per-call key (in the sealed OFFER). Nonce = `callId(4) ‖ dir(1) ‖ seq(4) ‖ 00 00 00` where dir = 0 for caller→callee and 1 for callee→caller. AAD = `callId`.
- Fingerprint (shown to compare in person) = first 16 bytes of SHA-256(xPub ‖ edPub), as hex in groups of 4.

## 6. Audio

IMA ADPCM, 8 kHz mono, 240-sample frames (30 ms). Frame = `predictor(int16) index(1) 120 bytes` = 123 bytes. The first sample's code is the low nibble. Encoder state carries on between frames; the header holds the state at the frame start so a lost frame only causes a short glitch.
Voice notes are files with `mime = audio/x-vox-adpcm`: frames concatenated, max 500 frames (15 s). Photos are JPEG (`image/jpeg`, ≤ ~50 KB).

## 7. Reliability model

- Private messages and invites: kept in the sender's outbox and re-sent (every ~12 s while the peer is online, and when the peer re-appears) until a RECEIPT arrives. This is store-and-forward at the sender, not inside relays.
- Public and group messages: best effort.
- Files: the receiver asks for missing chunks (FILE_NACK) every ~4 s of no progress; the sender keeps the file and key.
- Calls: OFFER is re-sent every 2 s for 30 s. Voice frames are never retried.

## 8. Internet link (optional)

When both phones are online they can also exchange the *same packets* over the internet. The internet is treated as one more link (id `net`) next to Bluetooth, so mesh rules, encryption and receipts are unchanged, and a phone with both Bluetooth and internet bridges the two.

- **Server:** any MQTT 3.1.1 broker reachable over secure WebSocket (default `wss://broker.hivemq.com:8884/mqtt`, subprotocol `mqtt`). QoS 0, clean session, keep-alive 30 s, ping every 20 s. The broker only forwards bytes.
- **Room:** both phones enter the same passphrase.
  `h0 = SHA-256("vox-room-v1" ‖ pass)`; repeat 50 000 times `h = SHA-256(h ‖ pass)`.
  `roomId = SHA-256("id" ‖ h)[0..16]` as hex; `roomKey = SHA-256("key" ‖ h)`.
  Topic = `vox/v1/<roomId>`.
- **Frame:** `nonce(12) ‖ ChaCha20-Poly1305(roomKey, nonce, aad="vox-net", packetBytes)`. The packet is exactly what would be written to a Bluetooth link (≤ 182 bytes).
- **What the broker learns:** your IP address, when and how much you send, and a hashed room name. It cannot read packets, public chat, who talks to whom, or packet types.
- **What a room member learns:** members of a room see each other's public mesh chat and announcements (nicknames, public keys). Private messages, groups, files and calls stay end-to-end encrypted to their recipients.
- The passphrase is stretched only by hashing; use a long, random one. Anyone who guesses it can join the room.
- Packets from the internet link are never treated as "direct neighbours" for the duplicate-link rule in §1.
