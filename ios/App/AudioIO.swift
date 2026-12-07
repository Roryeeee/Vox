import AVFoundation
import Foundation
import VoxCore

/// Turns microphone buffers into 30 ms ADPCM frames (8 kHz mono).
private final class FrameEncoder {
    private let target = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 8000, channels: 1, interleaved: true)!
    private var converter: AVAudioConverter?
    private let encoder = Adpcm.Encoder()
    private var pending = [Int16]()
    private let onFrame: (Data) -> Void

    init(onFrame: @escaping (Data) -> Void) { self.onFrame = onFrame }

    func feed(_ buffer: AVAudioPCMBuffer) {
        if converter == nil || converter?.inputFormat != buffer.format {
            converter = AVAudioConverter(from: buffer.format, to: target)
        }
        guard let converter else { return }
        let capacity = AVAudioFrameCount(Double(buffer.frameLength) * 8000 / buffer.format.sampleRate) + 32
        guard let out = AVAudioPCMBuffer(pcmFormat: target, frameCapacity: capacity) else { return }
        var supplied = false
        var error: NSError?
        converter.convert(to: out, error: &error) { _, status in
            if supplied {
                status.pointee = .noDataNow
                return nil
            }
            supplied = true
            status.pointee = .haveData
            return buffer
        }
        guard error == nil, let channel = out.int16ChannelData else { return }
        pending.append(contentsOf: UnsafeBufferPointer(start: channel[0], count: Int(out.frameLength)))
        while pending.count >= Adpcm.frameSamples {
            let frame = Array(pending.prefix(Adpcm.frameSamples))
            pending.removeFirst(Adpcm.frameSamples)
            onFrame(encoder.encodeFrame(frame))
        }
    }
}

/// One audio engine for a live call: microphone (with echo cancellation) in, speaker out.
private final class CallAudio {
    private let engine = AVAudioEngine()
    private let player = AVAudioPlayerNode()
    private let playFormat = AVAudioFormat(standardFormatWithSampleRate: 8000, channels: 1)!
    private var encoder: FrameEncoder?
    private let lock = NSLock()
    private var scheduled = 0

    func start(onFrame: @escaping (Data) -> Void) throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .voiceChat, options: [.allowBluetooth])
        try session.setActive(true)
        try? session.overrideOutputAudioPort(.speaker) // loudspeaker by default
        let input = engine.inputNode
        try? input.setVoiceProcessingEnabled(true)
        engine.attach(player)
        engine.connect(player, to: engine.mainMixerNode, format: playFormat)
        let enc = FrameEncoder(onFrame: onFrame)
        encoder = enc
        input.installTap(onBus: 0, bufferSize: 2048, format: input.outputFormat(forBus: 0)) { buffer, _ in enc.feed(buffer) }
        engine.prepare()
        try engine.start()
        player.play()
    }

    func play(_ frame: Data) {
        guard let pcm = Adpcm.decodeFrame(frame),
              let buffer = AVAudioPCMBuffer(pcmFormat: playFormat, frameCapacity: AVAudioFrameCount(pcm.count)),
              let channel = buffer.floatChannelData?[0]
        else { return }
        buffer.frameLength = AVAudioFrameCount(pcm.count)
        for i in 0..<pcm.count { channel[i] = Float(pcm[i]) / 32768 }
        lock.lock()
        if scheduled > 12 {
            lock.unlock()
            return // too far behind: drop
        }
        scheduled += 1
        lock.unlock()
        player.scheduleBuffer(buffer) { [weak self] in
            self?.lock.lock()
            self?.scheduled -= 1
            self?.lock.unlock()
        }
    }

    func stop() {
        engine.inputNode.removeTap(onBus: 0)
        player.stop()
        engine.stop()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}

/// Push-to-talk recorder (no echo cancellation needed).
private final class ClipRecorder {
    private let engine = AVAudioEngine()
    private let lock = NSLock()
    private var data = Data()
    private var frames = 0
    private static let maxFrames = 500 // 15 seconds

