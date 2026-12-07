package app.vox.core

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Keeps identity and app state as JSON files inside the app's private storage. */
class JsonFileStore(private val dir: File) : StateStore {
    private val identityFile = File(dir, "identity.json")
    private val stateFile = File(dir, "state.json")

    init {
        dir.mkdirs()
    }

    fun loadOrCreateIdentity(): Identity {
        try {
            if (identityFile.exists()) {
                val o = JSONObject(identityFile.readText())
                return Identity(
                    o.getString("xPriv").unhex(), o.getString("xPub").unhex(),
                    o.getString("edPriv").unhex(), o.getString("edPub").unhex(),
                )
            }
        } catch (e: Exception) {
            // fall through and make a new identity
        }
        val id = Crypto.newIdentity()
        val o = JSONObject()
            .put("xPriv", id.xPriv.hex()).put("xPub", id.xPub.hex())
            .put("edPriv", id.edPriv.hex()).put("edPub", id.edPub.hex())
        identityFile.writeText(o.toString())
        return id
    }

    fun load(): Snapshot? {
        try {
            if (!stateFile.exists()) return null
            val o = JSONObject(stateFile.readText())
            val peers = ArrayList<PeerInfo>()
            val pa = o.getJSONArray("peers")
            for (i in 0 until pa.length()) {
                val p = pa.getJSONObject(i)
                peers.add(
                    PeerInfo(
                        p.getString("id"), p.getString("nick"), p.getString("xPub").unhex(),
                        p.getString("edPub").unhex(), p.getLong("lastSeen"), false,
                    ),
                )
            }
            val groups = ArrayList<Group>()
            val ga = o.getJSONArray("groups")
            for (i in 0 until ga.length()) {
                val g = ga.getJSONObject(i)
                val ms = g.getJSONArray("members")
                groups.add(
                    Group(
                        g.getString("id"), g.getString("name"), g.getInt("epoch"), g.getString("key").unhex(),
                        (0 until ms.length()).map { ms.getString(it) }, g.getString("owner"),
                    ),
                )
            }
            val messages = HashMap<String, List<ChatMessage>>()
            val mo = o.getJSONObject("messages")
            for (convo in mo.keys()) {
                val arr = mo.getJSONArray(convo)
                messages[convo] = (0 until arr.length()).map { i ->
                    val m = arr.getJSONObject(i)
                    ChatMessage(
                        m.getString("id"), convo, m.getString("senderId"), m.getString("senderName"),
                        m.getString("text"), m.getInt("kind"),
                        if (m.isNull("filePath")) null else m.getString("filePath"),
                        m.getLong("ts"), m.getBoolean("outgoing"), m.getInt("status"), m.getInt("progress"),
                    )
                }
            }
            val outbox = ArrayList<OutItem>()
            val oa = o.getJSONArray("outbox")
            for (i in 0 until oa.length()) {
                val it = oa.getJSONObject(i)
                outbox.add(
                    OutItem(
                        it.getString("peerId"), it.getString("msgId"), it.getString("inner").unhex(),
                        it.getLong("createdAt"), it.getLong("lastAttempt"), it.getInt("attempts"),
                    ),
                )
            }
            val sent = HashMap<String, SentFile>()
            val so = o.getJSONObject("sentFiles")
            for (fid in so.keys()) {
                val s = so.getJSONObject(fid)
                sent[fid] = SentFile(s.getString("key").unhex(), s.getString("path"), s.getInt("chunks"), s.getInt("size"))
            }
            return Snapshot(o.getString("nickname"), peers, groups, messages, outbox, sent)
        } catch (e: Exception) {
            return null
        }
    }

    @Synchronized
    override fun save(snapshot: Snapshot) {
        try {
            val o = JSONObject()
            o.put("nickname", snapshot.nickname)
            o.put(
                "peers",
                JSONArray(
                    snapshot.peers.map {
                        JSONObject().put("id", it.id).put("nick", it.nick).put("xPub", it.xPub.hex())
                            .put("edPub", it.edPub.hex()).put("lastSeen", it.lastSeen)
                    },
                ),
            )
            o.put(
                "groups",
                JSONArray(
                    snapshot.groups.map {
                        JSONObject().put("id", it.id).put("name", it.name).put("epoch", it.epoch)
                            .put("key", it.key.hex()).put("members", JSONArray(it.members)).put("owner", it.owner)
                    },
                ),
            )
            val mo = JSONObject()
            for ((convo, list) in snapshot.messages) {
                mo.put(
                    convo,
                    JSONArray(
                        list.map {
                            JSONObject().put("id", it.id).put("senderId", it.senderId).put("senderName", it.senderName)
                                .put("text", it.text).put("kind", it.kind)
                                .put("filePath", it.filePath ?: JSONObject.NULL).put("ts", it.ts)
                                .put("outgoing", it.outgoing).put("status", it.status).put("progress", it.progress)
                        },
                    ),
                )
            }
            o.put("messages", mo)
            o.put(
                "outbox",
                JSONArray(
                    snapshot.outbox.map {
                        JSONObject().put("peerId", it.peerId).put("msgId", it.msgId).put("inner", it.inner.hex())
                            .put("createdAt", it.createdAt).put("lastAttempt", it.lastAttempt)
                            .put("attempts", it.attempts)
                    },
                ),
            )
            val so = JSONObject()
            for ((fid, s) in snapshot.sentFiles) {
                so.put(fid, JSONObject().put("key", s.key.hex()).put("path", s.path).put("chunks", s.chunks).put("size", s.size))
            }
            o.put("sentFiles", so)
            val tmp = File(dir, "state.json.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(stateFile)
        } catch (e: Exception) {
            // Saving is best effort; the next change will try again.
        }
    }

    override fun wipe() {
        identityFile.delete()
        stateFile.delete()
    }
}
