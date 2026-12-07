import XCTest
@testable import VoxCore

final class PacketTests: XCTestCase {
    let sender = Data((1...8).map { UInt8($0) })
    let recipient = Data((100..<108).map { UInt8($0) })

    func testRoundTripBroadcast() throws {
        let p = Packet(type: PacketType.publicMsg, ttl: 7, timestamp: 123456789, sender: sender, recipient: nil, payload: Data("hello".utf8))
        let d = try XCTUnwrap(Packet.decode(p.encode()))
        XCTAssertEqual(d.type, PacketType.publicMsg)
        XCTAssertEqual(d.ttl, 7)
        XCTAssertEqual(d.timestamp, 123456789)
        XCTAssertEqual(d.sender, sender)
        XCTAssertNil(d.recipient)
        XCTAssertEqual(d.payload, Data("hello".utf8))
        XCTAssertNil(d.signature)
    }

    func testSignedAddressedAndTTLChange() throws {
        let id = Crypto.newIdentity()
        let base = Packet(type: PacketType.privateMsg, ttl: 5, timestamp: 42, sender: id.id, recipient: recipient, payload: Data(repeating: 9, count: 100))
        let sig = try XCTUnwrap(Crypto.sign(edPriv: id.edPriv, data: base.signingBytes()))
        let signed = base.withSignature(sig)
        let relayed = try XCTUnwrap(Packet.decode(signed.withTTL(2).encode()))
        XCTAssertEqual(relayed.recipient, recipient)
        XCTAssertTrue(Crypto.verify(edPub: id.edPub, data: relayed.signingBytes(), sig: try XCTUnwrap(relayed.signature)))
    }

    func testRejectsGarbageAndTruncated() {
        XCTAssertNil(Packet.decode(Data(count: 5)))
        let p = Packet(type: 2, ttl: 7, timestamp: 1, sender: sender, recipient: nil, payload: Data("hello".utf8)).encode()
        XCTAssertNil(Packet.decode(p.sub(0, p.count - 1)))
        XCTAssertNil(Packet.decode(p + Data([0])))
    }

    /// Fixed bytes: the Kotlin implementation must produce exactly these (see PacketTest.fixedVector in Android).
    func testFixedEncoding() {
        let p = Packet(type: 2, ttl: 7, timestamp: 0x0102030405060708, sender: sender, recipient: nil, payload: Data("hi".utf8))
        XCTAssertEqual(p.encode().hex, "0102070001020304050607080102030405060708" + "0002" + "6869")
    }
}

final class CryptoTests: XCTestCase {
    func testSealedBoxRoundTripAndRejections() throws {
        let alice = Crypto.newIdentity()
        let bob = Crypto.newIdentity()
        let eve = Crypto.newIdentity()
        let plain = Data("secret".utf8)
        let sealed = try XCTUnwrap(Crypto.sealTo(recipientXPub: bob.xPub, senderId: alice.id, recipientId: bob.id, plain: plain))
        XCTAssertEqual(Crypto.openSealed(myXPriv: bob.xPriv, myId: bob.id, senderId: alice.id, data: sealed), plain)
        XCTAssertNil(Crypto.openSealed(myXPriv: eve.xPriv, myId: bob.id, senderId: alice.id, data: sealed))
        XCTAssertNil(Crypto.openSealed(myXPriv: bob.xPriv, myId: bob.id, senderId: eve.id, data: sealed))
    }

    func testAead() {
        let key = Crypto.random(32)
        let nonce = Crypto.random(12)
        let ct = Crypto.aeadSeal(key: key, nonce: nonce, aad: Data([1, 2]), plain: Data("data".utf8))
        XCTAssertEqual(ct?.count, 20)
        XCTAssertEqual(Crypto.aeadOpen(key: key, nonce: nonce, aad: Data([1, 2]), data: ct!), Data("data".utf8))
        XCTAssertNil(Crypto.aeadOpen(key: key, nonce: nonce, aad: Data([9]), data: ct!))
    }

    func testPeerIdIsHashOfKey() {
        let a = Crypto.newIdentity()
        XCTAssertEqual(a.id, Crypto.sha256(a.xPub).sub(0, 8))
    }

    /// RFC 8439 section 2.8.2 test vector: both platforms must agree with the standard.
    func testChaChaPolyStandardVector() throws {
        let key = Data(hex: "808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f")!
        let nonce = Data(hex: "070000004041424344454647")!
        let aad = Data(hex: "50515253c0c1c2c3c4c5c6c7")!
        let plain = Data("Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.".utf8)
        let out = try XCTUnwrap(Crypto.aeadSeal(key: key, nonce: nonce, aad: aad, plain: plain))
        XCTAssertEqual(out.suffix(16).map { String(format: "%02x", $0) }.joined(), "1ae10b594f09e26a7e902ecbd0600691")
    }
}

final class AdpcmTests: XCTestCase {
    func testRoundTripQuality() throws {
        let enc = Adpcm.Encoder()
        var signal = 0.0
        var noise = 0.0
        for f in 0..<20 {
            let pcm = (0..<Adpcm.frameSamples).map { i in
                Int16(8000 * sin(2 * Double.pi * 440 * Double(f * Adpcm.frameSamples + i) / 8000))
            }
            let frame = enc.encodeFrame(pcm)
            XCTAssertEqual(frame.count, Adpcm.frameBytes)
            let out = try XCTUnwrap(Adpcm.decodeFrame(frame))
            if f >= 2 {
                for i in 0..<pcm.count {
                    signal += Double(pcm[i]) * Double(pcm[i])
                    let d = Double(pcm[i]) - Double(out[i])
                    noise += d * d
                }
            }
        }
        XCTAssertGreaterThan(10 * log10(signal / noise), 15)
        XCTAssertNil(Adpcm.decodeFrame(Data(count: 10)))
    }
}

