package dev.mirzohidkhon.khonfitness.band

import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** One open serial connection to the band. Every call may block; [close] unblocks a waiting [read] or [write]. */
interface BandSocket {
    /** The bytes read into [buffer], or -1 at the end of the stream. */
    fun read(buffer: ByteArray): Int
    fun write(bytes: ByteArray)
    fun close()
}

fun interface BandConnector {
    /** A connected socket, or null when there is no bonded band. Throws when the connection fails or was cancelled. */
    fun connect(): BandSocket?

    /** Aborts a waiting [connect] and makes every later one fail at once, before it reaches the band. */
    fun cancel() {}
}

/**
 * Holds the band for one run: connect, log in, stream heart rate, and connect again after each drop, until [stop],
 * a refused login, an unsupported band, or no bonded band. All work runs on its own threads; [onHeart] gets each
 * new value and [onSample] each bpm the band sends, neither anything after [stop] returns. [now] is a monotonic clock
 * in milliseconds.
 */
class BandLink(
    private val secret: ByteArray,
    private val connector: BandConnector,
    private val onHeart: (LiveHeart) -> Unit,
    private val phoneName: String,
    private val sdk: Int,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val random: (ByteArray) -> Unit = { SecureRandom().nextBytes(it) },
    private val log: (String) -> Unit = {},
    private val dropRetryMs: Long = DROP_RETRY_MS,
    private val tickMs: Long = 500,
    private val onSample: (Int) -> Unit = {},
) {
    private val lock = Object()
    private val writeLock = Object()
    private var started = false
    @Volatile private var closed = false
    /** The loop's open socket. Whoever takes a socket out of this field closes it. */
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

    /**
     * Ends the link and returns at once. A logged-in socket gets the stats stop command as its last command, sent
     * within [STOP_WRITE_MS] or not at all, then the socket closes. No connect and no other write follows.
     */
    fun stop() {
        val open: BandSocket?
        val live: BandSession?
        synchronized(lock) {
            if (closed) return
            closed = true
            publish(LiveHeart.Off)
            open = socket
            live = session
            socket = null
            session = null
        }
        runCatching { connector.cancel() }
        ticker?.interrupt()
        loop?.interrupt()
        if (open == null) { log("band link stopped"); return }
        thread(name = "khon-band-stop", isDaemon = true) {
            val cmd = live?.let { s -> synchronized(s) { runCatching { s.stopCommand() }.getOrNull() } }
            if (cmd != null) {
                val sent = CountDownLatch(1)
                thread(name = "khon-band-stop-write", isDaemon = true) {
                    runCatching { synchronized(writeLock) { open.write(cmd) } }
                    sent.countDown()
                }
                if (runCatching { sent.await(STOP_WRITE_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                    runCatching { Thread.sleep(STOP_SETTLE_MS) }
                }
            }
            runCatching { open.close() }
            log("band link stopped")
        }
    }

    private fun runLoop() {
        var failures = 0
        while (!closed) {
            var sock: BandSocket? = null
            var registered = false
            var loggedIn = false
            var ended = false
            try {
                sock = connector.connect()
                if (sock == null) { log("no bonded band"); end(); return }
                val s = BandSession(secret, phoneName, sdk, random)
                synchronized(lock) {
                    if (closed) return
                    socket = sock
                    session = s
                    registered = true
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
            } finally {
                if (sock != null) release(sock, registered)
            }
            if (ended || closed) return
            failures = if (loggedIn) 0 else failures + 1
            val wait = if (failures == 0) dropRetryMs else minOf(dropRetryMs shl minOf(failures - 1, 5), MAX_RETRY_MS)
            try { Thread.sleep(wait) } catch (_: InterruptedException) { return }
        }
    }

    /** Closes the loop's socket unless [stop] or [end] took it, and so closes it themselves. */
    private fun release(sock: BandSocket, registered: Boolean) {
        val mine = synchronized(lock) {
            when {
                !registered -> true
                socket === sock -> { socket = null; session = null; true }
                else -> false
            }
        }
        if (mine) runCatching { sock.close() }
    }

    /** Writes what the session asks for and acts on its events; true when the link must end for good. */
    private fun handle(sock: BandSocket, step: BandStep): Boolean {
        for (w in step.writes) send(sock, w)
        for (e in step.events) when (e) {
            BandEvent.LoggedIn -> log("band logged in")
            BandEvent.LoginRefused -> { log("band refused the key"); end(); return true }
            BandEvent.Unsupported -> { log("band protocol below 2"); end(); return true }
            BandEvent.Stalled -> { log("band did not answer in time"); runCatching { sock.close() } }
            is BandEvent.HeartSample -> synchronized(lock) {
                lastBpm = e.bpm
                lastAt = now()
                publish(LiveHeart.of(lastBpm, lastAt, lastAt!!))
                if (!closed) onSample(e.bpm)
            }
        }
        return false
    }

    private fun runTicker() {
        try {
            while (!closed) {
                Thread.sleep(tickMs)
                val (s, sock) = synchronized(lock) { publish(LiveHeart.of(lastBpm, lastAt, now())); session to socket }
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
            socket = null
            session = null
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

    /** Every write but the stats stop: none once the link is closed, so the stats stop stays the last command. */
    private fun send(sock: BandSocket, bytes: ByteArray) = synchronized(writeLock) { if (!closed) sock.write(bytes) }

    companion object {
        const val DROP_RETRY_MS = 300L
        const val MAX_RETRY_MS = 5_000L
        const val STOP_WRITE_MS = 500L
        const val STOP_SETTLE_MS = 300L
    }
}
