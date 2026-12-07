import Foundation
import UIKit
import UserNotifications
import VoxCore

final class AppModel: ObservableObject {
    @Published var state = UIState()

    let transport = BleTransport()
    let audio = AudioIO()
    let messenger: Messenger
    private let store: FileStateStore

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Vox", isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        let store = FileStateStore(dir: base)
        self.store = store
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
        messenger.onNotify = { title, body in
            let content = UNMutableNotificationContent()
            content.title = title
            content.body = body
            content.sound = .default
            UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
        }
    }

    func startMesh() {
        UIApplication.shared.isIdleTimerDisabled = true // iOS hides our Bluetooth service ID once the app is in the background
        audio.requestPermission()
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
        transport.start()
    }

    var myId: String { messenger.myId }
    var myFingerprint: String { messenger.myFingerprint }
}
