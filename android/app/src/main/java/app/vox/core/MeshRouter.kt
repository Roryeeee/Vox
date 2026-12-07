package app.vox.core

/**
 * Flood routing with TTL, duplicate suppression and fragmentation.
 * Not thread-safe: call everything from one thread (the Messenger's core executor).
 */
class MeshRouter(
    private val myId: ByteArray,
    private val linkSender: (linkId: String, data: ByteArray) -> Unit,
    private val activeLinks: () -> Collection<String>,
    private val deliver: (packet: Packet, linkId: String?) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val seen = object : LinkedHashMap<String, Long>(2048, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean = size > 8000
    }

    private class Partial(val total: Int, val created: Long) {
        val parts = arrayOfNulls<ByteArray>(total)
        var count = 0
    }

    private val partials = HashMap<String, Partial>()
    private var lastTimestamp = 0L

    fun nextTimestamp(): Long {
        val t = maxOf(clock(), lastTimestamp + 1)
        lastTimestamp = t
        return t
    }

    /** Send a packet created by this phone. */
    fun send(packet: Packet) {
        seen[packet.dedupeKey] = clock()
        val bytes = packet.encode()
        if (bytes.size <= Wire.MAX_PACKET) flood(bytes, null) else sendFragmented(packet, bytes)
    }

    /** Handle bytes that arrived on a link. */
    fun receive(linkId: String, bytes: ByteArray) {
        val p = Packet.decode(bytes) ?: return
        if (p.sender.contentEquals(myId)) return
        val key = p.dedupeKey
        if (seen.containsKey(key)) return
        seen[key] = clock()

        val toMe = p.recipient != null && p.recipient.contentEquals(myId)
        if (p.ttl > 1 && !toMe) flood(p.withTtl(p.ttl - 1).encode(), linkId)

        if (p.type == PacketType.FRAGMENT) {
            handleFragment(p, linkId)
        } else if (p.recipient == null || toMe) {
            deliver(p, linkId)
        }
    }

    private fun flood(bytes: ByteArray, exceptLink: String?) {
        for (link in activeLinks()) {
            if (link != exceptLink) linkSender(link, bytes)
        }
    }

    private fun sendFragmented(packet: Packet, bytes: ByteArray) {
        val per = Wire.MAX_PACKET - Wire.HEADER_NO_RECIPIENT - 6
        val total = (bytes.size + per - 1) / per
        if (total > 255) return
        val fragId = Crypto.random(4)
        for (i in 0 until total) {
            val data = bytes.copyOfRange(i * per, minOf(bytes.size, (i + 1) * per))
            val payload = fragId + byteArrayOf(i.toByte(), total.toByte()) + data
            val fp = Packet(PacketType.FRAGMENT, packet.ttl, packet.timestamp, packet.sender, null, payload)
            seen[fp.dedupeKey] = clock()
            flood(fp.encode(), null)
        }
    }

    private fun handleFragment(p: Packet, linkId: String) {
        val pl = p.payload
        if (pl.size < 7) return
        val now = clock()
        partials.entries.removeAll { now - it.value.created > 40_000 }
        val index = pl[4].toInt() and 0xFF
        val total = pl[5].toInt() and 0xFF
        if (total == 0 || index >= total) return
        val key = p.sender.hex() + pl.copyOf(4).hex()
        val partial = partials.getOrPut(key) { Partial(total, now) }
        if (partial.total != total) return
        if (partial.parts[index] == null) {
            partial.parts[index] = pl.copyOfRange(6, pl.size)
            partial.count++
        }
        if (partial.count == total) {
            partials.remove(key)
            var size = 0
            for (part in partial.parts) size += part!!.size
            val whole = ByteArray(size)
            var off = 0
            for (part in partial.parts) {
                part!!.copyInto(whole, off)
                off += part.size
            }
            val inner = Packet.decode(whole) ?: return
            if (inner.sender.contentEquals(myId)) return
            if (inner.recipient == null || inner.recipient.contentEquals(myId)) deliver(inner, linkId)
        }
    }
}
