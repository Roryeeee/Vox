import Foundation

public struct PeerInfo: Codable, Identifiable {
    public let id: String
    public var nick: String
    public let xPub: Data
    public let edPub: Data
    public var lastSeen: Int64
    public var online: Bool
}

public struct Group: Codable, Identifiable {
    public let id: String
    public var name: String
    public var epoch: Int
    public var key: Data
    public var members: [String]
    public var owner: String
}

public enum MsgKind {
    public static let text = 0
    public static let image = 1
    public static let voice = 2
    public static let system = 3
}

public enum MsgStatus {
    public static let sending = 0
    public static let sent = 1
    public static let delivered = 2
    public static let failed = 3
}

public struct ChatMessage: Codable, Identifiable, Equatable {
    public let id: String
    public let convo: String
    public let senderId: String
    public let senderName: String
    public var text: String
    public let kind: Int
    public var filePath: String?
    public let ts: Int64
    public let outgoing: Bool
    public var status: Int
    public var progress: Int
}

public struct OutItem: Codable {
    public let peerId: String
    public let msgId: String
    public let inner: Data
    public let createdAt: Int64
    public var lastAttempt: Int64
    public var attempts: Int
}

public struct SentFile: Codable {
    public let key: Data
    public let path: String
    public let chunks: Int
    public let size: Int
}

public enum CallState {
    public static let outRinging = 0
    public static let inRinging = 1
    public static let active = 2
}

public struct CallInfo: Equatable {
    public let callId: Int
    public let peerId: String
    public let peerName: String
    public let outgoing: Bool
    public let state: Int
    public let startedAt: Int64
    public let framesSent: Int
    public let framesReceived: Int
}

public struct Snapshot: Codable {
    public var nickname: String
    public var peers: [PeerInfo]
    public var groups: [Group]
    public var messages: [String: [ChatMessage]]
    public var outbox: [OutItem]
    public var sentFiles: [String: SentFile]

    public init(nickname: String, peers: [PeerInfo], groups: [Group], messages: [String: [ChatMessage]], outbox: [OutItem], sentFiles: [String: SentFile]) {
        self.nickname = nickname
        self.peers = peers
        self.groups = groups
        self.messages = messages
        self.outbox = outbox
        self.sentFiles = sentFiles
    }
}

public protocol StateStore: AnyObject {
    func save(_ snapshot: Snapshot)
    func wipe()
}

/// Everything the UI needs, copied out of the core queue.
public struct UIState {
    public var peers: [PeerInfo] = []
    public var messages: [String: [ChatMessage]] = [:]
    public var groups: [Group] = []
    public var call: CallInfo?
    public var linkCount = 0
    public var nickname = ""
    public init() {}
}
