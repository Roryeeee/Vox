import Foundation

/// Flood routing with TTL, duplicate suppression and fragmentation. Not thread-safe: use one queue.
public final class MeshRouter {
    private let myId: Data
    private let linkSender: (String, Data) -> Void
    private let activeLinks: () -> [String]
    private let deliver: (Packet, String?) -> Void
    private let clock: () -> Int64

    private var seen = Set<String>()
    private var seenOrder = [String]()
    private let seenLimit = 8000

    private final class Partial {
        let total: Int
        let created: Int64
        var parts: [Data?]
        var count = 0
        init(total: Int, created: Int64) {
            self.total = total
            self.created = created
            self.parts = Array(repeating: nil, count: total)
        }
    }

    private var partials = [String: Partial]()
    private var lastTimestamp: Int64 = 0

    public init(
        myId: Data,
        linkSender: @escaping (String, Data) -> Void,
        activeLinks: @escaping () -> [String],
        deliver: @escaping (Packet, String?) -> Void,
        clock: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    ) {
        self.myId = myId
        self.linkSender = linkSender
        self.activeLinks = activeLinks
        self.deliver = deliver
        self.clock = clock
    }

    public func nextTimestamp() -> Int64 {
        let t = max(clock(), lastTimestamp + 1)
        lastTimestamp = t
        return t
    }

    private func markSeen(_ key: String) -> Bool {
        if seen.contains(key) { return false }
        seen.insert(key)
        seenOrder.append(key)
        if seenOrder.count > seenLimit {
            let drop = seenOrder.prefix(seenLimit / 4)
            for k in drop { seen.remove(k) }
            seenOrder.removeFirst(drop.count)
        }
        return true
    }

    /// Send a packet created by this phone.
    public func send(_ packet: Packet) {
        _ = markSeen(packet.dedupeKey)
        let bytes = packet.encode()
        if bytes.count <= Wire.maxPacket {
            flood(bytes, except: nil)
        } else {
            sendFragmented(packet, bytes)
        }
    }

    /// Handle bytes that arrived on a link.
    public func receive(linkId: String, bytes: Data) {
        guard let p = Packet.decode(bytes) else { return }
        if p.sender == myId { return }
        guard markSeen(p.dedupeKey) else { return }

        let toMe = p.recipient == myId
        if p.ttl > 1 && !toMe {
            flood(p.withTTL(p.ttl - 1).encode(), except: linkId)
        }
        if p.type == PacketType.fragment {
            handleFragment(p, linkId: linkId)
        } else if p.recipient == nil || toMe {
            deliver(p, linkId)
        }
    }

    private func flood(_ bytes: Data, except: String?) {
        for link in activeLinks() where link != except {
            linkSender(link, bytes)
        }
    }

    private func sendFragmented(_ packet: Packet, _ bytes: Data) {
        let per = Wire.maxPacket - Wire.headerNoRecipient - 6
        let total = (bytes.count + per - 1) / per
        guard total <= 255 else { return }
        let fragId = Crypto.random(4)
        for i in 0..<total {
            let data = bytes.sub(i * per, min(bytes.count, (i + 1) * per))
            let payload = fragId + Data([UInt8(i), UInt8(total)]) + data
            let fp = Packet(type: PacketType.fragment, ttl: packet.ttl, timestamp: packet.timestamp,
                            sender: packet.sender, recipient: nil, payload: payload)
            _ = markSeen(fp.dedupeKey)
            flood(fp.encode(), except: nil)
        }
    }

    private func handleFragment(_ p: Packet, linkId: String) {
        let pl = p.payload
        guard pl.count >= 7 else { return }
        let now = clock()
        partials = partials.filter { now - $0.value.created <= 40_000 }
        let index = Int(pl[pl.startIndex + 4])
        let total = Int(pl[pl.startIndex + 5])
        guard total > 0, index < total else { return }
        let key = p.sender.hex + pl.sub(0, 4).hex
        let partial = partials[key] ?? Partial(total: total, created: now)
        partials[key] = partial
        guard partial.total == total else { return }
        if partial.parts[index] == nil {
            partial.parts[index] = pl.sub(6, pl.count)
            partial.count += 1
        }
        if partial.count == total {
            partials.removeValue(forKey: key)
            var whole = Data()
            for part in partial.parts { whole.append(part ?? Data()) }
            guard let inner = Packet.decode(whole) else { return }
            if inner.sender == myId { return }
            if inner.recipient == nil || inner.recipient == myId { deliver(inner, linkId) }
        }
    }
}
