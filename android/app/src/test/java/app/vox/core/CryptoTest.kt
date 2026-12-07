package app.vox.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CryptoTest {
    @Test
    fun sealedBoxRoundTrip() {
        val alice = Crypto.newIdentity()
        val bob = Crypto.newIdentity()
        val plain = "secret message".toByteArray()
        val sealed = Crypto.sealTo(bob.xPub, alice.id, bob.id, plain)
        assertArrayEquals(plain, Crypto.openSealed(bob.xPriv, bob.id, alice.id, sealed))
    }

    @Test
    fun sealedBoxRejectsOtherRecipientAndTampering() {
        val alice = Crypto.newIdentity()
        val bob = Crypto.newIdentity()
        val eve = Crypto.newIdentity()
        val sealed = Crypto.sealTo(bob.xPub, alice.id, bob.id, "hi".toByteArray())
        assertNull(Crypto.openSealed(eve.xPriv, bob.id, alice.id, sealed))
        assertNull(Crypto.openSealed(bob.xPriv, bob.id, eve.id, sealed)) // wrong claimed sender
        val bad = sealed.copyOf()
        bad[bad.size - 1] = (bad[bad.size - 1] + 1).toByte()
        assertNull(Crypto.openSealed(bob.xPriv, bob.id, alice.id, bad))
    }

    @Test
    fun aeadRoundTripAndAad() {
        val key = Crypto.random(32)
        val nonce = Crypto.random(12)
        val ct = Crypto.aeadSeal(key, nonce, byteArrayOf(1, 2), "data".toByteArray())
        assertEquals(4 + 16, ct.size)
        assertArrayEquals("data".toByteArray(), Crypto.aeadOpen(key, nonce, byteArrayOf(1, 2), ct))
        assertNull(Crypto.aeadOpen(key, nonce, byteArrayOf(9), ct))
    }

    @Test
    fun peerIdIsHashOfPublicKey() {
        val a = Crypto.newIdentity()
        assertArrayEquals(Crypto.sha256(a.xPub).copyOf(8), a.id)
        assertNotEquals(Crypto.newIdentity().idHex, a.idHex)
    }

    @Test
    fun noncesAreUniquePerIndexAndDirection() {
        val f = ByteArray(8) { 1 }
        assertNotEquals(Crypto.fileNonce(f, 1).toList(), Crypto.fileNonce(f, 2).toList())
        assertNotEquals(Crypto.voiceNonce(5, 0, 1).toList(), Crypto.voiceNonce(5, 1, 1).toList())
        assertEquals(12, Crypto.voiceNonce(5, 0, 1).size)
    }
}
