package dev.mirzohidkhon.khonfitness.band

/** A whole frame from the band's serial channel. */
sealed interface Frame {
    /** The old framing; the band uses it only to answer the version request. */
    class V1(val channel: Int, val dataType: Int, val payload: ByteArray) : Frame

    class V2(val type: Int, val seq: Int, val payload: ByteArray) : Frame
}

object Frames {
    const val V2_ACK = 1
    const val V2_SESSION_CONFIG = 2
    const val V2_DATA = 3

    val versionRequest: ByteArray get() = bytesOf(0xba, 0xdc, 0xfe, 0x00, 0xc0, 0x03, 0x00, 0x00, 0x00, 0x00, 0xef)

    val sessionConfig: ByteArray get() = bytesOf(1, 1, 3, 0, 1, 0, 0, 2, 2, 0, 0, 0xfc, 3, 2, 0, 0x20, 0, 4, 2, 0x10, 0x27)

    /** `a5 a5`, type, sequence, payload length LE, CRC-16/ARC of the payload LE, payload. */
    fun encodeV2(type: Int, seq: Int, payload: ByteArray): ByteArray {
        val crc = crc16(payload)
        val head = bytesOf(0xa5, 0xa5, type and 0xf, seq and 0xff, payload.size and 0xff, (payload.size shr 8) and 0xff, crc and 0xff, (crc shr 8) and 0xff)
        return head + payload
    }

    fun encodeV1(channel: Int, opcode: Int, frame: Int, dataType: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 3
        return bytesOf(0xba, 0xdc, 0xfe, channel and 0xf, 0x80, len and 0xff, (len shr 8) and 0xff, opcode, frame and 0xff, dataType) + payload + bytesOf(0xef)
    }

    fun crc16(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor (b.toInt() and 0xff)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1 }
        }
        return crc and 0xffff
    }
}

/** Takes the channel's byte chunks of any size and returns the whole frames in order. Never throws on bad input. */
class FrameReader(private val maxBuffer: Int = 64 * 1024) {
    private var buf = ByteArray(0)

    fun feed(chunk: ByteArray): List<Frame> {
        buf = if (buf.size + chunk.size > maxBuffer) chunk.copyOf() else buf + chunk
        val out = mutableListOf<Frame>()
        var pos = 0
        while (pos < buf.size) {
            when (val r = parseAt(pos)) {
                is Parse.Whole -> { out += r.frame; pos += r.size }
                Parse.Bad -> pos = nextStart(pos + 1)
                Parse.Short -> {
                    val later = laterWholeFrame(pos + 1) ?: break
                    pos = later
                }
            }
        }
        buf = buf.copyOfRange(pos, buf.size)
        return out
    }

    private sealed interface Parse {
        class Whole(val frame: Frame, val size: Int) : Parse
        data object Short : Parse
        data object Bad : Parse
    }

    private fun u8(i: Int) = buf[i].toInt() and 0xff
    private fun le16(i: Int) = u8(i) or (u8(i + 1) shl 8)
    private fun available(from: Int) = buf.size - from

    private fun parseAt(p: Int): Parse {
        val left = available(p)
        return when (u8(p)) {
            0xa5 -> when {
                left < 2 -> Parse.Short
                u8(p + 1) != 0xa5 -> Parse.Bad
                left < 8 -> Parse.Short
                else -> {
                    val size = 8 + le16(p + 4)
                    if (left < size) Parse.Short
                    else {
                        val payload = buf.copyOfRange(p + 8, p + size)
                        if (Frames.crc16(payload) != le16(p + 6)) Parse.Bad
                        else Parse.Whole(Frame.V2(u8(p + 2) and 0xf, u8(p + 3), payload), size)
                    }
                }
            }
            0xba -> when {
                left < 3 -> if (left == 2 && u8(p + 1) != 0xdc) Parse.Bad else Parse.Short
                u8(p + 1) != 0xdc || u8(p + 2) != 0xfe -> Parse.Bad
                left < 11 -> Parse.Short
                else -> {
                    val len = le16(p + 5)
                    val size = len + 8
                    when {
                        len < 3 -> Parse.Bad
                        left < size -> Parse.Short
                        u8(p + size - 1) != 0xef -> Parse.Bad
                        else -> Parse.Whole(Frame.V1(u8(p + 3) and 0xf, u8(p + 9), buf.copyOfRange(p + 10, p + size - 1)), size)
                    }
                }
            }
            else -> Parse.Bad
        }
    }

    private fun nextStart(from: Int): Int {
        var i = from
        while (i < buf.size && u8(i) != 0xa5 && u8(i) != 0xba) i++
        return i
    }

    /** A header whose length runs past the data hides a whole frame after it: that header was garbage. */
    private fun laterWholeFrame(from: Int): Int? {
        var i = nextStart(from)
        while (i < buf.size) {
            if (parseAt(i) is Parse.Whole) return i
            i = nextStart(i + 1)
        }
        return null
    }
}

internal fun bytesOf(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
