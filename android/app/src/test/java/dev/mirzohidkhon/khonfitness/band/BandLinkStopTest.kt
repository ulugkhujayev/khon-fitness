package dev.mirzohidkhon.khonfitness.band

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How [BandLink.stop] ends the link when the link thread is caught in the middle of its work. */
class BandLinkStopTest {
    private val links = mutableListOf<BandLink>()

    @After fun close() { links.forEach { it.stop() } }

    private fun link(connector: BandConnector) =
        BandLink(hexBytes(TEST_KEY), connector, onHeart = {}, phoneName = "Test phone", sdk = 35, tickMs = 50)
            .also { links += it; it.start() }

    private fun isAck(bytes: ByteArray) = bytes.size >= 3 && bytes[0] == 0xa5.toByte() && bytes[2].toInt() == Frames.V2_ACK

    @Test fun `stop while a write on a logged-in socket waits closes the socket and ends the link thread within 1 s`() {
        val connector = FakeConnector { FakeBandSocket(FakeBand()) }
        val l = link(connector)
        waitFor("login") { (connector.sockets.firstOrNull() as? FakeBandSocket)?.band?.loggedIn == true }
        val s = connector.sockets[0] as FakeBandSocket
        val blocked = CountDownLatch(1)
        s.beforeWrite = { if (isAck(it)) { blocked.countDown(); s.awaitClosed() } }
        s.push(s.band.stats(142))
        assertTrue("the ack write waits", blocked.await(2, TimeUnit.SECONDS))

        val t0 = System.nanoTime()
        l.stop()
        assertTrue("stop returns at once", (System.nanoTime() - t0) / 1_000_000 < 100)
        waitFor("the socket closes within 1.5 s", 1_500) { s.closed }
        s.reader!!.join(1_500)
        assertFalse("the link thread ends", s.reader!!.isAlive)
    }

    @Test fun `a stats start held up when stop runs never reaches the band, and the stats stop is the last command`() {
        val connector = FakeConnector { FakeBandSocket(FakeBand()) }
        val paused = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = FakeConnector { n ->
            connector.connect()!!.also { sock ->
                sock as FakeBandSocket
                sock.beforeWrite = { bytes ->
                    if (n == 1 && isAck(bytes) && Pair(1L, 27L) in sock.band.commands && paused.count > 0) {
                        paused.countDown()
                        uninterruptibly { release.await() }
                    }
                }
            }
        }
        val held = BandLink(hexBytes(TEST_KEY), first, onHeart = {}, phoneName = "Test phone", sdk = 35, tickMs = 50).also { links += it; it.start() }
        assertTrue("the link pauses before its stats start", paused.await(3, TimeUnit.SECONDS))
        val band = (connector.sockets[0] as FakeBandSocket).band
        assertFalse(Pair(8L, 45L) in band.commands)

        held.stop()
        val before = band.commands.size
        release.countDown()
        waitFor("the stats stop reaches the band") { Pair(8L, 46L) in band.commands }
        Thread.sleep(600)
        assertEquals(listOf(Pair(8L, 46L)), band.commands.drop(before))
        assertEquals(Pair(8L, 46L), band.commands.last())
        assertEquals(1, first.calls.get())
    }

    @Test fun `every socket the link opened is closed when stop lands at any moment around a drop`() {
        val rnd = Random(5)
        repeat(60) { round ->
            val connector = FakeConnector { FakeBandSocket(FakeBand()) }
            val l = BandLink(hexBytes(TEST_KEY), connector, onHeart = {}, phoneName = "p", sdk = 35, tickMs = 50, dropRetryMs = 1)
                .also { links += it; it.start() }
            waitFor("login") { (connector.sockets.firstOrNull() as? FakeBandSocket)?.band?.loggedIn == true }
            (connector.sockets[0] as FakeBandSocket).drop()
            val spin = rnd.nextInt(0, 2_000_000)
            val t = System.nanoTime()
            while (System.nanoTime() - t < spin) Thread.onSpinWait()
            l.stop()
            waitFor("round $round: every socket closes", 1_500) { connector.sockets.all { (it as FakeBandSocket).closed } }
            connector.sockets.forEach { (it as FakeBandSocket).reader?.let { r -> r.join(1_500); assertFalse("round $round: the link thread ends", r.isAlive) } }
        }
    }

    @Test fun `stop while a connect waits aborts it and ends the link thread within 1 s`() {
        val waiting = CountDownLatch(1)
        val aborted = CountDownLatch(1)
        var loopThread: Thread? = null
        val l = link(object : BandConnector {
            override fun connect(): BandSocket? {
                loopThread = Thread.currentThread()
                waiting.countDown()
                uninterruptibly { aborted.await() }
                throw java.io.IOException("aborted")
            }
            override fun cancel() = aborted.countDown()
        })
        assertTrue(waiting.await(2, TimeUnit.SECONDS))
        val t0 = System.nanoTime()
        l.stop()
        assertTrue("stop returns at once", (System.nanoTime() - t0) / 1_000_000 < 100)
        loopThread!!.join(1_000)
        assertFalse("the link thread ends", loopThread!!.isAlive)
    }

    @Test fun `a link paused just before a connect makes no connect once stop ran`() {
        val connector = FakeConnector { FakeBandSocket(FakeBand()) }
        val paused = CountDownLatch(1)
        val release = CountDownLatch(1)
        var loopThread: Thread? = null
        connector.beforeConnect = {
            if (connector.calls.get() >= 1) { loopThread = Thread.currentThread(); paused.countDown(); uninterruptibly { release.await() } }
        }
        val l = link(connector)
        waitFor("login") { (connector.sockets.firstOrNull() as? FakeBandSocket)?.band?.loggedIn == true }
        (connector.sockets[0] as FakeBandSocket).drop()
        assertTrue("the link pauses before its next connect", paused.await(3, TimeUnit.SECONDS))
        l.stop()
        release.countDown()
        loopThread!!.join(1_000)
        assertFalse("the link thread ends", loopThread!!.isAlive)
        assertEquals(1, connector.calls.get())
        assertTrue((connector.sockets[0] as FakeBandSocket).closed)
    }
}
