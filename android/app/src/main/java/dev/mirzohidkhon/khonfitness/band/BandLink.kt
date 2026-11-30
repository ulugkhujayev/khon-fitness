package dev.mirzohidkhon.khonfitness.band

import java.security.SecureRandom
import kotlin.concurrent.thread

/** One open serial connection to the band. Every call may block; [close] unblocks a waiting [read]. */
interface BandSocket {
    /** The bytes read into [buffer], or -1 at the end of the stream. */
    fun read(buffer: ByteArray): Int
    fun write(bytes: ByteArray)
    fun close()
}

fun interface BandConnector {
    /** A connected socket, or null when there is no bonded band. Throws when the connection fails. */
    fun connect(): BandSocket?
}

/**
 * Holds the band for one run: connect, log in, stream heart rate, and connect again after each drop, until [stop],
 * a refused login, an unsupported band, or no bonded band. All work runs on its own threads; [onHeart] gets each
 * new value and never anything after [stop] returns.
 */
class BandLink(
    private val secret: ByteArray,
    private val connector: BandConnector,
    private val onHeart: (LiveHeart) -> Unit,
    private val phoneName: String,
    private val sdk: Int,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: (ByteArray) -> Unit = { SecureRandom().nextBytes(it) },
    private val log: (String) -> Unit = {},
    private val dropRetryMs: Long = DROP_RETRY_MS,
    private val tickMs: Long = 500,
) {
    private val lock = Object()
    private val writeLock = Object()
    private var started = false
    @Volatile private var closed = false
    private var socket: BandSocket? = null
    private var session: BandSession? = null
    private var lastBpm: Int? = null
    private var lastAt: Long? = null
    private var shown: LiveHeart = LiveHeart.Off
    private var loop: Thread? = null
    private var ticker: Thread? = null

    val heart: LiveHeart get() = synchronized(lock) { shown }

    fun start() {
        synchronized(lock) {
            if (started || closed) return
            started = true
            publish(LiveHeart.Searching)
        }
        loop = thread(name = "khon-band", isDaemon = true) {
            try { runLoop() } catch (t: Throwable) { log("band link failed: ${t.javaClass.simpleName}"); end() }
        }
        ticker = thread(name = "khon-band-tick", isDaemon = true) { runTicker() }
    }

    /** Ends the link: the stats stop command goes out when logged in, then the socket closes. No reconnect follows. */
    fun stop() {
        val open: BandSocket?
        val live: BandSession?
        synchronized(lock) {
            if (closed) return
            closed = true
            publish(LiveHeart.Off)
            open = socket
            live = session
        }
        ticker?.interrupt()
        thread(name = "khon-band-stop", isDaemon = true) {
            val cmd = live?.let { s -> synchronized(s) { runCatching { s.stopCommand() }.getOrNull() } }
            if (open != null && cmd != null) runCatching { write(open, cmd); Thread.sleep(STOP_SETTLE_MS) }
            runCatching { open?.close() }
            log("band link stopped")
        }
    }

    private fun runLoop() {
        var failures = 0
        while (!closed) {
            var sock: BandSocket? = null
            var loggedIn = false
            var ended = false
            try {
                sock = connector.connect()
                if (sock == null) { log("no bonded band"); end(); return }
                val s = BandSession(secret, phoneName, sdk, random)
                synchronized(lock) {
                    if (closed) { runCatching { sock.close() }; return }
                    socket = sock
                    session = s
                }
                log("band connected")
                ended = handle(sock, synchronized(s) { s.opened(now()) })
                val buf = ByteArray(4096)
                while (!closed && !ended) {
                    val n = sock.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    ended = handle(sock, synchronized(s) { s.received(buf.copyOf(n)) })
                    if (s.loggedIn) loggedIn = true
                }
            } catch (t: Throwable) {
                if (!closed) log("band link down: ${t.javaClass.simpleName}")
            }
            synchronized(lock) { if (socket === sock) { socket = null; session = null } }
            if (!closed) runCatching { sock?.close() }
            if (ended || closed) return
            failures = if (loggedIn) 0 else failures + 1
            val wait = if (failures == 0) dropRetryMs else minOf(dropRetryMs shl minOf(failures - 1, 5), MAX_RETRY_MS)
            try { Thread.sleep(wait) } catch (_: InterruptedException) { return }
        }
    }

    /** Writes what the session asks for and acts on its events; true when the link must end for good. */
    private fun handle(sock: BandSocket, step: BandStep): Boolean {
        for (w in step.writes) write(sock, w)
        for (e in step.events) when (e) {
            BandEvent.LoggedIn -> log("band logged in")
            BandEvent.LoginRefused -> { log("band refused the key"); end(); return true }
            BandEvent.Unsupported -> { log("band protocol below 2"); end(); return true }
            BandEvent.Stalled -> { log("band did not answer in time"); runCatching { sock.close() } }
            is BandEvent.HeartSample -> synchronized(lock) {
                lastBpm = e.bpm
                lastAt = now()
                publish(LiveHeart.of(lastBpm, lastAt, now()))
            }
        }
        return false
    }

    private fun runTicker() {
        try {
            while (!closed) {
                Thread.sleep(tickMs)
                val s = synchronized(lock) { publish(LiveHeart.of(lastBpm, lastAt, now())); session.takeIf { socket != null } }
                val sock = synchronized(lock) { socket }
                if (s != null && sock != null) handle(sock, synchronized(s) { s.tick(now()) })
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            log("band ticker failed: ${t.javaClass.simpleName}")
        }
    }

    /** The link ends without a stop command: Off, and no further connect. */
    private fun end() {
        val open: BandSocket?
        synchronized(lock) {
            if (closed) return
            closed = true
            publish(LiveHeart.Off)
            open = socket
        }
        ticker?.interrupt()
        runCatching { open?.close() }
    }

    private fun publish(value: LiveHeart) {
        if (closed && value != LiveHeart.Off) return
        if (value == shown) return
        shown = value
        onHeart(value)
    }

    private fun write(sock: BandSocket, bytes: ByteArray) = synchronized(writeLock) { sock.write(bytes) }

    companion object {
        const val DROP_RETRY_MS = 300L
        const val MAX_RETRY_MS = 5_000L
        const val STOP_SETTLE_MS = 300L
    }
}
