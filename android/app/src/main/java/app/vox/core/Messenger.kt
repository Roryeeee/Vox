package app.vox.core

import java.io.File
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The application layer: peers, chats, groups, files, receipts, outbox and calls.
 * Every piece of mutable state is touched only on [core] (a single thread), so no locks are needed.
 */
class Messenger(
    private val identity: Identity,
    initial: Snapshot?,
    private val store: StateStore?,
    private val transport: LinkTransport,
    private val filesDir: File,
    private val core: ScheduledExecutorService,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : LinkTransport.Listener {

    companion object {
        const val MESH = "mesh"

        const val KIND_TEXT = 1
        const val KIND_RECEIPT = 2
        const val KIND_INVITE = 3
        const val KIND_FILE = 4

        const val CALL_OFFER = 1
        const val CALL_ANSWER = 2
        const val CALL_REJECT = 3
        const val CALL_END = 4

        const val CHUNK_SIZE = 1024
        const val MAX_FILE_BYTES = 200_000
        const val MAX_PER_CONVO = 300
        const val MIME_VOICE = "audio/x-vox-adpcm"
        const val MIME_IMAGE = "image/jpeg"
    }

    // ------------------------------------------------------------------ UI-facing state

    private val _peers = MutableStateFlow<List<PeerInfo>>(emptyList())
    val peers: StateFlow<List<PeerInfo>> = _peers.asStateFlow()

    private val _messages = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    val messages: StateFlow<Map<String, List<ChatMessage>>> = _messages.asStateFlow()

    private val _groups = MutableStateFlow<List<Group>>(emptyList())
    val groups: StateFlow<List<Group>> = _groups.asStateFlow()

    private val _call = MutableStateFlow<CallInfo?>(null)
    val call: StateFlow<CallInfo?> = _call.asStateFlow()

    private val _linkCount = MutableStateFlow(0)
    val linkCount: StateFlow<Int> = _linkCount.asStateFlow()

    private val _nickname = MutableStateFlow("")
    val nickname: StateFlow<String> = _nickname.asStateFlow()

    val myId: String = identity.idHex
    val myFingerprint: String = Crypto.fingerprint(identity.xPub, identity.edPub)

    // Hooks set by the platform layer.
    var onNotify: ((title: String, text: String) -> Unit)? = null
    var onCallActive: ((CallInfo) -> Unit)? = null
    var onCallEnded: (() -> Unit)? = null
    var onVoiceFrame: ((seq: Int, adpcm: ByteArray) -> Unit)? = null
    var log: (String) -> Unit = {}

    // ------------------------------------------------------------------ core-thread state

    private class Incoming(
        val fileId: ByteArray,
        val key: ByteArray,
        val chunks: Int,
        val mime: String,
        val name: String,
        val fromId: String,
        val convo: String,
        val msgId: String,
        val privateMsg: Boolean,
        val createdAt: Long,
    ) {
        val received = arrayOfNulls<ByteArray>(chunks)
        var count = 0
        var lastProgress = createdAt
    }

    private class ActiveCall(
        val callId: Int,
        val peerId: String,
        val outgoing: Boolean,
        var state: Int,
        val key: ByteArray,
        val createdAt: Long,
    ) {
        var offerPayload: ByteArray? = null
        var seq = 0
        var lastVoiceAt = 0L
        var lastOfferAt = 0L
        var sent = 0
        var received = 0
    }

    private val peerMap = LinkedHashMap<String, PeerInfo>()
    private val groupMap = LinkedHashMap<String, Group>()
    private val msgMap = HashMap<String, MutableList<ChatMessage>>()
    private val outbox = ArrayList<OutItem>()
    private val sentFiles = HashMap<String, SentFile>()
    private val incoming = HashMap<String, Incoming>()
    private val linkPeer = HashMap<String, String>()
    private val redundant = HashSet<String>()
    private var nick: String = "anon" + (1000 + java.security.SecureRandom().nextInt(9000))
    private var activeCall: ActiveCall? = null
    private var tickCount = 0
    private var dirty = false
    private var uiDirty = false

    private val router = MeshRouter(
        identity.id,
        { link, data -> transport.send(link, data) },
        { transport.links().filter { it !in redundant } },
        { packet, link -> onPacket(packet, link) },
        clock,
    )

    init {
        if (initial != null) {
            nick = initial.nickname
            for (p in initial.peers) peerMap[p.id] = p
            for (g in initial.groups) groupMap[g.id] = g
            for ((k, v) in initial.messages) msgMap[k] = v.toMutableList()
            outbox.addAll(initial.outbox)
            sentFiles.putAll(initial.sentFiles)
        }
        publishAll()
        transport.listener = this
        core.scheduleWithFixedDelay(Runnable { safely { tick() } }, 1, 1, TimeUnit.SECONDS)
    }

    private fun safely(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            log("error: $t")
        }
    }

    private fun post(block: () -> Unit) {
        core.execute { safely(block) }
    }

    // ------------------------------------------------------------------ transport events

    override fun onLinkUp(linkId: String) {
        post {
            _linkCount.value = transport.links().size
            core.schedule(Runnable { safely { sendAnnounce() } }, 700, TimeUnit.MILLISECONDS)
        }
    }

    override fun onLinkDown(linkId: String) {
        post {
            linkPeer.remove(linkId)
            redundant.remove(linkId)
            _linkCount.value = transport.links().size
        }
    }

    override fun onData(linkId: String, data: ByteArray) {
        post { router.receive(linkId, data) }
    }

    // ------------------------------------------------------------------ periodic work

    private fun tick() {
        tickCount++
        val t = clock()
        if (tickCount % 10 == 0) sendAnnounce()

        var changed = false
        for ((id, p) in peerMap.toList()) {
            val online = t - p.lastSeen < 35_000
            if (online != p.online) {
                peerMap[id] = p.copy(online = online)
                changed = true
            }
        }
        if (changed) publishPeers()
        if (tickCount % 5 == 0) retryOutbox(t, 12_000)
        checkTransfers(t)
        checkCall(t)
        if (uiDirty) publishMessages()
        if (dirty && tickCount % 2 == 0) persist()
    }

    private fun persist() {
        dirty = false
        store?.save(
            Snapshot(nick, peerMap.values.toList(), groupMap.values.toList(), msgMap.mapValues { it.value.toList() }, outbox.toList(), HashMap(sentFiles)),
        )
    }

    // ------------------------------------------------------------------ publishing

    private fun publishAll() {
        _nickname.value = nick
        publishPeers()
        publishGroups()
        publishMessages()
    }

    private fun publishPeers() {
        _peers.value = peerMap.values.sortedWith(compareByDescending<PeerInfo> { it.online }.thenBy { it.nick.lowercase() })
    }

    private fun publishGroups() {
        _groups.value = groupMap.values.toList()
    }

    private fun publishMessages() {
        uiDirty = false
        _messages.value = msgMap.mapValues { it.value.toList() }
    }

    // ------------------------------------------------------------------ packets out

    private fun build(type: Int, recipient: ByteArray?, payload: ByteArray, ttl: Int = Wire.DEFAULT_TTL, sign: Boolean = true): Packet {
        val p = Packet(type, ttl, router.nextTimestamp(), identity.id, recipient, payload)
        return if (sign) p.withSignature(Crypto.sign(identity.edPriv, p.signingBytes())) else p
    }

    private fun sendAnnounce() {
        val nickBytes = nick.toByteArray(Charsets.UTF_8).copyOf(minOf(32, nick.toByteArray(Charsets.UTF_8).size))
        val payload = identity.xPub + identity.edPub + byteArrayOf(nickBytes.size.toByte()) + nickBytes
        router.send(build(PacketType.ANNOUNCE, null, payload))
    }

    private fun verify(p: Packet, peer: PeerInfo): Boolean {
        val sig = p.signature ?: return false
        return Crypto.verify(peer.edPub, p.signingBytes(), sig)
    }

    // ------------------------------------------------------------------ packets in

    private fun onPacket(p: Packet, linkId: String?) {
        when (p.type) {
            PacketType.ANNOUNCE -> onAnnounce(p, linkId)
            PacketType.PUBLIC_MSG -> onPublic(p)
            PacketType.PRIVATE_MSG -> onPrivate(p)
            PacketType.GROUP_MSG -> onGroup(p)
            PacketType.FILE_CHUNK -> onFileChunk(p)
            PacketType.FILE_NACK -> onFileNack(p)
            PacketType.CALL -> onCallPacket(p)
            PacketType.VOICE -> onVoice(p)
        }
    }

    private fun onAnnounce(p: Packet, linkId: String?) {
        val pl = p.payload
        if (pl.size < 65) return
        val xPub = pl.copyOfRange(0, 32)
        val edPub = pl.copyOfRange(32, 64)
        val nickLen = pl[64].toInt() and 0xFF
        if (pl.size != 65 + nickLen) return
        if (!Crypto.peerId(xPub).contentEquals(p.sender)) return
        val sig = p.signature ?: return
        if (!Crypto.verify(edPub, p.signingBytes(), sig)) return
        val name = String(pl, 65, nickLen, Charsets.UTF_8)
        val id = p.sender.hex()
        val existing = peerMap[id]
        if (existing != null && !existing.xPub.contentEquals(xPub)) return // identity change: ignore
        val wasOnline = existing?.online == true
        peerMap[id] = PeerInfo(id, name, xPub, edPub, clock(), true)
        publishPeers()
        dirty = true
        if (p.ttl == Wire.DEFAULT_TTL && linkId != null && linkId != NET_LINK) {
            linkPeer[linkId] = id
            resolveDuplicateLinks(id)
        }
        if (!wasOnline) retryOutbox(clock(), 2_000, id)
    }

    /** Keep one link per neighbour: the one where the lower peer ID is the central. */
    private fun resolveDuplicateLinks(peerId: String) {
        val links = linkPeer.filter { it.value == peerId }.keys.filter { it in transport.links() }
        if (links.size < 2) return
        val iAmLower = myId < peerId
        val keep = links.firstOrNull { transport.isCentral(it) == iAmLower } ?: links.first()
        for (l in links) {
            if (l == keep) continue
            redundant.add(l)
            if (transport.isCentral(l)) transport.disconnect(l)
        }
        redundant.remove(keep)
    }

    // ---- public chat

    fun sendPublic(text: String) = post {
        val body = text.trim().take(500)
        if (body.isEmpty()) return@post
        val packet = build(PacketType.PUBLIC_MSG, null, body.toByteArray(Charsets.UTF_8))
        router.send(packet)
        val id = identity.idHex + ":" + packet.timestamp
        addMessage(ChatMessage(id, MESH, myId, nick, body, MsgKind.TEXT, null, clock(), true, MsgStatus.SENT, 100))
    }

    private fun onPublic(p: Packet) {
        val peer = peerMap[p.sender.hex()] ?: return
        if (!verify(p, peer)) return
        val id = peer.id + ":" + p.timestamp
        if (findMessage(id) != null) return
        val text = String(p.payload, Charsets.UTF_8).take(500)
        addMessage(ChatMessage(id, MESH, peer.id, peer.nick, text, MsgKind.TEXT, null, clock(), false, MsgStatus.DELIVERED, 100))
        onNotify?.invoke("Mesh · ${peer.nick}", text)
    }

    // ---- private chat

    fun sendText(convo: String, text: String) = post {
        val body = text.trim().take(1000)
        if (body.isEmpty()) return@post
        when {
            convo == MESH -> {
                val packet = build(PacketType.PUBLIC_MSG, null, body.take(500).toByteArray(Charsets.UTF_8))
                router.send(packet)
                val id = identity.idHex + ":" + packet.timestamp
                addMessage(ChatMessage(id, MESH, myId, nick, body.take(500), MsgKind.TEXT, null, clock(), true, MsgStatus.SENT, 100))
            }
            convo.startsWith("dm:") -> {
                val peerId = convo.removePrefix("dm:")
                val msgId = Crypto.random(8)
                val inner = byteArrayOf(KIND_TEXT.toByte()) + msgId + body.toByteArray(Charsets.UTF_8)
                addMessage(ChatMessage(msgId.hex(), convo, myId, nick, body, MsgKind.TEXT, null, clock(), true, MsgStatus.SENDING, 100))
                enqueuePrivate(peerId, msgId.hex(), inner)
            }
            convo.startsWith("grp:") -> {
                val g = groupMap[convo.removePrefix("grp:")] ?: return@post
                val msgId = Crypto.random(8)
                val inner = byteArrayOf(KIND_TEXT.toByte()) + msgId + body.toByteArray(Charsets.UTF_8)
                sendGroupInner(g, inner)
                addMessage(ChatMessage(msgId.hex(), convo, myId, nick, body, MsgKind.TEXT, null, clock(), true, MsgStatus.SENT, 100))
            }
        }
    }

    private fun enqueuePrivate(peerId: String, msgId: String, inner: ByteArray) {
        val item = OutItem(peerId, msgId, inner, clock(), 0, 0)
        outbox.add(item)
        if (outbox.size > 300) outbox.removeAt(0)
        dirty = true
        trySend(item)
    }

    private fun trySend(item: OutItem) {
        val peer = peerMap[item.peerId] ?: return
        val rid = item.peerId.unhex()
        val sealed = Crypto.sealTo(peer.xPub, identity.id, rid, item.inner)
        router.send(build(PacketType.PRIVATE_MSG, rid, sealed))
        item.lastAttempt = clock()
        item.attempts++
        if (transport.links().isNotEmpty()) {
            updateMessage(item.msgId) { if (it.status == MsgStatus.SENDING) it.copy(status = MsgStatus.SENT) else it }
        }
    }

    private fun retryOutbox(now: Long, minGap: Long, onlyPeer: String? = null) {
        val weekAgo = now - 7L * 24 * 3600 * 1000
        outbox.removeAll { it.createdAt < weekAgo }
        for (item in outbox.toList()) {
            if (onlyPeer != null && item.peerId != onlyPeer) continue
            val peer = peerMap[item.peerId] ?: continue
            if (!peer.online) continue
            if (now - item.lastAttempt >= minGap) trySend(item)
        }
    }

    private fun sendReceipt(peerId: String, msgId: ByteArray, status: Int) {
        val peer = peerMap[peerId] ?: return
        val rid = peerId.unhex()
        val inner = byteArrayOf(KIND_RECEIPT.toByte()) + msgId + byteArrayOf(status.toByte())
        router.send(build(PacketType.PRIVATE_MSG, rid, Crypto.sealTo(peer.xPub, identity.id, rid, inner)))
    }

    private fun onPrivate(p: Packet) {
        val peer = peerMap[p.sender.hex()] ?: return
        if (!verify(p, peer)) return
        val inner = Crypto.openSealed(identity.xPriv, identity.id, p.sender, p.payload) ?: return
        handleInner(peer, inner, true, "dm:" + peer.id)
    }

    private fun handleInner(peer: PeerInfo, inner: ByteArray, privateMsg: Boolean, convo: String) {
        if (inner.isEmpty()) return
        when (inner[0].toInt()) {
            KIND_TEXT -> {
                if (inner.size < 9) return
                val msgId = inner.copyOfRange(1, 9)
                val text = String(inner, 9, inner.size - 9, Charsets.UTF_8)
                if (findMessage(msgId.hex()) == null) {
                    addMessage(ChatMessage(msgId.hex(), convo, peer.id, peer.nick, text, MsgKind.TEXT, null, clock(), false, MsgStatus.DELIVERED, 100))
                    onNotify?.invoke(if (privateMsg) peer.nick else "${groupMap[convo.removePrefix("grp:")]?.name ?: "Group"} · ${peer.nick}", text)
                }
                if (privateMsg) sendReceipt(peer.id, msgId, 1)
            }
            KIND_RECEIPT -> {
                if (!privateMsg || inner.size < 10) return
                val msgId = inner.copyOfRange(1, 9).hex()
                outbox.removeAll { it.msgId == msgId }
                updateMessage(msgId) { it.copy(status = MsgStatus.DELIVERED) }
                dirty = true
            }
            KIND_INVITE -> if (privateMsg) handleInvite(peer, inner)
            KIND_FILE -> handleFileMeta(peer, inner, privateMsg, convo)
        }
    }

    // ---- groups

    fun createGroup(name: String, memberIds: List<String>) = post {
        val gid = Crypto.random(8).hex()
        val members = (listOf(myId) + memberIds.filter { it != myId }).distinct()
        val g = Group(gid, name.trim().take(32).ifEmpty { "Group" }, 1, Crypto.random(32), members, myId)
        groupMap[gid] = g
        publishGroups()
        addMessage(sys("grp:$gid", "You created \"${g.name}\""))
        for (m in members) if (m != myId) sendInvite(g, m)
        dirty = true
    }

    fun removeMember(gid: String, memberId: String) = post {
        val g = groupMap[gid] ?: return@post
        if (g.owner != myId || memberId == myId) return@post
        val ng = Group(g.id, g.name, (g.epoch + 1) and 0xFF, Crypto.random(32), g.members.filter { it != memberId }, g.owner)
        groupMap[gid] = ng
        publishGroups()
        outbox.removeAll { it.peerId == memberId && it.inner.isNotEmpty() && it.inner[0].toInt() == KIND_INVITE }
        val name = peerMap[memberId]?.nick ?: memberId.take(6)
        addMessage(sys("grp:$gid", "$name was removed"))
        for (m in ng.members) if (m != myId) sendInvite(ng, m)
        dirty = true
    }

    private fun sendInvite(g: Group, memberId: String) {
        val name = g.name.toByteArray(Charsets.UTF_8)
        val msgId = Crypto.random(8)
        var inner = byteArrayOf(KIND_INVITE.toByte()) + msgId + g.id.unhex() + byteArrayOf(g.epoch.toByte()) + g.key +
            byteArrayOf(name.size.toByte()) + name + byteArrayOf(g.members.size.toByte())
        for (m in g.members) inner += m.unhex()
        enqueuePrivate(memberId, msgId.hex(), inner)
    }

    private fun handleInvite(peer: PeerInfo, inner: ByteArray) {
        try {
            var o = 1
            val msgId = inner.copyOfRange(o, o + 8); o += 8
            val gid = inner.copyOfRange(o, o + 8).hex(); o += 8
            val epoch = inner[o].toInt() and 0xFF; o += 1
            val key = inner.copyOfRange(o, o + 32); o += 32
            val nameLen = inner[o].toInt() and 0xFF; o += 1
            val name = String(inner, o, nameLen, Charsets.UTF_8); o += nameLen
            val count = inner[o].toInt() and 0xFF; o += 1
            val members = ArrayList<String>()
            for (i in 0 until count) {
                members.add(inner.copyOfRange(o, o + 8).hex())
                o += 8
            }
            sendReceipt(peer.id, msgId, 1)
            val existing = groupMap[gid]
            if (existing != null) {
                if (existing.owner != peer.id) return
                val newer = ((epoch - existing.epoch) and 0xFF) in 1..127
                if (!newer) return
            }
            if (myId !in members) {
                if (existing != null) {
                    groupMap.remove(gid)
                    publishGroups()
                    addMessage(sys("grp:$gid", "You were removed from this group"))
                }
                return
            }
            groupMap[gid] = Group(gid, name, epoch, key, members, existing?.owner ?: peer.id)
            publishGroups()
            if (existing == null) {
                addMessage(sys("grp:$gid", "${peer.nick} added you to \"$name\""))
                onNotify?.invoke("New group", "${peer.nick} added you to \"$name\"")
            }
            dirty = true
        } catch (e: IndexOutOfBoundsException) {
            // malformed invite
        }
    }

    private fun groupAad(gid: ByteArray, epoch: Int, sender: ByteArray) = gid + byteArrayOf(epoch.toByte()) + sender

    private fun sendGroupInner(g: Group, inner: ByteArray) {
        val gid = g.id.unhex()
        val nonce = Crypto.random(12)
        val ct = Crypto.aeadSeal(g.key, nonce, groupAad(gid, g.epoch, identity.id), inner)
        router.send(build(PacketType.GROUP_MSG, null, gid + byteArrayOf(g.epoch.toByte()) + nonce + ct))
    }

    private fun onGroup(p: Packet) {
        val pl = p.payload
        if (pl.size < 8 + 1 + 12 + 16) return
        val peer = peerMap[p.sender.hex()] ?: return
        if (!verify(p, peer)) return
        val gid = pl.copyOf(8)
        val g = groupMap[gid.hex()] ?: return
        val epoch = pl[8].toInt() and 0xFF
        if (epoch != g.epoch || peer.id !in g.members) return
        val nonce = pl.copyOfRange(9, 21)
        val inner = Crypto.aeadOpen(g.key, nonce, groupAad(gid, epoch, p.sender), pl.copyOfRange(21, pl.size)) ?: return
        handleInner(peer, inner, false, "grp:" + g.id)
    }

    private fun sys(convo: String, text: String) =
        ChatMessage("sys:" + Crypto.random(6).hex(), convo, "", "", text, MsgKind.SYSTEM, null, clock(), false, MsgStatus.DELIVERED, 100)

    // ---- files, photos and voice notes

    fun sendFile(convo: String, mime: String, name: String, data: ByteArray) = post {
        if (data.isEmpty() || data.size > MAX_FILE_BYTES) {
            addMessage(sys(convo, "File too large (max ${MAX_FILE_BYTES / 1000} KB)"))
            return@post
        }
        if (convo == MESH) return@post
        val fileId = Crypto.random(8)
        val key = Crypto.random(32)
        val chunks = (data.size + CHUNK_SIZE - 1) / CHUNK_SIZE
        val path = File(filesDir, fileId.hex())
        path.writeBytes(data)
        sentFiles[fileId.hex()] = SentFile(key, path.absolutePath, chunks, data.size)

        val msgId = Crypto.random(8)
        val mimeBytes = mime.toByteArray(Charsets.UTF_8)
        val nameBytes = name.toByteArray(Charsets.UTF_8).copyOf(minOf(60, name.toByteArray(Charsets.UTF_8).size))
        val inner = byteArrayOf(KIND_FILE.toByte()) + msgId + fileId + key + data.size.be32() + chunks.be16() +
            CHUNK_SIZE.be16() + byteArrayOf(mimeBytes.size.toByte()) + mimeBytes + nameBytes
        val kind = if (mime.startsWith("image/")) MsgKind.IMAGE else if (mime.startsWith("audio/")) MsgKind.VOICE else MsgKind.TEXT
        addMessage(ChatMessage(msgId.hex(), convo, myId, nick, name, kind, path.absolutePath, clock(), true, MsgStatus.SENDING, 100))
        if (convo.startsWith("dm:")) {
            enqueuePrivate(convo.removePrefix("dm:"), msgId.hex(), inner)
        } else {
            val g = groupMap[convo.removePrefix("grp:")] ?: return@post
            sendGroupInner(g, inner)
            updateMessage(msgId.hex()) { it.copy(status = MsgStatus.SENT) }
        }
        sendChunks(fileId.hex(), (0 until chunks).toList())
    }

    private fun sendChunks(fileIdHex: String, indexes: List<Int>) {
        val sf = sentFiles[fileIdHex] ?: return
        val data = try {
            File(sf.path).readBytes()
        } catch (e: Exception) {
            return
        }
        val fileId = fileIdHex.unhex()
        for (i in indexes) {
            if (i < 0 || i >= sf.chunks) continue
            val chunk = data.copyOfRange(i * CHUNK_SIZE, minOf(data.size, (i + 1) * CHUNK_SIZE))
            val ct = Crypto.aeadSeal(sf.key, Crypto.fileNonce(fileId, i), fileId, chunk)
            router.send(build(PacketType.FILE_CHUNK, null, fileId + i.be16() + ct, sign = false))
        }
    }

    private fun handleFileMeta(peer: PeerInfo, inner: ByteArray, privateMsg: Boolean, convo: String) {
        try {
            var o = 1
            val msgId = inner.copyOfRange(o, o + 8); o += 8
            val fileId = inner.copyOfRange(o, o + 8); o += 8
            val key = inner.copyOfRange(o, o + 32); o += 32
            val size = inner.u32(o); o += 4
            val chunks = inner.u16(o); o += 2
            o += 2 // chunk size (fixed at 1024)
            val mimeLen = inner[o].toInt() and 0xFF; o += 1
            val mime = String(inner, o, mimeLen, Charsets.UTF_8); o += mimeLen
            val name = String(inner, o, inner.size - o, Charsets.UTF_8)
            if (size <= 0 || size > MAX_FILE_BYTES || chunks <= 0 || chunks > 400) return
            val existing = findMessage(msgId.hex())
            if (existing != null) {
                if (privateMsg && existing.filePath != null) sendReceipt(peer.id, msgId, 1)
                return
            }
            val kind = if (mime.startsWith("image/")) MsgKind.IMAGE else if (mime.startsWith("audio/")) MsgKind.VOICE else MsgKind.TEXT
            addMessage(ChatMessage(msgId.hex(), convo, peer.id, peer.nick, name, kind, null, clock(), false, MsgStatus.DELIVERED, 0))
            incoming[fileId.hex()] = Incoming(fileId, key, chunks, mime, name, peer.id, convo, msgId.hex(), privateMsg, clock())
            onNotify?.invoke(peer.nick, if (kind == MsgKind.IMAGE) "sent a photo" else if (kind == MsgKind.VOICE) "sent a voice note" else "sent a file")
        } catch (e: IndexOutOfBoundsException) {
            // malformed
        }
    }

    private fun onFileChunk(p: Packet) {
        val pl = p.payload
        if (pl.size < 10 + 16) return
        val inc = incoming[pl.copyOf(8).hex()] ?: return
        val index = pl.u16(8)
        if (index >= inc.chunks || inc.received[index] != null) return
        inc.received[index] = pl.copyOfRange(10, pl.size)
        inc.count++
        inc.lastProgress = clock()
        if (inc.count == inc.chunks) {
            finishIncoming(inc)
        } else {
            val percent = inc.count * 100 / inc.chunks
            updateMessage(inc.msgId) { it.copy(progress = percent) }
        }
    }

    private fun finishIncoming(inc: Incoming) {
        val out = java.io.ByteArrayOutputStream()
        for (i in 0 until inc.chunks) {
            val plain = Crypto.aeadOpen(inc.key, Crypto.fileNonce(inc.fileId, i), inc.fileId, inc.received[i] ?: return)
            if (plain == null) {
                inc.received[i] = null // corrupted: ask for it again
                inc.count--
                return
            }
            out.write(plain)
        }
        val file = File(filesDir, "in_" + inc.fileId.hex())
        file.writeBytes(out.toByteArray())
        incoming.remove(inc.fileId.hex())
        updateMessage(inc.msgId) { it.copy(filePath = file.absolutePath, progress = 100) }
        if (inc.privateMsg) sendReceipt(inc.fromId, inc.msgId.unhex(), 1)
    }

    private fun checkTransfers(now: Long) {
        for (inc in incoming.values.toList()) {
            if (now - inc.createdAt > 240_000) {
                incoming.remove(inc.fileId.hex())
                updateMessage(inc.msgId) { it.copy(status = MsgStatus.FAILED) }
                continue
            }
            if (now - inc.lastProgress > 4_000) {
                val missing = (0 until inc.chunks).filter { inc.received[it] == null }.take(40)
                if (missing.isNotEmpty() && peerMap.containsKey(inc.fromId)) {
                    var payload = inc.fileId + byteArrayOf(missing.size.toByte())
                    for (m in missing) payload += m.be16()
                    router.send(build(PacketType.FILE_NACK, inc.fromId.unhex(), payload, sign = false))
                }
                inc.lastProgress = now
            }
        }
    }

    private fun onFileNack(p: Packet) {
        val pl = p.payload
        if (pl.size < 9) return
        val count = pl[8].toInt() and 0xFF
        if (pl.size < 9 + count * 2) return
        val indexes = (0 until count).map { pl.u16(9 + it * 2) }
        sendChunks(pl.copyOf(8).hex(), indexes)
    }

    // ---- calls

    fun startCall(peerId: String) = post {
        if (activeCall != null) return@post
        val peer = peerMap[peerId] ?: return@post
        val callId = java.security.SecureRandom().nextInt()
        val key = Crypto.random(32)
        val call = ActiveCall(callId, peerId, true, CallState.OUT_RINGING, key, clock())
        val rid = peerId.unhex()
        call.offerPayload = byteArrayOf(CALL_OFFER.toByte()) + callId.be32() + Crypto.sealTo(peer.xPub, identity.id, rid, key)
        activeCall = call
        sendOffer(call)
        publishCall()
    }

    private fun sendOffer(call: ActiveCall) {
        call.lastOfferAt = clock()
        router.send(build(PacketType.CALL, call.peerId.unhex(), call.offerPayload ?: return))
    }

    fun acceptCall() = post {
        val call = activeCall ?: return@post
        if (call.state != CallState.IN_RINGING) return@post
        call.state = CallState.ACTIVE
        call.lastVoiceAt = clock()
        sendCallControl(call, CALL_ANSWER)
        publishCall()
        onCallActive?.invoke(callInfo(call))
    }

    fun endCall() = post { endCallInternal(true) }

    private fun endCallInternal(notifyPeer: Boolean) {
        val call = activeCall ?: return
        if (notifyPeer) {
            val kind = if (call.state == CallState.IN_RINGING) CALL_REJECT else CALL_END
            sendCallControl(call, kind)
            sendCallControl(call, kind)
        }
        activeCall = null
        publishCall()
        onCallEnded?.invoke()
    }

    private fun sendCallControl(call: ActiveCall, kind: Int) {
        router.send(build(PacketType.CALL, call.peerId.unhex(), byteArrayOf(kind.toByte()) + call.callId.be32()))
    }

    private fun callInfo(c: ActiveCall) =
        CallInfo(c.callId, c.peerId, peerMap[c.peerId]?.nick ?: c.peerId.take(6), c.outgoing, c.state, c.createdAt, c.sent, c.received)

    private fun publishCall() {
        _call.value = activeCall?.let { callInfo(it) }
    }

    private fun onCallPacket(p: Packet) {
        val peer = peerMap[p.sender.hex()] ?: return
        if (!verify(p, peer)) return
        val pl = p.payload
        if (pl.size < 5) return
        val kind = pl[0].toInt()
        val callId = pl.u32(1)
        val current = activeCall
        when (kind) {
            CALL_OFFER -> {
                if (current != null) {
                    if (current.callId != callId) {
                        router.send(build(PacketType.CALL, p.sender, byteArrayOf(CALL_REJECT.toByte()) + callId.be32()))
                    }
                    return
                }
                val key = Crypto.openSealed(identity.xPriv, identity.id, p.sender, pl.copyOfRange(5, pl.size)) ?: return
                activeCall = ActiveCall(callId, peer.id, false, CallState.IN_RINGING, key, clock())
                publishCall()
                onNotify?.invoke("Incoming call", peer.nick)
            }
            CALL_ANSWER -> {
                if (current == null || current.callId != callId || current.peerId != peer.id) return
                if (current.state == CallState.OUT_RINGING) {
                    current.state = CallState.ACTIVE
                    current.lastVoiceAt = clock()
                    publishCall()
                    onCallActive?.invoke(callInfo(current))
                }
            }
            CALL_REJECT, CALL_END -> {
                if (current == null || current.callId != callId || current.peerId != peer.id) return
                endCallInternal(false)
            }
        }
    }

    private fun checkCall(now: Long) {
        val call = activeCall ?: return
        when (call.state) {
            CallState.OUT_RINGING -> {
                if (now - call.createdAt > 30_000) endCallInternal(true)
                else if (now - call.lastOfferAt >= 2_000) sendOffer(call)
            }
            CallState.IN_RINGING -> if (now - call.createdAt > 40_000) endCallInternal(false)
            CallState.ACTIVE -> if (now - call.lastVoiceAt > 10_000) endCallInternal(true) else publishCall()
        }
    }

    /** Called from the audio thread with one encoded 30 ms frame. */
    fun sendVoice(frame: ByteArray) = post {
        val call = activeCall ?: return@post
        if (call.state != CallState.ACTIVE) return@post
        val seq = call.seq++
        call.sent++
        val dir = if (call.outgoing) 0 else 1
        val ct = Crypto.aeadSeal(call.key, Crypto.voiceNonce(call.callId, dir, seq), call.callId.be32(), frame)
        router.send(build(PacketType.VOICE, call.peerId.unhex(), call.callId.be32() + seq.be32() + ct, Wire.VOICE_TTL, sign = false))
    }

    private fun onVoice(p: Packet) {
        val call = activeCall ?: return
        if (call.state != CallState.ACTIVE || p.sender.hex() != call.peerId) return
        val pl = p.payload
        if (pl.size < 8 + 16 || pl.u32(0) != call.callId) return
        val seq = pl.u32(4)
        val dir = if (call.outgoing) 1 else 0
        val frame = Crypto.aeadOpen(call.key, Crypto.voiceNonce(call.callId, dir, seq), call.callId.be32(), pl.copyOfRange(8, pl.size)) ?: return
        call.lastVoiceAt = clock()
        call.received++
        onVoiceFrame?.invoke(seq, frame)
    }

    // ------------------------------------------------------------------ settings

    fun setNickname(name: String) = post {
        val clean = name.trim().take(24)
        if (clean.isEmpty()) return@post
        nick = clean
        _nickname.value = nick
        dirty = true
        sendAnnounce()
    }

    fun wipeEverything() = post {
        endCallInternal(true)
        peerMap.clear(); groupMap.clear(); msgMap.clear(); outbox.clear(); sentFiles.clear(); incoming.clear()
        filesDir.listFiles()?.forEach { it.delete() }
        store?.wipe()
        publishAll()
    }

    // ------------------------------------------------------------------ message list helpers

    private fun addMessage(m: ChatMessage) {
        val list = msgMap.getOrPut(m.convo) { ArrayList() }
        list.add(m)
        if (list.size > MAX_PER_CONVO) list.removeAt(0)
        dirty = true
        publishMessages()
    }

    private fun updateMessage(id: String, change: (ChatMessage) -> ChatMessage) {
        for (list in msgMap.values) {
            val i = list.indexOfFirst { it.id == id }
            if (i >= 0) {
                val updated = change(list[i])
                if (updated != list[i]) {
                    list[i] = updated
                    uiDirty = true
                    dirty = true
                }
                return
            }
        }
    }

    private fun findMessage(id: String): ChatMessage? {
        for (list in msgMap.values) {
            val m = list.firstOrNull { it.id == id }
            if (m != null) return m
        }
        return null
    }
}
