package dev.mirzohidkhon.khonfitness.band

import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The keys of one login, derived from the band key and both nonces. */
class SessionKeys(val decKey: ByteArray, val encKey: ByteArray, val decNonce: ByteArray, val encNonce: ByteArray)

object BandCrypto {
    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    fun derive(secret: ByteArray, phoneNonce: ByteArray, watchNonce: ByteArray): SessionKeys {
        val prk = hmac(phoneNonce + watchNonce, secret)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val okm = ByteArray(64)
        var block = ByteArray(0)
        var filled = 0
        var counter = 1
        while (filled < 64) {
            mac.update(block)
            mac.update("miwear-auth".toByteArray(Charsets.US_ASCII))
            mac.update(counter.toByte())
            block = mac.doFinal()
            val n = minOf(block.size, 64 - filled)
            System.arraycopy(block, 0, okm, filled, n)
            filled += n
            counter++
        }
        return SessionKeys(okm.copyOfRange(0, 16), okm.copyOfRange(16, 32), okm.copyOfRange(32, 36), okm.copyOfRange(36, 40))
    }

    /** AES-CTR with the key as its own counter block, as the band uses it for every V2 command. */
    fun ctr(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key)) }.doFinal(data)

    /** The 12 byte CCM nonce: the 4 byte session nonce, 4 zero bytes, the counter LE. */
    fun ccmNonce(nonce4: ByteArray, counter: Int): ByteArray =
        nonce4 + ByteArray(4) + bytesOf(counter and 0xff, (counter shr 8) and 0xff, (counter shr 16) and 0xff, (counter ushr 24) and 0xff)

    /** AES-CCM encryption without associated data (RFC 3610): the ciphertext, then the tag. */
    fun ccmEncrypt(key: ByteArray, nonce: ByteArray, plain: ByteArray, tagLength: Int = 4): ByteArray {
        require(nonce.size in 7..13 && tagLength in 4..16 && tagLength % 2 == 0)
        val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        val l = 15 - nonce.size
        fun block(flags: Int, tail: Long): ByteArray {
            val b = ByteArray(16)
            b[0] = flags.toByte()
            System.arraycopy(nonce, 0, b, 1, nonce.size)
            for (i in 0 until l) b[15 - i] = (tail ushr (8 * i)).toByte()
            return b
        }

        var mac = aes.doFinal(block((((tagLength - 2) / 2) shl 3) or (l - 1), plain.size.toLong()))
        var i = 0
        while (i < plain.size) {
            val x = mac.copyOf()
            for (j in 0 until minOf(16, plain.size - i)) x[j] = (x[j].toInt() xor plain[i + j].toInt()).toByte()
            mac = aes.doFinal(x)
            i += 16
        }

        val out = ByteArray(plain.size + tagLength)
        var counter = 1L
        i = 0
        while (i < plain.size) {
            val s = aes.doFinal(block(l - 1, counter++))
            for (j in 0 until minOf(16, plain.size - i)) out[i + j] = (plain[i + j].toInt() xor s[j].toInt()).toByte()
            i += 16
        }
        val s0 = aes.doFinal(block(l - 1, 0))
        for (j in 0 until tagLength) out[plain.size + j] = (mac[j].toInt() xor s0[j].toInt()).toByte()
        return out
    }
}
