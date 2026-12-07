import Foundation

/// IMA ADPCM, 8 kHz mono, 240-sample frames. Frame = predictor(2) index(1) + 120 bytes. See protocol/SPEC.md §6.
public enum Adpcm {
    public static let frameSamples = 240
    public static let frameBytes = 123
    public static let frameMs = 30

    private static let steps: [Int] = [
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80,
        88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598,
        658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327,
        3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289,
        16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    ]
    private static let indexAdjust: [Int] = [-1, -1, -1, -1, 2, 4, 6, 8]

    private static func predict(_ pred: Int, _ step: Int, _ code: Int) -> Int {
        var diffq = step >> 3
        if code & 4 != 0 { diffq += step }
        if code & 2 != 0 { diffq += step >> 1 }
        if code & 1 != 0 { diffq += step >> 2 }
        let v = (code & 8 != 0) ? pred - diffq : pred + diffq
        return min(32767, max(-32768, v))
    }

    private static func nextIndex(_ index: Int, _ code: Int) -> Int {
        min(88, max(0, index + indexAdjust[code & 7]))
    }

    public final class Encoder {
        private var pred = 0
        private var index = 0

        public init() {}

        public func encodeFrame(_ pcm: [Int16]) -> Data {
            precondition(pcm.count == Adpcm.frameSamples)
            var out = [UInt8](repeating: 0, count: Adpcm.frameBytes)
            let p16 = UInt16(bitPattern: Int16(truncatingIfNeeded: pred))
            out[0] = UInt8(p16 >> 8)
            out[1] = UInt8(p16 & 0xFF)
            out[2] = UInt8(index)
            var i = 0
            while i < Adpcm.frameSamples {
                let lo = encodeSample(Int(pcm[i]))
                let hi = encodeSample(Int(pcm[i + 1]))
                out[3 + i / 2] = UInt8(lo | (hi << 4))
                i += 2
            }
            return Data(out)
        }

        private func encodeSample(_ sample: Int) -> Int {
            let step = Adpcm.steps[index]
            var diff = sample - pred
            var code = 0
            if diff < 0 {
                code = 8
                diff = -diff
            }
            var temp = step
            if diff >= temp {
                code |= 4
                diff -= temp
            }
            temp >>= 1
            if diff >= temp {
                code |= 2
                diff -= temp
            }
            temp >>= 1
            if diff >= temp { code |= 1 }
            pred = Adpcm.predict(pred, step, code)
            index = Adpcm.nextIndex(index, code)
            return code
        }
    }

    public static func decodeFrame(_ frame: Data) -> [Int16]? {
        guard frame.count == frameBytes else { return nil }
        let b = [UInt8](frame)
        var pred = Int(Int16(bitPattern: (UInt16(b[0]) << 8) | UInt16(b[1])))
        var index = min(88, Int(b[2]))
        var out = [Int16](repeating: 0, count: frameSamples)
        for i in 0..<frameSamples {
            let byte = Int(b[3 + i / 2])
            let code = (i % 2 == 0) ? (byte & 0x0F) : (byte >> 4)
            pred = predict(pred, steps[index], code)
            index = nextIndex(index, code)
            out[i] = Int16(pred)
        }
        return out
    }
}
