package app.vox.core

class PeerInfo(
    val id: String,
    val nick: String,
    val xPub: ByteArray,
    val edPub: ByteArray,
    val lastSeen: Long,
    val online: Boolean,
) {
    fun copy(nick: String = this.nick, lastSeen: Long = this.lastSeen, online: Boolean = this.online) =
        PeerInfo(id, nick, xPub, edPub, lastSeen, online)
}

class Group(
    val id: String,
    val name: String,
    val epoch: Int,
    val key: ByteArray,
    val members: List<String>,
    val owner: String,
)

object MsgKind {
    const val TEXT = 0
    const val IMAGE = 1
    const val VOICE = 2
    const val SYSTEM = 3
}

object MsgStatus {
    const val SENDING = 0
    const val SENT = 1
    const val DELIVERED = 2
    const val FAILED = 3
}

data class ChatMessage(
    val id: String,
    val convo: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val kind: Int,
    val filePath: String?,
    val ts: Long,
    val outgoing: Boolean,
    val status: Int,
    val progress: Int,
)

class OutItem(
    val peerId: String,
    val msgId: String,
    val inner: ByteArray,
    val createdAt: Long,
    var lastAttempt: Long,
    var attempts: Int,
)

class SentFile(
    val key: ByteArray,
    val path: String,
    val chunks: Int,
    val size: Int,
)

object CallState {
    const val OUT_RINGING = 0
    const val IN_RINGING = 1
    const val ACTIVE = 2
}

data class CallInfo(
    val callId: Int,
    val peerId: String,
    val peerName: String,
    val outgoing: Boolean,
    val state: Int,
    val startedAt: Long,
    val framesSent: Int = 0,
    val framesReceived: Int = 0,
)

class Snapshot(
    val nickname: String,
    val peers: List<PeerInfo>,
    val groups: List<Group>,
    val messages: Map<String, List<ChatMessage>>,
    val outbox: List<OutItem>,
    val sentFiles: Map<String, SentFile>,
)

interface StateStore {
    fun save(snapshot: Snapshot)
    fun wipe()
}
