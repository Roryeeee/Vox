import Foundation

/// The application layer: peers, chats, groups, files, receipts, outbox and calls.
/// Every piece of mutable state is touched only on `core` (a serial queue), so no locks are needed.
public final class Messenger: LinkTransportListener {
    public static let mesh = "mesh"
    public static let mimeVoice = "audio/x-vox-adpcm"
    public static let mimeImage = "image/jpeg"

    static let kindText = 1
    static let kindReceipt = 2
    static let kindInvite = 3
    static let kindFile = 4

    static let callOffer = 1
    static let callAnswer = 2
    static let callReject = 3
    static let callEnd = 4

    static let chunkSize = 1024
    static let maxFileBytes = 200_000
    static let maxPerConvo = 300

    // Hooks set by the platform layer. Called on the core queue.
    public var onUpdate: ((UIState) -> Void)?
    public var onNotify: ((String, String) -> Void)?
    public var onCallActive: ((CallInfo) -> Void)?
    public var onCallEnded: (() -> Void)?
    public var onVoiceFrame: ((Int, Data) -> Void)?
    public var log: (String) -> Void = { _ in }

    public let myId: String
    public let myFingerprint: String

    private let identity: Identity
    private let store: StateStore?
    private let transport: LinkTransport
    private let filesDir: URL
    private let core = DispatchQueue(label: "vox.core")
    private let clock: () -> Int64
    private var timer: DispatchSourceTimer?
    private var router: MeshRouter!

    private final class Incoming {
        let fileId: Data
        let key: Data
        let chunks: Int
        let fromId: String
        let msgId: String
        let privateMsg: Bool
        let createdAt: Int64
        var received: [Data?]
        var count = 0
        var lastProgress: Int64

        init(fileId: Data, key: Data, chunks: Int, fromId: String, msgId: String, privateMsg: Bool, createdAt: Int64) {
            self.fileId = fileId
            self.key = key
            self.chunks = chunks
            self.fromId = fromId
            self.msgId = msgId
            self.privateMsg = privateMsg
            self.createdAt = createdAt
            self.received = Array(repeating: nil, count: chunks)
            self.lastProgress = createdAt
        }
    }

    private final class ActiveCall {
        let callId: Int
        let peerId: String
        let outgoing: Bool
        var state: Int
        let key: Data
        let createdAt: Int64
        var offerPayload: Data?
        var seq = 0
        var lastVoiceAt: Int64 = 0
        var lastOfferAt: Int64 = 0
        var sent = 0
        var received = 0

        init(callId: Int, peerId: String, outgoing: Bool, state: Int, key: Data, createdAt: Int64) {
            self.callId = callId
            self.peerId = peerId
            self.outgoing = outgoing
            self.state = state
            self.key = key
            self.createdAt = createdAt
        }
    }

    private var peerMap = [String: PeerInfo]()
    private var groupMap = [String: Group]()
    private var groupOrder = [String]()
    private var msgMap = [String: [ChatMessage]]()
    private var outbox = [OutItem]()
    private var sentFiles = [String: SentFile]()
    private var incoming = [String: Incoming]()
    private var linkPeer = [String: String]()
    private var redundant = Set<String>()
    private var nick: String
    private var activeCall: ActiveCall?
    private var tickCount = 0
    private var dirty = false
    private var uiDirty = true

