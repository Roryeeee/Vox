# Vox Wire Protocol — v0.1 (draft)

Both apps MUST produce and parse byte-identical packets. All multi-byte integers are **big-endian**.
Test vectors in `protocol/test-vectors/` are the arbiter when the two implementations disagree.

## 1. BLE transport

| Item | Value |
|---|---|
| Service UUID | `72f7ffbb-278a-4bba-b0f1-66d9528c3583` (frozen) |
| Characteristic UUID | `a2e356d5-51a1-438b-bbfb-0187f102f388` (frozen); one characteristic, properties: write-without-response + notify |
| Roles | every device is both peripheral (advertise + accept writes) and central (scan + connect) |
| MTU | request 512; use `min(negotiated - 3, 512)` as the chunk size |
| Framing | one Vox packet per GATT write/notify, or one `FRAGMENT` packet if larger than the chunk size |

## 2. Packet format

```
offset  size  field
0       1     version        = 1
1       1     type           (see §3)
2       1     ttl            hops remaining, 0..7; relay only if ttl > 1, then ttl-1
3       1     flags          bit0 HAS_RECIPIENT, bit1 HAS_SIGNATURE, bit2 COMPRESSED
4       8     timestamp_ms   unix ms of creation
12      8     sender_id      first 8 bytes of SHA-256(static Noise public key)
20      8     recipient_id   present only if HAS_RECIPIENT (else broadcast)
..      2     payload_len
..      n     payload
..      64    signature      present only if HAS_SIGNATURE (Ed25519 over all preceding bytes, ttl zeroed)
```

- `ttl` is excluded from the signature (set to 0 when signing/verifying) so relays can decrement it.
- `COMPRESSED`: payload is raw DEFLATE; only used if it actually shrinks the payload and payload > 100 bytes.
- **Message ID** (dedupe key) = `sender_id || timestamp_ms || type` (17 bytes).
- Relays keep a cache of seen message IDs for 5 minutes (cap 10 000 entries) and drop repeats.
- Packets with a timestamp more than 10 minutes from local time are dropped (except store-and-forward replays, which carry the original timestamp inside a signed envelope — M5).

## 3. Packet types

| Hex | Name | Notes |
|---|---|---|
| 0x01 | ANNOUNCE | nickname, static Noise pubkey, Ed25519 pubkey; signed; broadcast on connect and every 30 s |
| 0x02 | PUBLIC_MSG | UTF-8 text, broadcast, signed |
| 0x03 | NOISE_HANDSHAKE | Noise XX message 1/2/3; addressed |
| 0x04 | PRIVATE_MSG | Noise transport ciphertext; addressed |
| 0x05 | ACK | delivery / read receipt for a message ID |
| 0x06 | FRAGMENT | see §4 |
| 0x07 | GROUP_KEY | group key sent over a Noise session |
| 0x08 | GROUP_MSG | ChaCha20-Poly1305 under the group key |
| 0x09 | FILE_META | file id, name, size, mime, chunk count, hash |
| 0x0A | FILE_CHUNK | file id, index, bytes |
| 0x0B | CALL_OFFER | call id, codec params |
| 0x0C | CALL_ANSWER | accept / reject |
| 0x0D | CALL_END | |
| 0x0E | VOICE_FRAME | call id, seq, Opus frame; TTL ≤ 2, never stored or retried |
| 0x0F | PTT_VOICE | push-to-talk clip, sent as a file with `mime=audio/opus` |

## 4. Fragmentation

`FRAGMENT` payload: `fragment_id (4B) | index (2B) | total (2B) | original_type (1B) | bytes`.
Fragments are relayed individually, reassembled only at the destination, and discarded after 30 s without completion.

## 5. Cryptography

- Identity: static X25519 key (Noise) + Ed25519 signing key, generated on first run, stored in Keystore/Keychain.
- Private messages: **Noise_XX_25519_ChaChaPoly_SHA256**, handshake carried in `NOISE_HANDSHAKE` packets.
- Group messages: 32-byte symmetric key per group, nonce = 96-bit random, rotated when a member is removed.
- Verification: contacts compare a fingerprint (SHA-256 of both static keys, shown as 8 groups of 4 hex chars) or scan a QR code.

## 6. Privacy rules

- Private/group payloads are padded to a multiple of 256 bytes before encryption.
- `sender_id` rotates when the identity is reset; no phone numbers, emails or accounts.
- A panic wipe deletes keys, messages and contacts.

## 7. Open questions

- Decide Wi-Fi Direct upgrade handshake (M8).
- Nostr event kinds for internet fallback (M9).
