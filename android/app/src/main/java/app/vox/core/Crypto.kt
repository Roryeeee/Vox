package app.vox.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

class Identity(val xPriv: ByteArray, val xPub: ByteArray, val edPriv: ByteArray, val edPub: ByteArray) {
    val id: ByteArray = Crypto.peerId(xPub)
    val idHex: String get() = id.hex()
}

object Crypto {
    private val rnd = SecureRandom()
    private val SEAL_INFO = "vox-sealed-v1".toByteArray(Charsets.UTF_8)

    fun random(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun peerId(xPub: ByteArray): ByteArray = sha256(xPub).copyOf(Wire.ID_LEN)

    fun newIdentity(): Identity {
        val x = X25519PrivateKeyParameters(rnd)
        val ed = Ed25519PrivateKeyParameters(rnd)
        return Identity(x.encoded, x.generatePublicKey().encoded, ed.encoded, ed.generatePublicKey().encoded)
    }

    fun fingerprint(xPub: ByteArray, edPub: ByteArray): String =
        sha256(xPub + edPub).copyOf(16).hex().chunked(4).joinToString(" ")

    // ---- signatures

    fun sign(edPriv: ByteArray, data: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(edPriv, 0))
        signer.update(data, 0, data.size)
        return signer.generateSignature()
    }

    fun verify(edPub: ByteArray, data: ByteArray, sig: ByteArray): Boolean {
        return try {
            val signer = Ed25519Signer()
            signer.init(false, Ed25519PublicKeyParameters(edPub, 0))
            signer.update(data, 0, data.size)
            signer.verifySignature(sig)
        } catch (e: Exception) {
            false
        }
    }

    // ---- ChaCha20-Poly1305 (output = ciphertext || 16-byte tag)

    fun aeadSeal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), 128, nonce, aad))
        val out = ByteArray(cipher.getOutputSize(plain.size))
        var n = cipher.processBytes(plain, 0, plain.size, out, 0)
        n += cipher.doFinal(out, n)
        return out.copyOf(n)
    }

    fun aeadOpen(key: ByteArray, nonce: ByteArray, aad: ByteArray, data: ByteArray): ByteArray? {
        if (data.size < 16) return null
        return try {
            val cipher = ChaCha20Poly1305()
            cipher.init(false, AEADParameters(KeyParameter(key), 128, nonce, aad))
            val out = ByteArray(cipher.getOutputSize(data.size))
            var n = cipher.processBytes(data, 0, data.size, out, 0)
            n += cipher.doFinal(out, n)
            out.copyOf(n)
        } catch (e: InvalidCipherTextException) {
            null
        } catch (e: Exception) {
            null
        }
    }

    // ---- sealed box

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val gen = HKDFBytesGenerator(SHA256Digest())
        gen.init(HKDFParameters(ikm, salt, info))
        val out = ByteArray(len)
        gen.generateBytes(out, 0, len)
        return out
    }

    private fun dh(priv: ByteArray, pub: ByteArray): ByteArray {
        val out = ByteArray(32)
        X25519PrivateKeyParameters(priv, 0).generateSecret(X25519PublicKeyParameters(pub, 0), out, 0)
        return out
    }

    fun sealTo(recipientXPub: ByteArray, senderId: ByteArray, recipientId: ByteArray, plain: ByteArray): ByteArray {
        val eph = X25519PrivateKeyParameters(rnd)
        val ephPub = eph.generatePublicKey().encoded
        val key = hkdf(dh(eph.encoded, recipientXPub), ephPub, SEAL_INFO, 32)
        val nonce = random(12)
        return ephPub + nonce + aeadSeal(key, nonce, senderId + recipientId, plain)
    }

    fun openSealed(myXPriv: ByteArray, myId: ByteArray, senderId: ByteArray, data: ByteArray): ByteArray? {
        if (data.size < 32 + 12 + 16) return null
        return try {
            val ephPub = data.copyOfRange(0, 32)
            val nonce = data.copyOfRange(32, 44)
            val key = hkdf(dh(myXPriv, ephPub), ephPub, SEAL_INFO, 32)
            aeadOpen(key, nonce, senderId + myId, data.copyOfRange(44, data.size))
        } catch (e: Exception) {
            null
        }
    }

    // ---- internet room (outer encryption layer, see protocol/SPEC.md §8)

    /** Turns a shared passphrase into a hidden room name and a 32-byte key. */
    fun deriveRoom(passphrase: String): Pair<String, ByteArray> {
        val pass = passphrase.toByteArray(Charsets.UTF_8)
        val md = MessageDigest.getInstance("SHA-256")
        var h = md.digest("vox-room-v1".toByteArray(Charsets.UTF_8) + pass)
        repeat(50_000) {
            md.update(h)
            md.update(pass)
            h = md.digest()
        }
        val roomId = sha256("id".toByteArray(Charsets.UTF_8) + h).copyOf(16).hex()
        val key = sha256("key".toByteArray(Charsets.UTF_8) + h)
        return Pair(roomId, key)
    }

    // ---- nonces

    fun fileNonce(fileId: ByteArray, index: Int): ByteArray =
        fileId + byteArrayOf((index shr 8).toByte(), index.toByte(), 0, 0)

    fun voiceNonce(callId: Int, dir: Int, seq: Int): ByteArray {
        val b = ByteBuffer.allocate(12)
        b.putInt(callId)
        b.put(dir.toByte())
        b.putInt(seq)
        return b.array()
    }
}
