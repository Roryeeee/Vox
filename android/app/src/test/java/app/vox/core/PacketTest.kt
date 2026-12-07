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

class PacketVectorTest {
    /** Same bytes as the iOS test `testFixedEncoding`: both platforms must agree. */
    @Test
    fun fixedVector() {
        val sender = ByteArray(8) { (it + 1).toByte() }
        val p = Packet(PacketType.PUBLIC_MSG, 7, 0x0102030405060708L, sender, null, "hi".toByteArray())
        assertEquals("0102070001020304050607080102030405060708" + "0002" + "6869", p.encode().hex())
    }

    /** RFC 8439 section 2.8.2: the same standard vector the iOS tests check. */
    @Test
    fun chachaPolyStandardVector() {
        val key = "808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f".unhex()
        val nonce = "070000004041424344454647".unhex()
        val aad = "50515253c0c1c2c3c4c5c6c7".unhex()
        val plain = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.".toByteArray()
        val out = Crypto.aeadSeal(key, nonce, aad, plain)
        assertEquals("1ae10b594f09e26a7e902ecbd0600691", out.copyOfRange(out.size - 16, out.size).hex())
    }
}
