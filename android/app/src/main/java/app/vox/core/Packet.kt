package app.vox.core

import java.nio.ByteBuffer

object PacketType {
    const val ANNOUNCE = 1
    const val PUBLIC_MSG = 2
    const val PRIVATE_MSG = 3
    const val GROUP_MSG = 4
    const val FRAGMENT = 5
    const val FILE_CHUNK = 6
    const val FILE_NACK = 7
    const val CALL = 8
    const val VOICE = 9
}

object Wire {
    const val VERSION = 1
    const val ID_LEN = 8
    const val SIG_LEN = 64
    const val FLAG_RECIPIENT = 1
    const val FLAG_SIGNED = 2
    const val MAX_PACKET = 182
    const val DEFAULT_TTL = 7
    const val VOICE_TTL = 2
    const val HEADER_NO_RECIPIENT = 22 // ver type ttl flags ts(8) sender(8) len(2)
}

class Packet(
    val type: Int,
    val ttl: Int,
    val timestamp: Long,
    val sender: ByteArray,
    val recipient: ByteArray?,
    val payload: ByteArray,
    val signature: ByteArray? = null,
) {
    private fun body(ttlValue: Int, signed: Boolean): ByteArray {
        val flags = (if (recipient != null) Wire.FLAG_RECIPIENT else 0) or
            (if (signed) Wire.FLAG_SIGNED else 0)
        val size = Wire.HEADER_NO_RECIPIENT + (if (recipient != null) Wire.ID_LEN else 0) + payload.size
        val buf = ByteBuffer.allocate(size)
        buf.put(Wire.VERSION.toByte())
        buf.put(type.toByte())
        buf.put(ttlValue.toByte())
        buf.put(flags.toByte())
        buf.putLong(timestamp)
        buf.put(sender)
        if (recipient != null) buf.put(recipient)
        buf.putShort(payload.size.toShort())
        buf.put(payload)
        return buf.array()
    }

    /** The bytes that get signed: ttl is zeroed so relays can lower it. */
    fun signingBytes(): ByteArray = body(0, true)

    fun encode(): ByteArray {
        val b = body(ttl, signature != null)
        return if (signature != null) b + signature else b
    }

    fun withTtl(newTtl: Int) = Packet(type, newTtl, timestamp, sender, recipient, payload, signature)

    fun withSignature(sig: ByteArray) = Packet(type, ttl, timestamp, sender, recipient, payload, sig)

    val isSigned: Boolean get() = signature != null

    val dedupeKey: String
        get() = sender.hex() + ":" + timestamp + ":" + type + ":" +
            payload.copyOf(minOf(6, payload.size)).hex()

    companion object {
        fun decode(bytes: ByteArray): Packet? {
            try {
                if (bytes.size < Wire.HEADER_NO_RECIPIENT) return null
                val buf = ByteBuffer.wrap(bytes)
                if (buf.get().toInt() != Wire.VERSION) return null
                val type = buf.get().toInt() and 0xFF
                val ttl = buf.get().toInt() and 0xFF
                val flags = buf.get().toInt() and 0xFF
                val ts = buf.getLong()
                val sender = ByteArray(Wire.ID_LEN)
                buf.get(sender)
                var recipient: ByteArray? = null
                if ((flags and Wire.FLAG_RECIPIENT) != 0) {
                    if (buf.remaining() < Wire.ID_LEN + 2) return null
                    recipient = ByteArray(Wire.ID_LEN)
                    buf.get(recipient)
                }
                val len = buf.getShort().toInt() and 0xFFFF
                val signed = (flags and Wire.FLAG_SIGNED) != 0
                val sigLen = if (signed) Wire.SIG_LEN else 0
                if (buf.remaining() != len + sigLen) return null
                val payload = ByteArray(len)
                buf.get(payload)
                var sig: ByteArray? = null
                if (signed) {
                    sig = ByteArray(Wire.SIG_LEN)
                    buf.get(sig)
                }
                return Packet(type, ttl, ts, sender, recipient, payload, sig)
            } catch (e: Exception) {
                return null
            }
        }
    }
}
