import Foundation

extension Data {
    public var hex: String {
        let digits = Array("0123456789abcdef")
        var out = ""
        out.reserveCapacity(count * 2)
        for b in self {
            out.append(digits[Int(b >> 4)])
            out.append(digits[Int(b & 0x0F)])
        }
        return out
    }

    public init?(hex: String) {
        let chars = Array(hex.utf8)
        guard chars.count % 2 == 0 else { return nil }
        func nibble(_ c: UInt8) -> UInt8? {
            switch c {
            case 48...57: return c - 48
            case 97...102: return c - 87
            case 65...70: return c - 55
            default: return nil
            }
        }
        var bytes = [UInt8]()
        bytes.reserveCapacity(chars.count / 2)
        var i = 0
        while i < chars.count {
            guard let hi = nibble(chars[i]), let lo = nibble(chars[i + 1]) else { return nil }
            bytes.append(hi << 4 | lo)
            i += 2
        }
        self.init(bytes)
    }

    /// A copy of bytes `from..<to` (indices relative to the start of this Data).
    public func sub(_ from: Int, _ to: Int) -> Data {
        Data(self[(startIndex + from)..<(startIndex + to)])
    }

    public func u16(_ offset: Int) -> Int {
        (Int(self[startIndex + offset]) << 8) | Int(self[startIndex + offset + 1])
    }

    public func u32(_ offset: Int) -> Int {
        (u16(offset) << 16) | u16(offset + 2)
    }
}

/// Concatenates byte buffers (avoids long chains of `+`, which Swift type-checks slowly).
public func cat(_ parts: Data...) -> Data {
    var d = Data()
    for p in parts { d.append(p) }
    return d
}

public func be16(_ v: Int) -> Data { Data([UInt8((v >> 8) & 0xFF), UInt8(v & 0xFF)]) }

public func be32(_ v: Int) -> Data {
    Data([UInt8((v >> 24) & 0xFF), UInt8((v >> 16) & 0xFF), UInt8((v >> 8) & 0xFF), UInt8(v & 0xFF)])
}

/// Sequential reader over a byte buffer; every read returns nil if the data is too short.
public struct Reader {
    private let bytes: [UInt8]
    public private(set) var pos = 0

    public init(_ data: Data) { bytes = [UInt8](data) }

    public var remaining: Int { bytes.count - pos }

    public mutating func data(_ n: Int) -> Data? {
        guard n >= 0, pos + n <= bytes.count else { return nil }
        defer { pos += n }
        return Data(bytes[pos..<(pos + n)])
    }

    public mutating func u8() -> Int? {
        guard pos < bytes.count else { return nil }
        defer { pos += 1 }
        return Int(bytes[pos])
    }

    public mutating func u16() -> Int? {
        guard let a = u8(), let b = u8() else { return nil }
        return (a << 8) | b
    }

    public mutating func u32() -> Int? {
        guard let a = u16(), let b = u16() else { return nil }
        return (a << 16) | b
    }

    public mutating func rest() -> Data {
        let d = Data(bytes[pos...])
        pos = bytes.count
        return d
    }
}
