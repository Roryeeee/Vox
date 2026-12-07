import Foundation
import VoxCore

/// Internet link through a public MQTT broker (over secure WebSocket). Everything sent is encrypted with a key
/// derived from the room passphrase, so the broker only sees opaque blobs on a hashed topic. See protocol/SPEC.md §8.
final class InternetTransport: NSObject, LinkTransport, ObservableObject {
    weak var listener: LinkTransportListener?
    @Published private(set) var status = "Off"

    private let queue = DispatchQueue(label: "vox.net")
    private let session = URLSession(configuration: .default)
    private let aad = Data("vox-net".utf8)

    // All of these are touched only on `queue`.
    private var task: URLSessionWebSocketTask?
    private var generation = 0
    private var enabled = false
    private var url = ""
    private var roomKey: Data?
    private var topic = ""
    private var up = false
    private var parser = MqttParser()

    private let lock = NSLock()
    private var upFlag = false // readable from any thread

    private func setStatus(_ text: String) {
        DispatchQueue.main.async { self.status = text }
    }

    private func setUp(_ value: Bool) {
        lock.lock()
        upFlag = value
        lock.unlock()
    }

    /// Call from any thread. Turns the internet link on or off, or changes room/broker.
    func configure(enable: Bool, brokerUrl: String, passphrase: String) {
        let wanted = enable && !passphrase.trimmingCharacters(in: .whitespaces).isEmpty && !brokerUrl.trimmingCharacters(in: .whitespaces).isEmpty
        if wanted { setStatus("Connecting…") } else { setStatus("Off") }
        DispatchQueue.global(qos: .userInitiated).async {
            let room = wanted ? Crypto.deriveRoom(passphrase) : nil
            self.queue.async {
                self.generation += 1
                let gen = self.generation
                self.task?.cancel(with: .normalClosure, reason: nil)
                self.task = nil
                if self.up {
                    self.up = false
                    self.setUp(false)
                    self.listener?.linkDown(netLinkId)
                }
                self.enabled = room != nil
                self.url = brokerUrl.trimmingCharacters(in: .whitespaces)
                self.roomKey = room?.key
                self.topic = room.map { "vox/v1/" + $0.roomId } ?? ""
                if room != nil { self.connect(gen) }
            }
        }
    }

    private func connect(_ gen: Int) {
        guard let u = URL(string: url), url.hasPrefix("ws") else {
            setStatus("Invalid server address")
            return
        }
        let t = session.webSocketTask(with: u, protocols: ["mqtt"])
        task = t
        parser = MqttParser()
        t.resume()
        t.send(.data(MqttCodec.connect(clientId: "vox" + Crypto.random(6).hex, keepAlive: 30))) { _ in }
        receiveLoop(t, gen)
    }

    private func receiveLoop(_ t: URLSessionWebSocketTask, _ gen: Int) {
        t.receive { [weak self] result in
            self?.queue.async {
                guard let self, gen == self.generation, self.task === t else { return }
                switch result {
                case .failure(let error):
                    self.down(gen, "Offline: " + error.localizedDescription)
                case .success(let message):
                    if case .data(let d) = message {
                        self.parser.feed(d) { type, flags, body in self.handle(gen, t, type, flags, body) }
                    }
                    self.receiveLoop(t, gen)
                }
            }
        }
    }

    private func handle(_ gen: Int, _ t: URLSessionWebSocketTask, _ type: Int, _ flags: Int, _ body: Data) {
        switch type {
        case 2: // CONNACK
            if body.count >= 2 && body[body.startIndex + 1] == 0 {
                t.send(.data(MqttCodec.subscribe(packetId: 1, topic: topic))) { _ in }
            } else {
                setStatus("Server refused the connection")
            }
        case 9: // SUBACK: we are in the room
            up = true
            setUp(true)
            setStatus("Connected")
            listener?.linkUp(netLinkId)
            schedulePing(gen, t)
        case 3: // PUBLISH
            guard let frame = MqttCodec.publishPayload(flags: flags, body: body), let key = roomKey, frame.count >= 12 + 16 else { return }
            guard let plain = Crypto.aeadOpen(key: key, nonce: frame.sub(0, 12), aad: aad, data: frame.sub(12, frame.count)) else { return }
            listener?.linkData(netLinkId, plain)
        default:
            break
        }
    }

    private func schedulePing(_ gen: Int, _ t: URLSessionWebSocketTask) {
        queue.asyncAfter(deadline: .now() + 20) { [weak self] in
            guard let self, gen == self.generation, self.task === t else { return }
            t.send(.data(MqttCodec.pingRequest())) { _ in }
            self.schedulePing(gen, t)
        }
    }

    private func down(_ gen: Int, _ reason: String) {
        guard gen == generation else { return }
        task?.cancel(with: .goingAway, reason: nil)
        task = nil
        if up {
            up = false
            setUp(false)
            listener?.linkDown(netLinkId)
        }
        guard enabled else { return }
        setStatus(reason + ". Retrying…")
        queue.asyncAfter(deadline: .now() + 5) { [weak self] in
            guard let self, gen == self.generation, self.enabled else { return }
            self.connect(gen)
        }
    }

    // MARK: LinkTransport

    func send(_ linkId: String, _ data: Data) {
        queue.async {
            guard self.up, let t = self.task, let key = self.roomKey else { return }
            let nonce = Crypto.random(12)
            guard let ct = Crypto.aeadSeal(key: key, nonce: nonce, aad: self.aad, plain: data) else { return }
            t.send(.data(MqttCodec.publish(topic: self.topic, payload: nonce + ct))) { _ in }
        }
    }

    func links() -> [String] {
        lock.lock()
        defer { lock.unlock() }
        return upFlag ? [netLinkId] : []
    }

    func isCentral(_ linkId: String) -> Bool { false }

    func disconnect(_ linkId: String) {}
}
