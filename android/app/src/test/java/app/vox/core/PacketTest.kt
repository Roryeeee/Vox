package app.vox.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketTest {
    private val sender = ByteArray(8) { (it + 1).toByte() }
    private val recipient = ByteArray(8) { (it + 100).toByte() }

    @Test
    fun roundTripBroadcast() {
        val p = Packet(PacketType.PUBLIC_MSG, 7, 123456789L, sender, null, "hello".toByteArray())
        val d = Packet.decode(p.encode())
        assertNotNull(d)
        assertEquals(PacketType.PUBLIC_MSG, d!!.type)
        assertEquals(7, d.ttl)
        assertEquals(123456789L, d.timestamp)
        assertArrayEquals(sender, d.sender)
        assertNull(d.recipient)
        assertArrayEquals("hello".toByteArray(), d.payload)
        assertNull(d.signature)
    }

    @Test
    fun roundTripAddressedAndSigned() {
        val id = Crypto.newIdentity()
        val base = Packet(PacketType.PRIVATE_MSG, 5, 42L, id.id, recipient, ByteArray(100) { it.toByte() })
        val signed = base.withSignature(Crypto.sign(id.edPriv, base.signingBytes()))
        val d = Packet.decode(signed.encode())!!
        assertArrayEquals(recipient, d.recipient)
        assertTrue(Crypto.verify(id.edPub, d.signingBytes(), d.signature!!))
    }

    @Test
    fun signatureSurvivesTtlChange() {
        val id = Crypto.newIdentity()
        val base = Packet(PacketType.PUBLIC_MSG, 7, 9L, id.id, null, "x".toByteArray())
        val signed = base.withSignature(Crypto.sign(id.edPriv, base.signingBytes()))
        val relayed = Packet.decode(signed.withTtl(3).encode())!!
        assertTrue(Crypto.verify(id.edPub, relayed.signingBytes(), relayed.signature!!))
    }

    @Test
    fun tamperedPayloadFailsVerification() {
        val id = Crypto.newIdentity()
        val base = Packet(PacketType.PUBLIC_MSG, 7, 9L, id.id, null, "hello".toByteArray())
        val signed = base.withSignature(Crypto.sign(id.edPriv, base.signingBytes()))
        val bytes = signed.encode()
        bytes[Wire.HEADER_NO_RECIPIENT] = (bytes[Wire.HEADER_NO_RECIPIENT] + 1).toByte()
        val d = Packet.decode(bytes)!!
        assertTrue(!Crypto.verify(id.edPub, d.signingBytes(), d.signature!!))
    }

    @Test
    fun rejectsGarbageAndTruncated() {
        assertNull(Packet.decode(ByteArray(5)))
        val p = Packet(PacketType.PUBLIC_MSG, 7, 1L, sender, null, "hello".toByteArray()).encode()
        assertNull(Packet.decode(p.copyOf(p.size - 1)))
        assertNull(Packet.decode(p + byteArrayOf(0)))
    }
}
