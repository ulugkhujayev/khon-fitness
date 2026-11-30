package dev.mirzohidkhon.khonfitness.band

import kotlin.random.Random
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BandCryptoTest {
    private fun bouncyCcm(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray {
        val c = CCMBlockCipher.newInstance(AESEngine.newInstance())
        c.init(true, AEADParameters(KeyParameter(key), 32, nonce, null))
        val out = ByteArray(c.getOutputSize(plain.size))
        c.doFinal(out, c.processBytes(plain, 0, plain.size, out, 0))
        return out
    }

    @Test fun `C4 CCM with a 12 byte nonce and a 4 byte tag equals BouncyCastle, the empty input too`() {
        val key = hexBytes("000102030405060708090a0b0c0d0e0f")
        val nonce = BandCrypto.ccmNonce(bytesOf(1, 2, 3, 4), 0)
        assertEquals(12, nonce.size)
        val inputs = listOf(ByteArray(0), "EN".toByteArray(), ByteArray(16) { it.toByte() }, ByteArray(45) { (it * 7).toByte() })
        for (p in inputs) assertArrayEquals("input of ${p.size} bytes", bouncyCcm(key, nonce, p), BandCrypto.ccmEncrypt(key, nonce, p))
        assertEquals(4, BandCrypto.ccmEncrypt(key, nonce, ByteArray(0)).size)
    }

    @Test fun `C4 CCM equals BouncyCastle for random keys, nonces, counters and lengths`() {
        val rnd = Random(3)
        repeat(300) {
            val key = rnd.nextBytes(16)
            val nonce = BandCrypto.ccmNonce(rnd.nextBytes(4), rnd.nextInt())
            val p = rnd.nextBytes(rnd.nextInt(0, 100))
            assertArrayEquals(bouncyCcm(key, nonce, p), BandCrypto.ccmEncrypt(key, nonce, p))
        }
    }

    @Test fun `the CCM nonce is the session nonce, four zero bytes, and the counter LE`() {
        assertEquals("0a0b0c0d" + "00000000" + "04030201", BandCrypto.ccmNonce(bytesOf(10, 11, 12, 13), 0x01020304).hex())
    }

    @Test fun `CTR with the key as counter block undoes itself`() {
        val key = hexBytes(TEST_KEY)
        val msg = Proto.command(8, 45)
        assertArrayEquals(msg, BandCrypto.ctr(key, BandCrypto.ctr(key, msg)))
    }
}