    public init(identity: Identity, initial: Snapshot?, store: StateStore?, transport: LinkTransport, filesDir: URL,
                clock: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }) {
        self.identity = identity
        self.store = store
        self.transport = transport
        self.filesDir = filesDir
        self.clock = clock
        self.myId = identity.idHex
        self.myFingerprint = Crypto.fingerprint(xPub: identity.xPub, edPub: identity.edPub)
        self.nick = "anon" + String(Int.random(in: 1000...9999))
        if let initial {
            nick = initial.nickname
            for p in initial.peers { peerMap[p.id] = p }
            for g in initial.groups { groupMap[g.id] = g; groupOrder.append(g.id) }
            msgMap = initial.messages
            outbox = initial.outbox
            sentFiles = initial.sentFiles
        }
        try? FileManager.default.createDirectory(at: filesDir, withIntermediateDirectories: true)
        self.router = MeshRouter(
            myId: identity.id,
            linkSender: { [weak self] link, data in self?.transport.send(link, data) },
            activeLinks: { [weak self] in
                guard let self else { return [] }
                return self.transport.links().filter { !self.redundant.contains($0) }
            },
            deliver: { [weak self] packet, link in self?.onPacket(packet, link) },
            clock: clock
        )
        transport.listener = self
        let t = DispatchSource.makeTimerSource(queue: core)
        t.schedule(deadline: .now() + 1, repeating: 1)
        t.setEventHandler { [weak self] in self?.tick() }
        t.resume()
        timer = t
        core.async { [weak self] in self?.flush() }
    }

    private func post(_ block: @escaping () -> Void) {
        core.async { [weak self] in
            block()
            self?.flush()
        }
    }

    private func flush() {
        if uiDirty { publish() }
    }

    private func publish() {
        uiDirty = false
        var state = UIState()
        state.peers = peerMap.values.sorted {
            if $0.online != $1.online { return $0.online }
            return $0.nick.lowercased() < $1.nick.lowercased()
        }
        state.messages = msgMap
        state.groups = groupOrder.compactMap { groupMap[$0] }
        state.call = activeCall.map { callInfo($0) }
        state.linkCount = transport.links().count
        state.nickname = nick
        onUpdate?(state)
    }

    // MARK: transport events

    public func linkUp(_ linkId: String) {
        post { [weak self] in
            guard let self else { return }
            self.uiDirty = true
            self.core.asyncAfter(deadline: .now() + 0.7) { [weak self] in
                self?.sendAnnounce()
                self?.flush()
            }
        }
    }

    public func linkDown(_ linkId: String) {
        post { [weak self] in
            self?.linkPeer.removeValue(forKey: linkId)
            self?.redundant.remove(linkId)
            self?.uiDirty = true
        }
    }

    public func linkData(_ linkId: String, _ data: Data) {
        post { [weak self] in self?.router.receive(linkId: linkId, bytes: data) }
    }

    // MARK: periodic work

    private func tick() {
        tickCount += 1
        let t = clock()
        if tickCount % 10 == 0 { sendAnnounce() }
        for (id, p) in peerMap {
            let online = t - p.lastSeen < 35_000
            if online != p.online {
                var q = p
                q.online = online
                peerMap[id] = q
                uiDirty = true
            }
        }
        if tickCount % 5 == 0 { retryOutbox(now: t, minGap: 12_000, onlyPeer: nil) }
        checkTransfers(t)
        checkCall(t)
        if dirty && tickCount % 2 == 0 { persist() }
        flush()
    }

    private func persist() {
        dirty = false
        store?.save(Snapshot(nickname: nick, peers: Array(peerMap.values), groups: groupOrder.compactMap { groupMap[$0] },
                             messages: msgMap, outbox: outbox, sentFiles: sentFiles))
    }

    // MARK: packets out

    private func build(_ type: Int, recipient: Data?, payload: Data, ttl: Int = Wire.defaultTTL, sign: Bool = true) -> Packet {
        let p = Packet(type: type, ttl: ttl, timestamp: router.nextTimestamp(), sender: identity.id, recipient: recipient, payload: payload)
        if sign, let sig = Crypto.sign(edPriv: identity.edPriv, data: p.signingBytes()) { return p.withSignature(sig) }
        return p
    }

    private func sendAnnounce() {
        let nickBytes = Data(nick.utf8.prefix(32))
        let payload = cat(identity.xPub, identity.edPub, Data([UInt8(nickBytes.count)]), nickBytes)
        router.send(build(PacketType.announce, recipient: nil, payload: payload))
    }

    private func verify(_ p: Packet, _ peer: PeerInfo) -> Bool {
        guard let sig = p.signature else { return false }
        return Crypto.verify(edPub: peer.edPub, data: p.signingBytes(), sig: sig)
    }

    // MARK: packets in

    private func onPacket(_ p: Packet, _ linkId: String?) {
        switch p.type {
        case PacketType.announce: onAnnounce(p, linkId)
        case PacketType.publicMsg: onPublic(p)
        case PacketType.privateMsg: onPrivate(p)
        case PacketType.groupMsg: onGroup(p)
        case PacketType.fileChunk: onFileChunk(p)
        case PacketType.fileNack: onFileNack(p)
        case PacketType.call: onCallPacket(p)
        case PacketType.voice: onVoice(p)
        default: break
        }
    }

    private func onAnnounce(_ p: Packet, _ linkId: String?) {
        var r = Reader(p.payload)
        guard let xPub = r.data(32), let edPub = r.data(32), let nickLen = r.u8(), let nickData = r.data(nickLen), r.remaining == 0 else { return }
        guard Crypto.peerId(xPub) == p.sender else { return }
        guard let sig = p.signature, Crypto.verify(edPub: edPub, data: p.signingBytes(), sig: sig) else { return }
        let name = String(decoding: nickData, as: UTF8.self)
        let id = p.sender.hex
        let existing = peerMap[id]
        if let existing, existing.xPub != xPub { return } // identity change: ignore
        let wasOnline = existing?.online ?? false
        peerMap[id] = PeerInfo(id: id, nick: name, xPub: xPub, edPub: edPub, lastSeen: clock(), online: true)
        uiDirty = true
        dirty = true
        if p.ttl == Wire.defaultTTL, let linkId, linkId != netLinkId {
            linkPeer[linkId] = id
            resolveDuplicateLinks(id)
        }
        if !wasOnline { retryOutbox(now: clock(), minGap: 2_000, onlyPeer: id) }
    }

    /// Keep one link per neighbour: the one where the lower peer ID is the central.
    private func resolveDuplicateLinks(_ peerId: String) {
        let live = Set(transport.links())
        let links = linkPeer.filter { $0.value == peerId && live.contains($0.key) }.map { $0.key }.sorted()
        guard links.count >= 2 else { return }
        let iAmLower = myId < peerId
        let keep = links.first { transport.isCentral($0) == iAmLower } ?? links[0]
        for l in links where l != keep {
            redundant.insert(l)
            if transport.isCentral(l) { transport.disconnect(l) }
        }
        redundant.remove(keep)
    }

    // MARK: chat

    public func sendText(convo: String, text: String) {
        post { [weak self] in
            guard let self else { return }
            let body = String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1000))
            if body.isEmpty { return }
            if convo == Messenger.mesh {
                let pub = String(body.prefix(500))
                let packet = self.build(PacketType.publicMsg, recipient: nil, payload: Data(pub.utf8))
                self.router.send(packet)
                self.addMessage(ChatMessage(id: self.myId + ":" + String(packet.timestamp), convo: convo, senderId: self.myId, senderName: self.nick,
                                            text: pub, kind: MsgKind.text, filePath: nil, ts: self.clock(), outgoing: true, status: MsgStatus.sent, progress: 100))
            } else if convo.hasPrefix("dm:") {
                let peerId = String(convo.dropFirst(3))
                let msgId = Crypto.random(8)
                let inner = cat(Data([UInt8(Messenger.kindText)]), msgId, Data(body.utf8))
                self.addMessage(ChatMessage(id: msgId.hex, convo: convo, senderId: self.myId, senderName: self.nick, text: body, kind: MsgKind.text,
                                            filePath: nil, ts: self.clock(), outgoing: true, status: MsgStatus.sending, progress: 100))
                self.enqueuePrivate(peerId, msgId.hex, inner)
            } else if convo.hasPrefix("grp:") {
                guard let g = self.groupMap[String(convo.dropFirst(4))] else { return }
                let msgId = Crypto.random(8)
                self.sendGroupInner(g, cat(Data([UInt8(Messenger.kindText)]), msgId, Data(body.utf8)))
                self.addMessage(ChatMessage(id: msgId.hex, convo: convo, senderId: self.myId, senderName: self.nick, text: body, kind: MsgKind.text,
                                            filePath: nil, ts: self.clock(), outgoing: true, status: MsgStatus.sent, progress: 100))
            }
        }
    }

    private func onPublic(_ p: Packet) {
        guard let peer = peerMap[p.sender.hex], verify(p, peer) else { return }
        let id = peer.id + ":" + String(p.timestamp)
        if findMessage(id) != nil { return }
        let text = String(String(decoding: p.payload, as: UTF8.self).prefix(500))
        addMessage(ChatMessage(id: id, convo: Messenger.mesh, senderId: peer.id, senderName: peer.nick, text: text, kind: MsgKind.text,
                               filePath: nil, ts: clock(), outgoing: false, status: MsgStatus.delivered, progress: 100))
        onNotify?("Mesh · " + peer.nick, text)
    }

    // MARK: private messages

    private func enqueuePrivate(_ peerId: String, _ msgId: String, _ inner: Data) {
        var item = OutItem(peerId: peerId, msgId: msgId, inner: inner, createdAt: clock(), lastAttempt: 0, attempts: 0)
        trySend(&item)
        outbox.append(item)
        if outbox.count > 300 { outbox.removeFirst() }
        dirty = true
    }

    private func trySend(_ item: inout OutItem) {
        guard let peer = peerMap[item.peerId], let rid = Data(hex: item.peerId),
              let sealed = Crypto.sealTo(recipientXPub: peer.xPub, senderId: identity.id, recipientId: rid, plain: item.inner)
        else { return }
        router.send(build(PacketType.privateMsg, recipient: rid, payload: sealed))
        item.lastAttempt = clock()
        item.attempts += 1
        if !transport.links().isEmpty {
            updateMessage(item.msgId) { if $0.status == MsgStatus.sending { $0.status = MsgStatus.sent } }
        }
    }

    private func retryOutbox(now: Int64, minGap: Int64, onlyPeer: String?) {
        let weekAgo = now - 7 * 24 * 3600 * 1000
        outbox.removeAll { $0.createdAt < weekAgo }
        for i in outbox.indices {
            if let onlyPeer, outbox[i].peerId != onlyPeer { continue }
            guard let peer = peerMap[outbox[i].peerId], peer.online else { continue }
            if now - outbox[i].lastAttempt >= minGap { trySend(&outbox[i]) }
        }
    }

    private func sendReceipt(_ peerId: String, _ msgId: Data, _ status: Int) {
        guard let peer = peerMap[peerId], let rid = Data(hex: peerId) else { return }
        let inner = cat(Data([UInt8(Messenger.kindReceipt)]), msgId, Data([UInt8(status)]))
        guard let sealed = Crypto.sealTo(recipientXPub: peer.xPub, senderId: identity.id, recipientId: rid, plain: inner) else { return }
        router.send(build(PacketType.privateMsg, recipient: rid, payload: sealed))
    }

    private func onPrivate(_ p: Packet) {
        guard let peer = peerMap[p.sender.hex], verify(p, peer),
              let inner = Crypto.openSealed(myXPriv: identity.xPriv, myId: identity.id, senderId: p.sender, data: p.payload)
        else { return }
        handleInner(peer, inner, privateMsg: true, convo: "dm:" + peer.id)
    }

    private func handleInner(_ peer: PeerInfo, _ inner: Data, privateMsg: Bool, convo: String) {
        guard !inner.isEmpty else { return }
        switch Int(inner[inner.startIndex]) {
        case Messenger.kindText:
            guard inner.count >= 9 else { return }
            let msgId = inner.sub(1, 9)
            let text = String(decoding: inner.sub(9, inner.count), as: UTF8.self)
            if findMessage(msgId.hex) == nil {
                addMessage(ChatMessage(id: msgId.hex, convo: convo, senderId: peer.id, senderName: peer.nick, text: text, kind: MsgKind.text,
                                       filePath: nil, ts: clock(), outgoing: false, status: MsgStatus.delivered, progress: 100))
                let title = privateMsg ? peer.nick : ((groupMap[String(convo.dropFirst(4))]?.name ?? "Group") + " · " + peer.nick)
                onNotify?(title, text)
            }
            if privateMsg { sendReceipt(peer.id, msgId, 1) }
        case Messenger.kindReceipt:
            guard privateMsg, inner.count >= 10 else { return }
            let msgId = inner.sub(1, 9).hex
            outbox.removeAll { $0.msgId == msgId }
            updateMessage(msgId) { $0.status = MsgStatus.delivered }
            dirty = true
        case Messenger.kindInvite:
            if privateMsg { handleInvite(peer, inner) }
        case Messenger.kindFile:
            handleFileMeta(peer, inner, privateMsg: privateMsg, convo: convo)
        default:
            break
        }
    }

    // MARK: groups

    public func createGroup(name: String, memberIds: [String]) {
        post { [weak self] in
            guard let self else { return }
            let gid = Crypto.random(8).hex
            var members = [self.myId]
            for m in memberIds where m != self.myId && !members.contains(m) { members.append(m) }
            let trimmed = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(32))
            let g = Group(id: gid, name: trimmed.isEmpty ? "Group" : trimmed, epoch: 1, key: Crypto.random(32), members: members, owner: self.myId)
            self.groupMap[gid] = g
            self.groupOrder.append(gid)
            self.addMessage(self.sys("grp:" + gid, "You created \"" + g.name + "\""))
            for m in members where m != self.myId { self.sendInvite(g, m) }
            self.uiDirty = true
            self.dirty = true
        }
    }

    public func removeMember(gid: String, memberId: String) {
        post { [weak self] in
            guard let self, let g = self.groupMap[gid], g.owner == self.myId, memberId != self.myId else { return }
            var ng = g
            ng.epoch = (g.epoch + 1) & 0xFF
            ng.key = Crypto.random(32)
            ng.members = g.members.filter { $0 != memberId }
            self.groupMap[gid] = ng
            self.outbox.removeAll { $0.peerId == memberId && !$0.inner.isEmpty && Int($0.inner[$0.inner.startIndex]) == Messenger.kindInvite }
            let name = self.peerMap[memberId]?.nick ?? String(memberId.prefix(6))
            self.addMessage(self.sys("grp:" + gid, name + " was removed"))
            for m in ng.members where m != self.myId { self.sendInvite(ng, m) }
            self.uiDirty = true
            self.dirty = true
        }
    }

    private func sendInvite(_ g: Group, _ memberId: String) {
        let name = Data(g.name.utf8.prefix(60))
        let msgId = Crypto.random(8)
        let gidData = Data(hex: g.id) ?? Data()
        var inner = cat(Data([UInt8(Messenger.kindInvite)]), msgId, gidData, Data([UInt8(g.epoch)]), g.key)
        inner.append(cat(Data([UInt8(name.count)]), name, Data([UInt8(g.members.count)])))
        for m in g.members { inner.append(Data(hex: m) ?? Data()) }
        enqueuePrivate(memberId, msgId.hex, inner)
    }

    private func handleInvite(_ peer: PeerInfo, _ inner: Data) {
        var r = Reader(inner.sub(1, inner.count))
        guard let msgId = r.data(8), let gidData = r.data(8), let epoch = r.u8(), let key = r.data(32),
              let nameLen = r.u8(), let nameData = r.data(nameLen), let count = r.u8()
        else { return }
        var members = [String]()
        for _ in 0..<count {
            guard let m = r.data(8) else { return }
            members.append(m.hex)
        }
        let gid = gidData.hex
        let name = String(decoding: nameData, as: UTF8.self)
        sendReceipt(peer.id, msgId, 1)
        let existing = groupMap[gid]
        if let existing {
            guard existing.owner == peer.id else { return }
            let delta = (epoch - existing.epoch) & 0xFF
            guard delta >= 1 && delta <= 127 else { return }
        }
        if !members.contains(myId) {
            if existing != nil {
                groupMap.removeValue(forKey: gid)
                groupOrder.removeAll { $0 == gid }
                addMessage(sys("grp:" + gid, "You were removed from this group"))
                uiDirty = true
            }
            return
        }
        groupMap[gid] = Group(id: gid, name: name, epoch: epoch, key: key, members: members, owner: existing?.owner ?? peer.id)
        if existing == nil {
            groupOrder.append(gid)
            addMessage(sys("grp:" + gid, peer.nick + " added you to \"" + name + "\""))
            onNotify?("New group", peer.nick + " added you to \"" + name + "\"")
        }
        uiDirty = true
        dirty = true
    }

    private func groupAad(_ gid: Data, _ epoch: Int, _ sender: Data) -> Data {
        gid + Data([UInt8(epoch & 0xFF)]) + sender
    }

    private func sendGroupInner(_ g: Group, _ inner: Data) {
        guard let gid = Data(hex: g.id) else { return }
        let nonce = Crypto.random(12)
        guard let ct = Crypto.aeadSeal(key: g.key, nonce: nonce, aad: groupAad(gid, g.epoch, identity.id), plain: inner) else { return }
        router.send(build(PacketType.groupMsg, recipient: nil, payload: cat(gid, Data([UInt8(g.epoch & 0xFF)]), nonce, ct)))
    }

    private func onGroup(_ p: Packet) {
        let pl = p.payload
        guard pl.count >= 8 + 1 + 12 + 16, let peer = peerMap[p.sender.hex], verify(p, peer) else { return }
        let gid = pl.sub(0, 8)
        guard let g = groupMap[gid.hex] else { return }
        let epoch = Int(pl[pl.startIndex + 8])
        guard epoch == g.epoch, g.members.contains(peer.id) else { return }
        let nonce = pl.sub(9, 21)
        guard let inner = Crypto.aeadOpen(key: g.key, nonce: nonce, aad: groupAad(gid, epoch, p.sender), data: pl.sub(21, pl.count)) else { return }
        handleInner(peer, inner, privateMsg: false, convo: "grp:" + g.id)
    }

    private func sys(_ convo: String, _ text: String) -> ChatMessage {
        ChatMessage(id: "sys:" + Crypto.random(6).hex, convo: convo, senderId: "", senderName: "", text: text, kind: MsgKind.system,
                    filePath: nil, ts: clock(), outgoing: false, status: MsgStatus.delivered, progress: 100)
    }

    // MARK: files, photos and voice notes

    public func sendFile(convo: String, mime: String, name: String, data: Data) {
        post { [weak self] in
            guard let self else { return }
            if data.isEmpty || data.count > Messenger.maxFileBytes {
                self.addMessage(self.sys(convo, "File too large (max \(Messenger.maxFileBytes / 1000) KB)"))
                return
            }
            if convo == Messenger.mesh { return }
            let fileId = Crypto.random(8)
            let key = Crypto.random(32)
            let chunks = (data.count + Messenger.chunkSize - 1) / Messenger.chunkSize
            let url = self.filesDir.appendingPathComponent(fileId.hex)
            do { try data.write(to: url) } catch { return }
            self.sentFiles[fileId.hex] = SentFile(key: key, path: url.path, chunks: chunks, size: data.count)

            let msgId = Crypto.random(8)
            let mimeBytes = Data(mime.utf8)
            let nameBytes = Data(name.utf8.prefix(60))
            var inner = cat(Data([UInt8(Messenger.kindFile)]), msgId, fileId, key)
            inner.append(cat(be32(data.count), be16(chunks), be16(Messenger.chunkSize)))
            inner.append(cat(Data([UInt8(mimeBytes.count)]), mimeBytes, nameBytes))
            let kind = mime.hasPrefix("image/") ? MsgKind.image : (mime.hasPrefix("audio/") ? MsgKind.voice : MsgKind.text)
            self.addMessage(ChatMessage(id: msgId.hex, convo: convo, senderId: self.myId, senderName: self.nick, text: name, kind: kind,
                                        filePath: url.path, ts: self.clock(), outgoing: true, status: MsgStatus.sending, progress: 100))
            if convo.hasPrefix("dm:") {
                self.enqueuePrivate(String(convo.dropFirst(3)), msgId.hex, inner)
            } else {
                guard let g = self.groupMap[String(convo.dropFirst(4))] else { return }
                self.sendGroupInner(g, inner)
                self.updateMessage(msgId.hex) { $0.status = MsgStatus.sent }
            }
            self.sendChunks(fileId.hex, Array(0..<chunks))
        }
    }

    private func sendChunks(_ fileIdHex: String, _ indexes: [Int]) {
        guard let sf = sentFiles[fileIdHex], let data = try? Data(contentsOf: URL(fileURLWithPath: sf.path)),
              let fileId = Data(hex: fileIdHex) else { return }
        for i in indexes where i >= 0 && i < sf.chunks {
            let chunk = data.sub(i * Messenger.chunkSize, min(data.count, (i + 1) * Messenger.chunkSize))
            guard let ct = Crypto.aeadSeal(key: sf.key, nonce: Crypto.fileNonce(fileId: fileId, index: i), aad: fileId, plain: chunk) else { continue }
            router.send(build(PacketType.fileChunk, recipient: nil, payload: fileId + be16(i) + ct, sign: false))
        }
    }

    private func handleFileMeta(_ peer: PeerInfo, _ inner: Data, privateMsg: Bool, convo: String) {
        var r = Reader(inner.sub(1, inner.count))
        guard let msgId = r.data(8), let fileId = r.data(8), let key = r.data(32), let size = r.u32(), let chunks = r.u16(),
              r.u16() != nil, let mimeLen = r.u8(), let mimeData = r.data(mimeLen)
        else { return }
        let mime = String(decoding: mimeData, as: UTF8.self)
        let name = String(decoding: r.rest(), as: UTF8.self)
        guard size > 0, size <= Messenger.maxFileBytes, chunks > 0, chunks <= 400 else { return }
        if let existing = findMessage(msgId.hex) {
            if privateMsg && existing.filePath != nil { sendReceipt(peer.id, msgId, 1) }
            return
        }
        let kind = mime.hasPrefix("image/") ? MsgKind.image : (mime.hasPrefix("audio/") ? MsgKind.voice : MsgKind.text)
        addMessage(ChatMessage(id: msgId.hex, convo: convo, senderId: peer.id, senderName: peer.nick, text: name, kind: kind,
                               filePath: nil, ts: clock(), outgoing: false, status: MsgStatus.delivered, progress: 0))
        incoming[fileId.hex] = Incoming(fileId: fileId, key: key, chunks: chunks, fromId: peer.id, msgId: msgId.hex, privateMsg: privateMsg, createdAt: clock())
        onNotify?(peer.nick, kind == MsgKind.image ? "sent a photo" : (kind == MsgKind.voice ? "sent a voice note" : "sent a file"))
    }

    private func onFileChunk(_ p: Packet) {
        let pl = p.payload
        guard pl.count >= 10 + 16, let inc = incoming[pl.sub(0, 8).hex] else { return }
        let index = pl.u16(8)
        guard index < inc.chunks, inc.received[index] == nil else { return }
        inc.received[index] = pl.sub(10, pl.count)
        inc.count += 1
        inc.lastProgress = clock()
        if inc.count == inc.chunks {
            finishIncoming(inc)
        } else {
            let percent = inc.count * 100 / inc.chunks
            updateMessage(inc.msgId) { $0.progress = percent }
        }
    }

    private func finishIncoming(_ inc: Incoming) {
        var out = Data()
        for i in 0..<inc.chunks {
            guard let enc = inc.received[i] else { return }
            guard let plain = Crypto.aeadOpen(key: inc.key, nonce: Crypto.fileNonce(fileId: inc.fileId, index: i), aad: inc.fileId, data: enc) else {
                inc.received[i] = nil // corrupted: ask for it again
                inc.count -= 1
                return
            }
            out.append(plain)
        }
        let url = filesDir.appendingPathComponent("in_" + inc.fileId.hex)
        do { try out.write(to: url) } catch { return }
        incoming.removeValue(forKey: inc.fileId.hex)
        updateMessage(inc.msgId) {
            $0.filePath = url.path
            $0.progress = 100
        }
        if inc.privateMsg, let id = Data(hex: inc.msgId) { sendReceipt(inc.fromId, id, 1) }
    }

    private func checkTransfers(_ now: Int64) {
        for inc in Array(incoming.values) {
            if now - inc.createdAt > 240_000 {
                incoming.removeValue(forKey: inc.fileId.hex)
                updateMessage(inc.msgId) { $0.status = MsgStatus.failed }
                continue
            }
            if now - inc.lastProgress > 4_000 {
                let missing = (0..<inc.chunks).filter { inc.received[$0] == nil }.prefix(40)
                if !missing.isEmpty, peerMap[inc.fromId] != nil, let rid = Data(hex: inc.fromId) {
                    var payload = cat(inc.fileId, Data([UInt8(missing.count)]))
                    for m in missing { payload.append(be16(m)) }
                    router.send(build(PacketType.fileNack, recipient: rid, payload: payload, sign: false))
                }
                inc.lastProgress = now
            }
        }
    }

    private func onFileNack(_ p: Packet) {
        let pl = p.payload
        guard pl.count >= 9 else { return }
        let count = Int(pl[pl.startIndex + 8])
        guard pl.count >= 9 + count * 2 else { return }
        let indexes = (0..<count).map { pl.u16(9 + $0 * 2) }
        sendChunks(pl.sub(0, 8).hex, indexes)
    }

    // MARK: calls

    public func startCall(peerId: String) {
        post { [weak self] in
            guard let self, self.activeCall == nil, let peer = self.peerMap[peerId], let rid = Data(hex: peerId) else { return }
            let callId = Int.random(in: 1...Int(Int32.max))
            let key = Crypto.random(32)
            guard let sealed = Crypto.sealTo(recipientXPub: peer.xPub, senderId: self.identity.id, recipientId: rid, plain: key) else { return }
            let call = ActiveCall(callId: callId, peerId: peerId, outgoing: true, state: CallState.outRinging, key: key, createdAt: self.clock())
            call.offerPayload = cat(Data([UInt8(Messenger.callOffer)]), be32(callId), sealed)
            self.activeCall = call
            self.sendOffer(call)
            self.uiDirty = true
        }
    }

    private func sendOffer(_ call: ActiveCall) {
        guard let payload = call.offerPayload, let rid = Data(hex: call.peerId) else { return }
        call.lastOfferAt = clock()
        router.send(build(PacketType.call, recipient: rid, payload: payload))
    }

    public func acceptCall() {
        post { [weak self] in
            guard let self, let call = self.activeCall, call.state == CallState.inRinging else { return }
            call.state = CallState.active
            call.lastVoiceAt = self.clock()
            self.sendCallControl(call, Messenger.callAnswer)
            self.uiDirty = true
            self.onCallActive?(self.callInfo(call))
        }
    }

    public func endCall() {
        post { [weak self] in self?.endCallInternal(notifyPeer: true) }
    }

    private func endCallInternal(notifyPeer: Bool) {
        guard let call = activeCall else { return }
        if notifyPeer {
            let kind = call.state == CallState.inRinging ? Messenger.callReject : Messenger.callEnd
            sendCallControl(call, kind)
            sendCallControl(call, kind)
        }
        activeCall = nil
        uiDirty = true
        onCallEnded?()
    }

    private func sendCallControl(_ call: ActiveCall, _ kind: Int) {
        guard let rid = Data(hex: call.peerId) else { return }
        router.send(build(PacketType.call, recipient: rid, payload: cat(Data([UInt8(kind)]), be32(call.callId))))
    }

    private func callInfo(_ c: ActiveCall) -> CallInfo {
        CallInfo(callId: c.callId, peerId: c.peerId, peerName: peerMap[c.peerId]?.nick ?? String(c.peerId.prefix(6)),
                 outgoing: c.outgoing, state: c.state, startedAt: c.createdAt,
                 framesSent: c.sent, framesReceived: c.received)
    }

    private func onCallPacket(_ p: Packet) {
        guard let peer = peerMap[p.sender.hex], verify(p, peer), p.payload.count >= 5 else { return }
        let pl = p.payload
        let kind = Int(pl[pl.startIndex])
        let callId = pl.u32(1)
        let current = activeCall
        switch kind {
        case Messenger.callOffer:
            if let current {
                if current.callId != callId {
                    router.send(build(PacketType.call, recipient: p.sender, payload: cat(Data([UInt8(Messenger.callReject)]), be32(callId))))
                }
                return
            }
            guard let key = Crypto.openSealed(myXPriv: identity.xPriv, myId: identity.id, senderId: p.sender, data: pl.sub(5, pl.count)) else { return }
            activeCall = ActiveCall(callId: callId, peerId: peer.id, outgoing: false, state: CallState.inRinging, key: key, createdAt: clock())
            uiDirty = true
            onNotify?("Incoming call", peer.nick)
        case Messenger.callAnswer:
            guard let current, current.callId == callId, current.peerId == peer.id, current.state == CallState.outRinging else { return }
            current.state = CallState.active
            current.lastVoiceAt = clock()
            uiDirty = true
            onCallActive?(callInfo(current))
        case Messenger.callReject, Messenger.callEnd:
            guard let current, current.callId == callId, current.peerId == peer.id else { return }
            endCallInternal(notifyPeer: false)
        default:
            break
        }
    }

    private func checkCall(_ now: Int64) {
        guard let call = activeCall else { return }
        switch call.state {
        case CallState.outRinging:
            if now - call.createdAt > 30_000 { endCallInternal(notifyPeer: true) }
            else if now - call.lastOfferAt >= 2_000 { sendOffer(call) }
        case CallState.inRinging:
            if now - call.createdAt > 40_000 { endCallInternal(notifyPeer: false) }
        default:
            if now - call.lastVoiceAt > 10_000 { endCallInternal(notifyPeer: true) } else { uiDirty = true }
        }
    }

    /// Called from the audio thread with one encoded 30 ms frame.
    public func sendVoice(_ frame: Data) {
        post { [weak self] in
            guard let self, let call = self.activeCall, call.state == CallState.active, let rid = Data(hex: call.peerId) else { return }
            let seq = call.seq
            call.seq += 1
            call.sent += 1
            let dir = call.outgoing ? 0 : 1
            guard let ct = Crypto.aeadSeal(key: call.key, nonce: Crypto.voiceNonce(callId: call.callId, dir: dir, seq: seq),
                                           aad: be32(call.callId), plain: frame) else { return }
            self.router.send(self.build(PacketType.voice, recipient: rid, payload: cat(be32(call.callId), be32(seq), ct), ttl: Wire.voiceTTL, sign: false))
        }
    }

    private func onVoice(_ p: Packet) {
        guard let call = activeCall, call.state == CallState.active, p.sender.hex == call.peerId else { return }
        let pl = p.payload
        guard pl.count >= 8 + 16, pl.u32(0) == call.callId else { return }
        let seq = pl.u32(4)
        let dir = call.outgoing ? 1 : 0
        guard let frame = Crypto.aeadOpen(key: call.key, nonce: Crypto.voiceNonce(callId: call.callId, dir: dir, seq: seq),
                                          aad: be32(call.callId), data: pl.sub(8, pl.count)) else { return }
        call.lastVoiceAt = clock()
        call.received += 1
        onVoiceFrame?(seq, frame)
    }

    // MARK: settings

    public func setNickname(_ name: String) {
        post { [weak self] in
            guard let self else { return }
            let clean = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(24))
            if clean.isEmpty { return }
            self.nick = clean
            self.uiDirty = true
            self.dirty = true
            self.sendAnnounce()
        }
    }

    public func wipeEverything() {
        post { [weak self] in
            guard let self else { return }
            self.endCallInternal(notifyPeer: true)
            self.peerMap.removeAll()
            self.groupMap.removeAll()
            self.groupOrder.removeAll()
            self.msgMap.removeAll()
            self.outbox.removeAll()
            self.sentFiles.removeAll()
            self.incoming.removeAll()
            if let files = try? FileManager.default.contentsOfDirectory(at: self.filesDir, includingPropertiesForKeys: nil) {
                for f in files { try? FileManager.default.removeItem(at: f) }
            }
            self.store?.wipe()
            self.uiDirty = true
        }
    }

    // MARK: message list helpers

    private func addMessage(_ m: ChatMessage) {
        var list = msgMap[m.convo] ?? []
        list.append(m)
        if list.count > Messenger.maxPerConvo { list.removeFirst() }
        msgMap[m.convo] = list
        uiDirty = true
        dirty = true
    }

    private func updateMessage(_ id: String, _ change: (inout ChatMessage) -> Void) {
        for (convo, list) in msgMap {
            if let i = list.firstIndex(where: { $0.id == id }) {
                var updated = list[i]
                change(&updated)
                if updated != list[i] {
                    msgMap[convo]?[i] = updated
                    uiDirty = true
                    dirty = true
                }
                return
            }
        }
    }

    private func findMessage(_ id: String) -> ChatMessage? {
        for list in msgMap.values {
            if let m = list.first(where: { $0.id == id }) { return m }
        }
        return nil
    }
}
