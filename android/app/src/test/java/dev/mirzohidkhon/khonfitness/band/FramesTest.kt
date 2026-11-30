package dev.mirzohidkhon.khonfitness.band

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramesTest {
    /** The probe's encoder as it ran on the phone, line for line. */
    private fun probeEncodeV2(type: Int, seqn: Int, p: ByteArray): ByteArray {
        var crc = 0
        for (x in p) for (j in 0 until 8) {
            crc = crc shl 1
            if (((crc shr 16) and 1) xor ((x.toInt() shr j) and 1) == 1) crc = crc xor 0x8005
        }
        val cks = Integer.reverse(crc) ushr 16
        return ByteBuffer.allocate(8 + p.size).order(ByteOrder.LITTLE_ENDIAN).put(0xa5.toByte()).put(0xa5.toByte())
            .put((type and 0xf).toByte()).put(seqn.toByte()).putShort(p.size.toShort()).putShort(cks.toShort()).put(p).array()
    }

    @Test fun `C1 a V2 data frame is a5 a5, type, sequence, length LE, CRC-16 ARC LE, payload`() {
        val frame = Frames.encodeV2(3, 5, "123456789".toByteArray())
        assertEquals("a5a50305" + "0900" + "3dbb" + "313233343536373839", frame.hex())
        assertEquals("a5a5010700000000", Frames.encodeV2(1, 7, ByteArray(0)).hex())
        val rnd = Random(7)
        repeat(200) {
            val p = rnd.nextBytes(rnd.nextInt(0, 300))
            val type = rnd.nextInt(0, 16)
            val seq = rnd.nextInt(0, 256)
            assertArrayEquals(probeEncodeV2(type, seq, p), Frames.encodeV2(type, seq, p))
        }
    }

    private val a = Frames.encodeV2(3, 1, bytesOf(1, 2, 0x10, 0x20))
    private val b = Frames.encodeV2(1, 2, ByteArray(0))
    private val v1 = Frames.encodeV1(0, 0, 0, 0, bytesOf(2, 0, 0))

    private fun ids(frames: List<Frame>) = frames.map {
        when (it) {
            is Frame.V2 -> "v2:${it.type}:${it.seq}:${it.payload.hex()}"
            is Frame.V1 -> "v1:${it.channel}:${it.payload.hex()}"
        }
    }

    @Test fun `C2 one frame in 1 byte chunks comes out once, whole`() {
        val r = FrameReader()
        val out = (a + v1).flatMap { r.feed(byteArrayOf(it)) }
        assertEquals(listOf("v2:3:1:01021020", "v1:0:020000"), ids(out))
    }

    @Test fun `C2 two frames in one chunk come out in order`() {
        assertEquals(listOf("v2:3:1:01021020", "v2:1:2:"), ids(FrameReader().feed(a + b)))
    }

    @Test fun `C2 garbage before a frame is skipped`() {
        val garbage = bytesOf(0x00, 0xa5, 0x11, 0xba, 0xdc, 0x01, 0xff, 0x13)
        assertEquals(listOf("v2:3:1:01021020", "v2:1:2:"), ids(FrameReader().feed(garbage + a + garbage + b)))
    }

    @Test fun `C3 a wrong checksum gives no frame and the next valid frame still comes out`() {
        val bad = a.copyOf().also { it[6] = (it[6] + 1).toByte() }
        val r = FrameReader()
        assertEquals(emptyList<String>(), ids(r.feed(bad)))
        assertEquals(listOf("v2:1:2:"), ids(r.feed(b)))
    }

    @Test fun `C3 a length field larger than the data gives no frame and the reader recovers at the next valid frame`() {
        val liar = Frames.encodeV2(3, 9, bytesOf(1, 2, 3)).also { it[4] = 0xff.toByte(); it[5] = 0x7f }
        val r = FrameReader()
        assertEquals(emptyList<String>(), ids(r.feed(liar)))
        assertEquals(listOf("v2:3:1:01021020", "v2:1:2:"), ids(r.feed(a + b)))
    }

    @Test fun `C3 random noise never throws and never hides a later frame`() {
        val rnd = Random(11)
        repeat(500) {
            val noise = rnd.nextBytes(rnd.nextInt(0, 64))
            val out = FrameReader().feed(noise + a)
            assertTrue(ids(out).last() == "v2:3:1:01021020")
        }
    }

    @Test fun `a protobuf message survives a round trip and a cut message parses without an exception`() {
        val msg = Proto.command(8, 47, Proto.bytes(10, Proto.bytes(39, Proto.number(4, 142))))
        val p = ProtoMessage.parse(msg)
        assertEquals(8L, p.number(1))
        assertEquals(142L, p.message(10).message(39).number(4))
        for (cut in msg.indices) ProtoMessage.parse(msg.copyOf(cut))
        assertEquals(300L, ProtoMessage.parse(Proto.number(1, 300)).number(1))
    }
}
