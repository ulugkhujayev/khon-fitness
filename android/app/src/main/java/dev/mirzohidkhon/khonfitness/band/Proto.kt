package dev.mirzohidkhon.khonfitness.band

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The few protobuf pieces the band's commands use. */
object Proto {
    fun varint(value: Long): ByteArray {
        val o = ByteArrayOutputStream()
        var v = value
        while (v and 0x7fL.inv() != 0L) { o.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        o.write(v.toInt())
        return o.toByteArray()
    }

    fun tag(field: Int, wire: Int) = varint((field.toLong() shl 3) or wire.toLong())

    fun number(field: Int, value: Long) = tag(field, 0) + varint(value)

    fun bytes(field: Int, value: ByteArray) = tag(field, 2) + varint(value.size.toLong()) + value

    fun float(field: Int, value: Float): ByteArray =
        tag(field, 5) + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array()

    fun command(type: Int, subtype: Int, body: ByteArray = ByteArray(0)) = number(1, type.toLong()) + number(2, subtype.toLong()) + body
}

/** A parsed message: varints as Long, length-delimited fields as bytes. Parsing stops at the first malformed field. */
class ProtoMessage private constructor(private val fields: Map<Int, List<Any>>) {
    fun number(field: Int): Long? = fields[field]?.firstOrNull() as? Long

    fun blob(field: Int): ByteArray? = fields[field]?.firstOrNull() as? ByteArray

    fun message(field: Int): ProtoMessage = parse(blob(field))

    companion object {
        fun parse(b: ByteArray?): ProtoMessage {
            val m = HashMap<Int, MutableList<Any>>()
            if (b == null) return ProtoMessage(m)
            var p = 0
            fun readVarint(): Long {
                var r = 0L
                var shift = 0
                while (true) {
                    if (p >= b.size || shift > 63) throw IndexOutOfBoundsException()
                    val x = b[p++].toInt()
                    r = r or ((x and 0x7f).toLong() shl shift)
                    if (x and 0x80 == 0) return r
                    shift += 7
                }
            }
            try {
                while (p < b.size) {
                    val t = readVarint()
                    val field = (t ushr 3).toInt()
                    val value: Any = when ((t and 7).toInt()) {
                        0 -> readVarint()
                        2 -> {
                            val n = readVarint()
                            if (n < 0 || n > b.size - p) break
                            b.copyOfRange(p, p + n.toInt()).also { p += n.toInt() }
                        }
                        5 -> { if (b.size - p < 4) break; p += 4; 0L }
                        1 -> { if (b.size - p < 8) break; p += 8; 0L }
                        else -> break
                    }
                    m.getOrPut(field) { mutableListOf() }.add(value)
                }
            } catch (_: IndexOutOfBoundsException) {
            }
            return ProtoMessage(m)
        }
    }
}
