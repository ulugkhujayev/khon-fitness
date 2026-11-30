package dev.mirzohidkhon.khonfitness.band

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

/** A made-up key; no real band holds it. */
val TEST_KEY = "00112233445566778899aabbccddeeff"
val OTHER_KEY = "ffeeddccbbaa99887766554433221100"

fun hexBytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** The band's side of the serial protocol, with its own copy of a key. */
class FakeBand(keyHex: String = TEST_KEY, private val version: Int = 2) {
    private val secret = hexBytes(keyHex)
    private val reader = FrameReader()
    private var seq = 0
    val watchNonce = ByteArray(16) { (0x40 + it).toByte() }
    @Volatile var keys: SessionKeys? = null
    @Volatile var phoneNonce: ByteArray? = null
    /** Every command the phone sent as (type, subtype), decrypted when it came encrypted. */
    val commands = CopyOnWriteArrayList<Pair<Long, Long>>()
    val encryptedCommands = CopyOnWriteArrayList<Pair<Long, Long>>()
    val acks = CopyOnWriteArrayList<Int>()
    @Volatile var step3Valid = false
    val loggedIn get() = Pair(8L, 45L) in encryptedCommands

    fun receive(bytes: ByteArray): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        for (f in reader.feed(bytes)) when (f) {
            is Frame.V1 -> if (f.channel == 0) out += Frames.encodeV1(0, 0, 0, 0, bytesOf(version, 0, 0))
            is Frame.V2 -> when (f.type) {
                Frames.V2_SESSION_CONFIG -> out += Frames.encodeV2(Frames.V2_SESSION_CONFIG, 0, bytesOf(2))
                Frames.V2_ACK -> acks += f.seq
                Frames.V2_DATA -> onData(f.payload, out)
            }
        }
        return out
    }

    private fun onData(p: ByteArray, out: MutableList<ByteArray>) {
        val encrypted = p[1].toInt() == 2
        val body = p.copyOfRange(2, p.size).let { if (encrypted) BandCrypto.ctr(keys!!.encKey, it) else it }
        val c = ProtoMessage.parse(body)
        val cmd = Pair(c.number(1) ?: -1, c.number(2) ?: -1)
        commands += cmd
        if (encrypted) encryptedCommands += cmd
        when (cmd) {
            Pair(1L, 26L) -> {
                val n = c.message(3).message(30).blob(1)!!
                phoneNonce = n
                val k = BandCrypto.derive(secret, n, watchNonce)
                keys = k
                val reply = Proto.bytes(1, watchNonce) + Proto.bytes(2, BandCrypto.hmac(k.decKey, watchNonce + n))
                out += data(Proto.command(1, 26, Proto.bytes(3, Proto.bytes(31, reply))), encrypt = false)
            }
            Pair(1L, 27L) -> {
                val step3 = c.message(3).message(32)
                step3Valid = step3.blob(1).contentEquals(BandCrypto.hmac(keys!!.encKey, phoneNonce!! + watchNonce))
                out += data(Proto.command(1, 27), encrypt = false)
            }
        }
    }

    /** A realtime stats event; a null bpm leaves the heart rate field out. */
    fun stats(bpm: Int?): ByteArray {
        val rt = Proto.number(1, 11206) + Proto.number(2, 864) + (bpm?.let { Proto.number(4, it.toLong()) } ?: ByteArray(0))
        return data(Proto.command(8, 47, Proto.bytes(10, Proto.bytes(39, rt))), encrypt = true)
    }

    val nextSeq get() = seq and 0xff

    fun data(cmd: ByteArray, encrypt: Boolean): ByteArray {
        val body = if (encrypt) BandCrypto.ctr(keys!!.decKey, cmd) else cmd
        return Frames.encodeV2(Frames.V2_DATA, seq++, bytesOf(1, if (encrypt) 2 else 1) + body)
    }
}

/** Runs [session] against [band] until neither has more to say; returns the session's events. */
fun converse(session: BandSession, band: FakeBand, first: List<ByteArray> = session.opened(0).writes): List<BandEvent> {
    val events = mutableListOf<BandEvent>()
    var toBand = first
    while (toBand.isNotEmpty()) {
        val next = mutableListOf<ByteArray>()
        for (w in toBand) for (r in band.receive(w)) {
            val step = session.received(r)
            events += step.events
            next += step.writes
        }
        toBand = next
    }
    return events
}

/** A socket wired to a [FakeBand]: the band answers each write; [drop] ends the stream as a lost link does. */
class FakeBandSocket(val band: FakeBand) : BandSocket {
    private val inbox = LinkedBlockingQueue<ByteArray>()
    private val closedLatch = java.util.concurrent.CountDownLatch(1)
    @Volatile var closed = false
    val writes = CopyOnWriteArrayList<ByteArray>()
    /** Runs on the writing thread before each write reaches the band; a test pauses the link here. */
    @Volatile var beforeWrite: (ByteArray) -> Unit = {}
    /** The thread that reads this socket: the link's loop. */
    @Volatile var reader: Thread? = null

    fun awaitClosed() = uninterruptibly { closedLatch.await() }

    override fun read(buffer: ByteArray): Int {
        reader = Thread.currentThread()
        val b = uninterruptibly { inbox.take() }
        if (b.isEmpty()) { inbox.put(b); return -1 }
        b.copyInto(buffer)
        return b.size
    }

    override fun write(bytes: ByteArray) {
        beforeWrite(bytes)
        if (closed) throw java.io.IOException("closed")
        writes += bytes
        synchronized(band) { band.receive(bytes) }.forEach { inbox.put(it) }
    }

    fun push(bytes: ByteArray) = inbox.put(bytes)

    fun drop() = inbox.put(ByteArray(0))

    override fun close() { closed = true; closedLatch.countDown(); inbox.put(ByteArray(0)) }
}

/**
 * Hands out sockets from [make] and counts every connect that reached the band, with its time. After [cancel] each
 * connect fails at once, as the RFCOMM connector does; [beforeConnect] pauses the link just before that check.
 */
class FakeConnector(private val make: (Int) -> BandSocket?) : BandConnector {
    val calls = AtomicInteger()
    val times = CopyOnWriteArrayList<Long>()
    val sockets = CopyOnWriteArrayList<BandSocket>()
    @Volatile var cancelled = false
    @Volatile var beforeConnect: () -> Unit = {}

    override fun connect(): BandSocket? {
        beforeConnect()
        if (cancelled) throw java.io.IOException("cancelled")
        return reach()
    }

    override fun cancel() { cancelled = true }

    private fun reach(): BandSocket? {
        val n = calls.incrementAndGet()
        times += System.currentTimeMillis()
        return make(n)?.also { sockets += it }
    }

    /** A connector for one link that shares these counts; its cancel ends only that link's connects. */
    fun forLink(): BandConnector = object : BandConnector {
        @Volatile var cancelled = false
        override fun connect(): BandSocket? = if (cancelled) throw java.io.IOException("cancelled") else reach()
        override fun cancel() { cancelled = true }
    }
}

/** Waits as Bluetooth I/O does: an interrupt does not end the wait; the flag is set again afterwards. */
fun <T> uninterruptibly(block: () -> T): T {
    var interrupted = false
    try {
        while (true) {
            try { return block() } catch (_: InterruptedException) { interrupted = true }
        }
    } finally {
        if (interrupted) Thread.currentThread().interrupt()
    }
}

fun waitFor(message: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (!condition()) {
        if (System.currentTimeMillis() > end) throw AssertionError(message)
        Thread.sleep(10)
    }
}
