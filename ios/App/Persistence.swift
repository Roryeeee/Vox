import Foundation
import VoxCore

/// Keeps identity and app state as JSON files inside the app's private sandbox.
final class FileStateStore: StateStore {
    private struct StoredIdentity: Codable {
        let xPriv: Data
        let xPub: Data
        let edPriv: Data
        let edPub: Data
    }

    private let identityURL: URL
    private let stateURL: URL
    private let lock = NSLock()

    init(dir: URL) {
        identityURL = dir.appendingPathComponent("identity.json")
        stateURL = dir.appendingPathComponent("state.json")
    }

    func loadOrCreateIdentity() -> Identity {
        if let data = try? Data(contentsOf: identityURL), let s = try? JSONDecoder().decode(StoredIdentity.self, from: data) {
            return Identity(xPriv: s.xPriv, xPub: s.xPub, edPriv: s.edPriv, edPub: s.edPub)
        }
        let id = Crypto.newIdentity()
        let stored = StoredIdentity(xPriv: id.xPriv, xPub: id.xPub, edPriv: id.edPriv, edPub: id.edPub)
        if let data = try? JSONEncoder().encode(stored) {
            try? data.write(to: identityURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
        return id
    }

    func load() -> Snapshot? {
        guard let data = try? Data(contentsOf: stateURL) else { return nil }
        return try? JSONDecoder().decode(Snapshot.self, from: data)
    }

    func save(_ snapshot: Snapshot) {
        lock.lock()
        defer { lock.unlock() }
        if let data = try? JSONEncoder().encode(snapshot) {
            try? data.write(to: stateURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }

    func wipe() {
        lock.lock()
        defer { lock.unlock() }
        try? FileManager.default.removeItem(at: identityURL)
        try? FileManager.default.removeItem(at: stateURL)
    }
}