final class MeshRouterTests: XCTestCase {
    final class Node {
        let name: String
        let id: Data
        var neighbours = [String: Node]()
        var received = [Packet]()
        var router: MeshRouter!
        init(_ name: String) {
            self.name = name
            self.id = Crypto.random(8)
            self.router = MeshRouter(
                myId: id,
                linkSender: { [unowned self] link, data in self.neighbours[link]!.router.receive(linkId: self.name, bytes: data) },
                activeLinks: { [unowned self] in Array(self.neighbours.keys) },
                deliver: { [unowned self] p, _ in self.received.append(p) }
            )
        }
    }

    func connect(_ a: Node, _ b: Node) {
        a.neighbours[b.name] = b
        b.neighbours[a.name] = a
    }

    func line(_ n: Int) -> [Node] {
        let nodes = (0..<n).map { Node("n\($0)") }
        for i in 0..<(n - 1) { connect(nodes[i], nodes[i + 1]) }
        return nodes
    }

    func packet(_ n: Node, _ payload: Data, ttl: Int = 7, to: Data? = nil) -> Packet {
        Packet(type: PacketType.publicMsg, ttl: ttl, timestamp: n.router.nextTimestamp(), sender: n.id, recipient: to, payload: payload)
    }

    func testBroadcastCrossesHops() {
        let n = line(3)
        n[0].router.send(packet(n[0], Data("hi".utf8)))
        XCTAssertEqual(n[1].received.count, 1)
        XCTAssertEqual(n[2].received.count, 1)
        XCTAssertEqual(n[0].received.count, 0)
    }

    func testTTLLimitsReach() {
        let n = line(10)
        n[0].router.send(packet(n[0], Data("x".utf8), ttl: 3))
        XCTAssertEqual(n[3].received.count, 1)
        XCTAssertEqual(n[4].received.count, 0)
    }

    func testAddressedOnlyToRecipient() {
        let n = line(3)
        n[0].router.send(packet(n[0], Data("x".utf8), to: n[2].id))
        XCTAssertEqual(n[1].received.count, 0)
        XCTAssertEqual(n[2].received.count, 1)
    }

    func testFragmentationAcrossHops() {
        let n = line(3)
        let payload = Data((0..<1500).map { UInt8(truncatingIfNeeded: $0 * 7) })
        n[0].router.send(packet(n[0], payload))
        XCTAssertEqual(n[2].received.count, 1)
        XCTAssertEqual(n[2].received.first?.payload, payload)
    }

    func testEveryLinkWriteFitsOnePacket() {
        let id = Crypto.random(8)
        var sizes = [Int]()
        let r = MeshRouter(myId: id, linkSender: { _, d in sizes.append(d.count) }, activeLinks: { ["x"] }, deliver: { _, _ in })
        r.send(Packet(type: 2, ttl: 7, timestamp: r.nextTimestamp(), sender: id, recipient: nil, payload: Data(count: 3000)))
        XCTAssertFalse(sizes.isEmpty)
        XCTAssertTrue(sizes.allSatisfy { $0 <= Wire.maxPacket })
    }
}

final class InternetTests: XCTestCase {
    func testMqttPublishRoundTripAcrossSplitChunks() {
        let payload = Data((0..<300).map { UInt8(truncatingIfNeeded: $0) })
        let bytes = MqttCodec.publish(topic: "vox/v1/abc", payload: payload) + MqttCodec.pingRequest()
        var seen = [(Int, Int, Data)]()
        let parser = MqttParser()
        parser.feed(bytes.sub(0, 1)) { seen.append(($0, $1, $2)) }
        parser.feed(bytes.sub(1, 100)) { seen.append(($0, $1, $2)) }
        parser.feed(bytes.sub(100, bytes.count)) { seen.append(($0, $1, $2)) }
        XCTAssertEqual(seen.count, 2)
        XCTAssertEqual(seen[0].0, 3)
        XCTAssertEqual(MqttCodec.publishPayload(flags: seen[0].1, body: seen[0].2), payload)
        XCTAssertEqual(seen[1].0, 12)
    }

    func testMqttConnectBytes() {
        XCTAssertEqual(MqttCodec.connect(clientId: "abc", keepAlive: 30).hex, "100f0004" + "4d515454" + "0402" + "001e" + "0003616263")
    }

    func testRoomKeyDeterministic() {
        let a = Crypto.deriveRoom("correct horse")
        XCTAssertEqual(a.roomId, Crypto.deriveRoom("correct horse").roomId)
        XCTAssertNotEqual(a.roomId, Crypto.deriveRoom("correct horsf").roomId)
        XCTAssertEqual(a.key.count, 32)
    }

    /// Same value as the Android test (computed independently with Python's hashlib).
    func testRoomKeyFixedVector() {
        XCTAssertEqual(Crypto.deriveRoom("vox test passphrase").roomId, "ab203715aa341af981ad1a7d4ab0cabb")
    }
}
