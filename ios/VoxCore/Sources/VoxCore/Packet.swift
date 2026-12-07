import Foundation

public enum PacketType {
    public static let announce = 1
    public static let publicMsg = 2
    public static let privateMsg = 3
    public static let groupMsg = 4
    public static let fragment = 5
    public static let fileChunk = 6
    public static let fileNack = 7
    public static let call = 8
    public static let voice = 9
}

public enum Wire {
    public static let version = 1
    public static let idLen = 8
    public static let sigLen = 64
    public static let flagRecipient = 1
    public static let flagSigned = 2
    public static let maxPacket = 182
    public static let defaultTTL = 7
    public static let voiceTTL = 2
    public static let headerNoRecipient = 22
}

public struct Packet {
    public let type: Int
    public let ttl: Int
    public let timestamp: Int64
    public let sender: Data
    public let recipient: Data?
    public let payload: Data
    public let signature: Data?

    public init(type: Int, ttl: Int, timestamp: Int64, sender: Data, recipient: Data?, payload: Data, signature: Data? = nil) {
        self.type = type
        self.ttl = ttl
        self.timestamp = timestamp
        self.sender = sender
        self.recipient = recipient
        self.payload = payload
        self.signature = signature
    }

    private func body(ttl ttlValue: Int, signed: Bool) -> Data {
        var flags = 0
        if recipient != nil { flags |= Wire.flagRecipient }
        if signed { flags |= Wire.flagSigned }
        var out = Data()
        out.append(UInt8(Wire.version))
        out.append(UInt8(type))
        out.append(UInt8(ttlValue))
        out.append(UInt8(flags))
        var ts = UInt64(bitPattern: timestamp).bigEndian
        withUnsafeBytes(of: &ts) { out.append(contentsOf: $0) }
        out.append(sender)
        if let recipient { out.append(recipient) }
        out.append(be16(payload.count))
        out.append(payload)
        return out
    }

    /// The bytes that get signed: ttl is zeroed so relays can lower it.
    public func signingBytes() -> Data { body(ttl: 0, signed: true) }

    public func encode() -> Data {
        var b = body(ttl: ttl, signed: signature != nil)
        if let signature { b.append(signature) }
        return b
    }

    public func withTTL(_ newTTL: Int) -> Packet {
        Packet(type: type, ttl: newTTL, timestamp: timestamp, sender: sender, recipient: recipient, payload: payload, signature: signature)
    }

    public func withSignature(_ sig: Data) -> Packet {
        Packet(type: type, ttl: ttl, timestamp: timestamp, sender: sender, recipient: recipient, payload: payload, signature: sig)
    }

    public var dedupeKey: String {
        sender.hex + ":" + String(timestamp) + ":" + String(type) + ":" + payload.prefix(6).hex
    }

    public static func decode(_ data: Data) -> Packet? {
        let b = [UInt8](data)
        guard b.count >= Wire.headerNoRecipient else { return nil }
        guard Int(b[0]) == Wire.version else { return nil }
        let type = Int(b[1])
        let ttl = Int(b[2])
        let flags = Int(b[3])
        var ts: UInt64 = 0
        for i in 0..<8 { ts = (ts << 8) | UInt64(b[4 + i]) }
        let sender = Data(b[12..<20])
        var pos = 20
        var recipient: Data?
        if flags & Wire.flagRecipient != 0 {
            guard b.count >= pos + Wire.idLen + 2 else { return nil }
            recipient = Data(b[pos..<(pos + Wire.idLen)])
            pos += Wire.idLen
        }
        guard b.count >= pos + 2 else { return nil }
        let len = (Int(b[pos]) << 8) | Int(b[pos + 1])
        pos += 2
        let signed = flags & Wire.flagSigned != 0
        let sigLen = signed ? Wire.sigLen : 0
        guard b.count == pos + len + sigLen else { return nil }
        let payload = Data(b[pos..<(pos + len)])
        pos += len
        let sig: Data? = signed ? Data(b[pos..<(pos + Wire.sigLen)]) : nil
        return Packet(type: type, ttl: ttl, timestamp: Int64(bitPattern: ts), sender: sender, recipient: recipient, payload: payload, signature: sig)
    }
}