    func start() throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetooth])
        try session.setActive(true)
        let enc = FrameEncoder { [weak self] frame in
            guard let self else { return }
            self.lock.lock()
            if self.frames < ClipRecorder.maxFrames {
                self.data.append(frame)
                self.frames += 1
            }
            self.lock.unlock()
        }
        let input = engine.inputNode
        input.installTap(onBus: 0, bufferSize: 2048, format: input.outputFormat(forBus: 0)) { buffer, _ in enc.feed(buffer) }
        engine.prepare()
        try engine.start()
    }

    func finish() -> Data? {
        engine.inputNode.removeTap(onBus: 0)
        engine.stop()
        lock.lock()
        let clip = data
        lock.unlock()
        return clip.count >= Adpcm.frameBytes * 15 ? clip : nil // at least ~0.45 s
    }
}

final class AudioIO {
    private var call: CallAudio?
    private var recorder: ClipRecorder?
    private var clipPlayer: AVAudioPlayer?

    func requestPermission() {
        AVAudioSession.sharedInstance().requestRecordPermission { _ in }
    }

    // MARK: calls

    func startCall(onFrame: @escaping (Data) -> Void) {
        stopCall()
        let c = CallAudio()
        do {
            try c.start(onFrame: onFrame)
            call = c
        } catch {
            call = nil
        }
    }

    func onCallFrame(_ frame: Data) { call?.play(frame) }

    /// Whether the app may use the microphone (shown on the call screen to help find problems).
    var micStatus: String {
        switch AVAudioSession.sharedInstance().recordPermission {
        case .granted: return "LIVE"
        case .denied: return "NO MIC ACCESS"
        default: return "ASKING"
        }
    }

    func stopCall() {
        call?.stop()
        call = nil
    }

    func setSpeaker(_ on: Bool) {
        try? AVAudioSession.sharedInstance().overrideOutputAudioPort(on ? .speaker : .none)
    }

    // MARK: push-to-talk clips

    func startClip() {
        let r = ClipRecorder()
        do {
            try r.start()
            recorder = r
        } catch {
            recorder = nil
        }
    }

    func finishClip() -> Data? {
        let clip = recorder?.finish()
        recorder = nil
        return clip
    }

    func playClip(path: String) {
        guard let adpcm = try? Data(contentsOf: URL(fileURLWithPath: path)) else { return }
        var pcm = [Int16]()
        var offset = 0
        while offset + Adpcm.frameBytes <= adpcm.count {
            guard let frame = Adpcm.decodeFrame(adpcm.sub(offset, offset + Adpcm.frameBytes)) else { break }
            pcm.append(contentsOf: frame)
            offset += Adpcm.frameBytes
        }
        guard !pcm.isEmpty else { return }
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
            try AVAudioSession.sharedInstance().setActive(true)
            let player = try AVAudioPlayer(data: AudioIO.wav(pcm))
            player.volume = 1.0
            clipPlayer = player
            player.play()
        } catch {
            clipPlayer = nil
        }
    }

    func clipSeconds(path: String) -> Double {
        let size = (try? FileManager.default.attributesOfItem(atPath: path)[.size] as? Int) ?? 0
        return Double(size / Adpcm.frameBytes) * Double(Adpcm.frameMs) / 1000
    }

    private static func wav(_ pcm: [Int16]) -> Data {
        func le32(_ v: Int) -> Data { Data([UInt8(v & 0xFF), UInt8((v >> 8) & 0xFF), UInt8((v >> 16) & 0xFF), UInt8((v >> 24) & 0xFF)]) }
        func le16(_ v: Int) -> Data { Data([UInt8(v & 0xFF), UInt8((v >> 8) & 0xFF)]) }
        let size = pcm.count * 2
        var d = Data()
        d.append(Data("RIFF".utf8))
        d.append(le32(36 + size))
        d.append(Data("WAVEfmt ".utf8))
        d.append(le32(16))
        d.append(le16(1))
        d.append(le16(1))
        d.append(le32(8000))
        d.append(le32(16000))
        d.append(le16(2))
        d.append(le16(16))
        d.append(Data("data".utf8))
        d.append(le32(size))
        for s in pcm { d.append(le16(Int(UInt16(bitPattern: s)))) }
        return d
    }
}
