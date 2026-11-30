package dev.mirzohidkhon.khonfitness.band

import java.security.SecureRandom

sealed interface BandEvent {
    data object LoggedIn : BandEvent
    data object LoginRefused : BandEvent
    /** The band answered the version request below protocol 2. */
    data object Unsupported : BandEvent
    /** No version answer or no login within its time limit: the link should start over. */
    data object Stalled : BandEvent
    data class HeartSample(val bpm: Int) : BandEvent
}

class BandStep(val writes: List<ByteArray>, val events: List<BandEvent>)

/**
 * One login and stats stream over one open serial link, protocol V2. It takes what the link saw and returns what to
 * write and what happened; it touches no socket and no clock of its own.
 */
class BandSession(
    secret: ByteArray,
    private val phoneName: String,
    private val sdk: Int,
    private val random: (ByteArray) -> Unit = { SecureRandom().nextBytes(it) },
) {
    private enum class Stage { NEW, VERSION, CONFIG, LOGIN, AWAIT_OK, LIVE, DEAD }

    private val secret = secret.copyOf()
    private val reader = FrameReader()
    private var stage = Stage.NEW
    private var openedAt = 0L
    private var seq = 0
    private val phoneNonce = ByteArray(16)
    private var keys: SessionKeys? = null

    val loggedIn: Boolean get() = stage == Stage.LIVE

    fun opened(nowMs: Long): BandStep {
        if (stage != Stage.NEW) return BandStep(emptyList(), emptyList())
        stage = Stage.VERSION
        openedAt = nowMs
        return BandStep(listOf(Frames.versionRequest), emptyList())
    }

    fun received(chunk: ByteArray): BandStep {
        val writes = mutableListOf<ByteArray>()
        val events = mutableListOf<BandEvent>()
        if (stage == Stage.DEAD || stage == Stage.NEW) return BandStep(writes, events)
        for (frame in reader.feed(chunk)) {
            if (stage == Stage.DEAD) break
            when (frame) {
                is Frame.V1 -> if (frame.channel == 0) onVersion(frame.payload, writes, events)
                is Frame.V2 -> onV2(frame, writes, events)
            }
        }
        return BandStep(writes, events)
    }

    fun tick(nowMs: Long): BandStep {
        val limit = when (stage) {
            Stage.VERSION -> VERSION_LIMIT_MS
            Stage.CONFIG, Stage.LOGIN, Stage.AWAIT_OK -> LOGIN_LIMIT_MS
            else -> return BandStep(emptyList(), emptyList())
        }
        if (nowMs - openedAt < limit) return BandStep(emptyList(), emptyList())
        stage = Stage.DEAD
        return BandStep(emptyList(), listOf(BandEvent.Stalled))
    }

    /** The stats stop command, encrypted, or null before login. */
    fun stopCommand(): ByteArray? = if (stage == Stage.LIVE) encrypted(Proto.command(8, 46)) else null

    private fun onVersion(payload: ByteArray, writes: MutableList<ByteArray>, events: MutableList<BandEvent>) {
        if (stage != Stage.VERSION) return
        if (payload.isEmpty() || payload[0] < 2) {
            stage = Stage.DEAD
            events += BandEvent.Unsupported
            return
        }
        stage = Stage.CONFIG
        writes += Frames.encodeV2(Frames.V2_SESSION_CONFIG, 0, Frames.sessionConfig)
    }

    private fun onV2(f: Frame.V2, writes: MutableList<ByteArray>, events: MutableList<BandEvent>) {
        when (f.type) {
            Frames.V2_SESSION_CONFIG -> if (stage == Stage.CONFIG) {
                stage = Stage.LOGIN
                random(phoneNonce)
                writes += plain(Proto.command(1, 26, Proto.bytes(3, Proto.bytes(30, Proto.bytes(1, phoneNonce)))))
            }
            Frames.V2_DATA -> {
                if (f.payload.size < 2) return
                writes += Frames.encodeV2(Frames.V2_ACK, f.seq, ByteArray(0))
                val channel = f.payload[0].toInt() and 0xf
                val op = f.payload[1].toInt() and 0xff
                var body = f.payload.copyOfRange(2, f.payload.size)
                if (op == 2) body = BandCrypto.ctr(keys?.decKey ?: return, body)
                if (channel == 1) onCommand(ProtoMessage.parse(body), writes, events)
            }
        }
    }

    private fun onCommand(c: ProtoMessage, writes: MutableList<ByteArray>, events: MutableList<BandEvent>) {
        val type = c.number(1)
        val sub = c.number(2)
        when {
            type == 1L && sub == 26L && stage == Stage.LOGIN -> {
                val wn = c.message(3).message(31)
                val watchNonce = wn.blob(1) ?: return
                val bandMac = wn.blob(2) ?: return
                val k = BandCrypto.derive(secret, phoneNonce, watchNonce)
                if (!java.security.MessageDigest.isEqual(BandCrypto.hmac(k.decKey, watchNonce + phoneNonce), bandMac)) {
                    stage = Stage.DEAD
                    events += BandEvent.LoginRefused
                    return
                }
                keys = k
                val info = Proto.number(1, 0) + Proto.float(2, sdk.toFloat()) + Proto.bytes(3, phoneName.toByteArray()) +
                    Proto.number(4, 224) + Proto.bytes(5, "EN".toByteArray())
                val step3 = Proto.bytes(1, BandCrypto.hmac(k.encKey, phoneNonce + watchNonce)) +
                    Proto.bytes(2, BandCrypto.ccmEncrypt(k.encKey, BandCrypto.ccmNonce(k.encNonce, 0), info))
                stage = Stage.AWAIT_OK
                writes += plain(Proto.command(1, 27, Proto.bytes(3, Proto.bytes(32, step3))))
            }
            type == 1L && sub == 27L && stage == Stage.AWAIT_OK -> {
                stage = Stage.LIVE
                events += BandEvent.LoggedIn
                writes += encrypted(Proto.command(8, 45))
            }
            type == 8L && sub == 47L && stage == Stage.LIVE -> {
                val bpm = c.message(10).message(39).number(4) ?: return
                if (bpm in HEART_RANGE) events += BandEvent.HeartSample(bpm.toInt())
            }
        }
    }

    private fun plain(cmd: ByteArray) = Frames.encodeV2(Frames.V2_DATA, seq++, bytesOf(1, 1) + cmd)

    private fun encrypted(cmd: ByteArray) = Frames.encodeV2(Frames.V2_DATA, seq++, bytesOf(1, 2) + BandCrypto.ctr(keys!!.encKey, cmd))

    companion object {
        const val VERSION_LIMIT_MS = 5_000L
        const val LOGIN_LIMIT_MS = 10_000L
        val HEART_RANGE = 30L..240L
    }
}
