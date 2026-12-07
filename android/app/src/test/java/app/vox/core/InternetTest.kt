package app.vox.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class InternetTest {
    @Test
    fun mqttPublishRoundTripAcrossSplitChunks() {
        val payload = ByteArray(300) { it.toByte() } // long enough for a 2-byte MQTT length
        val bytes = MqttCodec.publish("vox/v1/abc", payload) + MqttCodec.pingRequest()
        val seen = ArrayList<Triple<Int, Int, ByteArray>>()
        val parser = MqttParser()
        // feed in awkward pieces
        parser.feed(bytes.copyOfRange(0, 1)) { t, f, b -> seen.add(Triple(t, f, b)) }
        parser.feed(bytes.copyOfRange(1, 100)) { t, f, b -> seen.add(Triple(t, f, b)) }
        parser.feed(bytes.copyOfRange(100, bytes.size)) { t, f, b -> seen.add(Triple(t, f, b)) }
        assertEquals(2, seen.size)
        assertEquals(3, seen[0].first)
        assertArrayEquals(payload, MqttCodec.publishPayload(seen[0].second, seen[0].third))
        assertEquals(12, seen[1].first)
    }

    @Test
    fun mqttConnectBytes() {
        // Fixed header 0x10, length 15; "MQTT", level 4, clean session, keepalive 30, client id "abc"
        assertEquals("100f0004" + "4d515454" + "0402" + "001e" + "0003616263", MqttCodec.connect("abc", 30).hex())
    }

    @Test
    fun roomKeyIsDeterministicAndPassphraseSpecific() {
        val a = Crypto.deriveRoom("correct horse")
        val b = Crypto.deriveRoom("correct horse")
        val c = Crypto.deriveRoom("correct horsf")
        assertEquals(a.first, b.first)
        assertArrayEquals(a.second, b.second)
        assertNotEquals(a.first, c.first)
        assertEquals(32, a.first.length) // 16 bytes as hex
    }

    /** Same value as the iOS test: both platforms must derive the same room from the same passphrase. */
    @Test
    fun roomKeyFixedVector() {
        val r = Crypto.deriveRoom("vox test passphrase")
        assertEquals("ab203715aa341af981ad1a7d4ab0cabb", r.first)
    }
}
