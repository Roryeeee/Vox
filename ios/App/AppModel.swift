import Foundation
import UIKit
import UserNotifications
import VoxCore

final class AppModel: ObservableObject {
    @Published var state = UIState()
    /// "Last time you looked at this chat", per conversation, for the unread badges.
    @Published var readMarks: [String: Int64] = (UserDefaults.standard.dictionary(forKey: "readMarks") as? [String: Int64]) ?? [:]

    let ble = BleTransport()
    let net = InternetTransport()
    let transport: CompositeTransport
    let audio = AudioIO()
    let messenger: Messenger
    private let store: FileStateStore

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Vox", isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        let store = FileStateStore(dir: base)
        self.store = store
        transport = CompositeTransport(ble: ble, net: net)
        let identity = store.loadOrCreateIdentity()
        messenger = Messenger(
            identity: identity,
            initial: store.load(),
            store: store,
            transport: transport,
            filesDir: base.appendingPathComponent("files", isDirectory: true)
        )
        messenger.onUpdate = { [weak self] s in DispatchQueue.main.async { self?.state = s } }
        messenger.onCallActive = { [weak self] _ in
            DispatchQueue.main.async {
                guard let self else { return }
                self.audio.startCall { frame in self.messenger.sendVoice(frame) }
            }
        }
        messenger.onCallEnded = { [weak self] in DispatchQueue.main.async { self?.audio.stopCall() } }
        messenger.onVoiceFrame = { [weak self] _, frame in self?.audio.onCallFrame(frame) }
        net.configure(enable: netEnabled, brokerUrl: netUrl, passphrase: netPassphrase)
        messenger.onNotify = { title, body in
            let content = UNMutableNotificationContent()
            content.title = title
            content.body = body
            content.sound = .default
            UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
        }
    }

    func markRead(_ convo: String) {
        readMarks[convo] = Int64(Date().timeIntervalSince1970 * 1000)
        UserDefaults.standard.set(readMarks, forKey: "readMarks")
    }

    func startMesh() {
        UIApplication.shared.isIdleTimerDisabled = true // iOS hides our Bluetooth service ID once the app is in the background
        audio.requestPermission()
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
        ble.start()
    }

    static let defaultBroker = "wss://broker.hivemq.com:8884/mqtt"
    var netEnabled: Bool { UserDefaults.standard.bool(forKey: "net.enabled") }
    var netUrl: String { UserDefaults.standard.string(forKey: "net.url") ?? AppModel.defaultBroker }
    var netPassphrase: String { UserDefaults.standard.string(forKey: "net.pass") ?? "" }

    func applyInternet(enabled: Bool, url: String, passphrase: String) {
        UserDefaults.standard.set(enabled, forKey: "net.enabled")
        UserDefaults.standard.set(url, forKey: "net.url")
        UserDefaults.standard.set(passphrase, forKey: "net.pass")
        net.configure(enable: enabled, brokerUrl: url, passphrase: passphrase)
    }

    var myId: String { messenger.myId }
    var myFingerprint: String { messenger.myFingerprint }
}
