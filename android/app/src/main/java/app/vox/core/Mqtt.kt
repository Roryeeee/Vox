package app.vox.core

import java.io.ByteArrayOutputStream

/** The few MQTT 3.1.1 packets Vox needs, to talk to a public broker over WebSocket. QoS 0 only. */
object MqttCodec {
    private fun str(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return byteArrayOf((b.size shr 8).toByte(), b.size.toByte()) + b
    }

    private fun packet(first: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(first)
        var n = body.size
        do {
            var digit = n % 128
            n /= 128
            if (n > 0) digit = digit or 0x80
            out.write(digit)
        } while (n > 0)
        out.write(body)
        return out.toByteArray()
    }

    fun connect(clientId: String, keepAliveSeconds: Int): ByteArray =
        packet(
            0x10,
            str("MQTT") + byteArrayOf(4, 0x02, (keepAliveSeconds shr 8).toByte(), keepAliveSeconds.toByte()) + str(clientId),
        )

    fun subscribe(packetId: Int, topic: String): ByteArray =
        packet(0x82, byteArrayOf((packetId shr 8).toByte(), packetId.toByte()) + str(topic) + byteArrayOf(0))

    fun publish(topic: String, payload: ByteArray): ByteArray = packet(0x30, str(topic) + payload)

    fun pingRequest(): ByteArray = byteArrayOf(0xC0.toByte(), 0)

    /** Payload of an incoming PUBLISH packet body, or null if malformed. */
    fun publishPayload(flags: Int, body: ByteArray): ByteArray? {
        if (body.size < 2) return null
        val topicLen = body.u16(0)
        var off = 2 + topicLen
        if (((flags shr 1) and 3) > 0) off += 2
        if (off > body.size) return null
        return body.copyOfRange(off, body.size)
    }
}

/** Splits a byte stream into MQTT packets (WebSocket messages may carry several, or part of one). */
class MqttParser {
    private var buf = ByteArray(0)

    fun feed(data: ByteArray, onPacket: (type: Int, flags: Int, body: ByteArray) -> Unit) {
        buf += data
        while (true) {
            if (buf.size < 2) return
            var mult = 1
            var len = 0
            var i = 1
            var done = false
            while (i < buf.size && i <= 4) {
                val d = buf[i].toInt() and 0xFF
                len += (d and 0x7F) * mult
                mult *= 128
                i++
                if ((d and 0x80) == 0) {
                    done = true
                    break
                }
            }
            if (!done) {
                if (i > 4) buf = ByteArray(0) // malformed
                return
            }
            if (buf.size < i + len) return
            val first = buf[0].toInt() and 0xFF
            val body = buf.copyOfRange(i, i + len)
            buf = buf.copyOfRange(i + len, buf.size)
            onPacket(first shr 4, first and 0x0F, body)
        }
    }
}
