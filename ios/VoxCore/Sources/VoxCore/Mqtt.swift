import Foundation

/// The few MQTT 3.1.1 packets Vox needs, to talk to a public broker over WebSocket. QoS 0 only.
public enum MqttCodec {
    private static func str(_ s: String) -> Data {
        let b = Data(s.utf8)
        return Data([UInt8((b.count >> 8) & 0xFF), UInt8(b.count & 0xFF)]) + b
    }

    private static func packet(_ first: UInt8, _ body: Data) -> Data {
        var out = Data([first])
        var n = body.count
        repeat {
            var digit = n % 128
            n /= 128
            if n > 0 { digit |= 0x80 }
            out.append(UInt8(digit))
        } while n > 0
        out.append(body)
        return out
    }

    public static func connect(clientId: String, keepAlive: Int) -> Data {
        var body = str("MQTT")
        body.append(Data([4, 0x02, UInt8((keepAlive >> 8) & 0xFF), UInt8(keepAlive & 0xFF)]))
        body.append(str(clientId))
        return packet(0x10, body)
    }

    public static func subscribe(packetId: Int, topic: String) -> Data {
        var body = Data([UInt8((packetId >> 8) & 0xFF), UInt8(packetId & 0xFF)])
        body.append(str(topic))
        body.append(0)
        return packet(0x82, body)
    }

    public static func publish(topic: String, payload: Data) -> Data {
        var body = str(topic)
        body.append(payload)
        return packet(0x30, body)
    }

    public static func pingRequest() -> Data { Data([0xC0, 0]) }

    /// Payload of an incoming PUBLISH packet body, or nil if malformed.
    public static func publishPayload(flags: Int, body: Data) -> Data? {
        guard body.count >= 2 else { return nil }
        let topicLen = body.u16(0)
        var off = 2 + topicLen
        if ((flags >> 1) & 3) > 0 { off += 2 }
        guard off <= body.count else { return nil }
        return body.sub(off, body.count)
    }
}

/// Splits a byte stream into MQTT packets (WebSocket messages may carry several, or part of one).
public final class MqttParser {
    private var buf = [UInt8]()

    public init() {}

    public func feed(_ data: Data, _ onPacket: (_ type: Int, _ flags: Int, _ body: Data) -> Void) {
        buf.append(contentsOf: data)
        while true {
            guard buf.count >= 2 else { return }
            var mult = 1
            var len = 0
            var i = 1
            var done = false
            while i < buf.count && i <= 4 {
                let d = Int(buf[i])
                len += (d & 0x7F) * mult
                mult *= 128
                i += 1
                if d & 0x80 == 0 {
                    done = true
                    break
                }
            }
            if !done {
                if i > 4 { buf.removeAll() } // malformed
                return
            }
            guard buf.count >= i + len else { return }
            let first = Int(buf[0])
            let body = Data(buf[i..<(i + len)])
            buf.removeFirst(i + len)
            onPacket(first >> 4, first & 0x0F, body)
        }
    }
}
