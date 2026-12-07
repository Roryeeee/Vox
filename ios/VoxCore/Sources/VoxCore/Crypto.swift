import CryptoKit
import Foundation

public struct Identity {
    public let xPriv: Data
    public let xPub: Data
    public let edPriv: Data
    public let edPub: Data
    public let id: Data

    public init(xPriv: Data, xPub: Data, edPriv: Data, edPub: Data) {
        self.xPriv = xPriv
        self.xPub = xPub
        self.edPriv = edPriv
        self.edPub = edPub
        self.id = Crypto.peerId(xPub)
    }

    public var idHex: String { id.hex }
}

public enum Crypto {
    private static let sealInfo = Data("vox-sealed-v1".utf8)

    public static func random(_ n: Int) -> Data {
        var g = SystemRandomNumberGenerator()
        return Data((0..<n).map { _ in UInt8.random(in: 0...255, using: &g) })
    }

    public static func sha256(_ data: Data) -> Data { Data(SHA256.hash(data: data)) }

    public static func peerId(_ xPub: Data) -> Data { sha256(xPub).sub(0, Wire.idLen) }

    public static func newIdentity() -> Identity {
        let x = Curve25519.KeyAgreement.PrivateKey()
        let ed = Curve25519.Signing.PrivateKey()
        return Identity(xPriv: x.rawRepresentation, xPub: x.publicKey.rawRepresentation,
                        edPriv: ed.rawRepresentation, edPub: ed.publicKey.rawRepresentation)
    }

    public static func fingerprint(xPub: Data, edPub: Data) -> String {
        let hex = sha256(xPub + edPub).prefix(16).map { String(format: "%02x", $0) }.joined()
        var groups = [String]()
        var i = hex.startIndex
        while i < hex.endIndex {
            let j = hex.index(i, offsetBy: 4)
            groups.append(String(hex[i..<j]))
            i = j
        }
        return groups.joined(separator: " ")
    }

    // MARK: signatures

    public static func sign(edPriv: Data, data: Data) -> Data? {
        guard let key = try? Curve25519.Signing.PrivateKey(rawRepresentation: edPriv) else { return nil }
        return try? key.signature(for: data)
    }

    public static func verify(edPub: Data, data: Data, sig: Data) -> Bool {
        guard let key = try? Curve25519.Signing.PublicKey(rawRepresentation: edPub) else { return false }
        return key.isValidSignature(sig, for: data)
    }

    // MARK: ChaCha20-Poly1305 (output = ciphertext || 16-byte tag)

    public static func aeadSeal(key: Data, nonce: Data, aad: Data, plain: Data) -> Data? {
        guard let n = try? ChaChaPoly.Nonce(data: nonce),
              let box = try? ChaChaPoly.seal(plain, using: SymmetricKey(data: key), nonce: n, authenticating: aad)
        else { return nil }
        return box.ciphertext + box.tag
    }

    public static func aeadOpen(key: Data, nonce: Data, aad: Data, data: Data) -> Data? {
        guard data.count >= 16 else { return nil }
        let ct = data.sub(0, data.count - 16)
        let tag = data.sub(data.count - 16, data.count)
        guard let n = try? ChaChaPoly.Nonce(data: nonce),
              let box = try? ChaChaPoly.SealedBox(nonce: n, ciphertext: ct, tag: tag),
              let plain = try? ChaChaPoly.open(box, using: SymmetricKey(data: key), authenticating: aad)
        else { return nil }
        return plain
    }

    // MARK: sealed box

    private static func derive(shared: SharedSecret, salt: Data) -> Data {
        let key = shared.hkdfDerivedSymmetricKey(using: SHA256.self, salt: salt, sharedInfo: sealInfo, outputByteCount: 32)
        return key.withUnsafeBytes { Data($0) }
    }

    public static func sealTo(recipientXPub: Data, senderId: Data, recipientId: Data, plain: Data) -> Data? {
        let eph = Curve25519.KeyAgreement.PrivateKey()
        let ephPub = eph.publicKey.rawRepresentation
        guard let pub = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: recipientXPub),
              let shared = try? eph.sharedSecretFromKeyAgreement(with: pub)
        else { return nil }
        let key = derive(shared: shared, salt: ephPub)
        let nonce = random(12)
        guard let ct = aeadSeal(key: key, nonce: nonce, aad: senderId + recipientId, plain: plain) else { return nil }
        return ephPub + nonce + ct
    }

    public static func openSealed(myXPriv: Data, myId: Data, senderId: Data, data: Data) -> Data? {
        guard data.count >= 32 + 12 + 16 else { return nil }
        let ephPub = data.sub(0, 32)
        let nonce = data.sub(32, 44)
        guard let priv = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: myXPriv),
              let pub = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: ephPub),
              let shared = try? priv.sharedSecretFromKeyAgreement(with: pub)
        else { return nil }
        let key = derive(shared: shared, salt: ephPub)
        return aeadOpen(key: key, nonce: nonce, aad: senderId + myId, data: data.sub(44, data.count))
    }

    // MARK: internet room (outer encryption layer, see protocol/SPEC.md §8)

    /// Turns a shared passphrase into a hidden room name and a 32-byte key.
    public static func deriveRoom(_ passphrase: String) -> (roomId: String, key: Data) {
        let pass = Data(passphrase.utf8)
        var h = Data(SHA256.hash(data: Data("vox-room-v1".utf8) + pass))
        for _ in 0..<50_000 {
            var hasher = SHA256()
            hasher.update(data: h)
            hasher.update(data: pass)
            h = Data(hasher.finalize())
        }
        let roomId = sha256(Data("id".utf8) + h).sub(0, 16).hex
        let key = sha256(Data("key".utf8) + h)
        return (roomId, key)
    }

    // MARK: nonces

    public static func fileNonce(fileId: Data, index: Int) -> Data {
        cat(fileId, Data([UInt8((index >> 8) & 0xFF), UInt8(index & 0xFF), 0, 0]))
    }

    public static func voiceNonce(callId: Int, dir: Int, seq: Int) -> Data {
        cat(be32(callId), Data([UInt8(dir)]), be32(seq), Data([0, 0, 0]))
    }
}
