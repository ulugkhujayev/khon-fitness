package dev.mirzohidkhon.khonfitness.band

import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BandLinkTest {
    private val logs = CopyOnWriteArrayList<String>()
    private val hearts = CopyOnWriteArrayList<LiveHeart>()
    private var link: BandLink? = null

    @After fun close() { link?.stop() }

    private fun link(connector: BandConnector, key: String = TEST_KEY) =
        BandLink(hexBytes(key), connector, onHeart = { hearts += it }, phoneName = "Test phone", sdk = 35, log = { logs += it }, tickMs = 50)
            .also { link = it; it.start() }

    private fun bandSocket(n: Int, key: String = TEST_KEY) = FakeBandSocket(FakeBand(key))

    @Test fun `C18 a drop while live connects again after 300 ms, and after stop no connect follows`() {
        val connector = FakeConnector { bandSocket(it) }
        val l = link(connector)
        waitFor("first login") { (connector.sockets.firstOrNull() as? FakeBandSocket)?.band?.loggedIn == true }
        val first = connector.sockets[0] as FakeBandSocket
        first.push(first.band.stats(142))
        waitFor("live bpm") { l.heart == LiveHeart.Live(142) }

        val droppedAt = System.currentTimeMillis()
        first.drop()
        waitFor("second connect") { connector.calls.get() == 2 }
        val gap = connector.times[1] - droppedAt
        assertTrue("reconnect after $gap ms", gap in 300..1_500)
        waitFor("second login") { (connector.sockets[1] as FakeBandSocket).band.loggedIn }

        l.stop()
        val second = connector.sockets[1] as FakeBandSocket
        waitFor("stop command on the open socket") { Pair(8L, 46L) in second.band.encryptedCommands }
        waitFor("socket closed") { second.closed }
        Thread.sleep(800)
        assertEquals(2, connector.calls.get())
        assertEquals(LiveHeart.Off, l.heart)
        assertEquals(LiveHeart.Off, hearts.last())
    }

    @Test fun `C18 stop while the band keeps failing at once ends the retries`() {
        val connector = FakeConnector { throw java.io.IOException("refused") }
        val l = link(connector)
        waitFor("a few tries") { connector.calls.get() >= 2 }
        l.stop()
        val calls = connector.calls.get()
        Thread.sleep(1_500)
        assertTrue(connector.calls.get() <= calls + 1)
        val after = connector.calls.get()
        Thread.sleep(1_000)
        assertEquals(after, connector.calls.get())
        assertEquals(LiveHeart.Off, l.heart)
    }

    @Test fun `C19 a refused login ends the loop with Off and no further connect`() {
        val connector = FakeConnector { bandSocket(it, OTHER_KEY) }
        val l = link(connector)
        waitFor("Off after the refusal") { l.heart == LiveHeart.Off }
        Thread.sleep(800)
        assertEquals(1, connector.calls.get())
        assertEquals(listOf(LiveHeart.Searching, LiveHeart.Off), hearts.toList())
        val band = (connector.sockets[0] as FakeBandSocket).band
        assertFalse(Pair(1L, 27L) in band.commands)
    }

    @Test fun `an unsupported band or no bonded band ends the loop with Off`() {
        for (connector in listOf(FakeConnector { FakeBandSocket(FakeBand(version = 1)) }, FakeConnector { null })) {
            hearts.clear()
            val l = link(connector)
            waitFor("Off") { l.heart == LiveHeart.Off }
            Thread.sleep(500)
            assertEquals(1, connector.calls.get())
        }
    }

    @Test fun `a sample turns Held and then Searching as it ages, and a new link stays Searching until a bpm`() {
        val clock = java.util.concurrent.atomic.AtomicLong(0)
        val connector = FakeConnector { bandSocket(it) }
        val l = BandLink(hexBytes(TEST_KEY), connector, onHeart = { hearts += it }, phoneName = "p", sdk = 35, now = { clock.get() }, log = { logs += it }, tickMs = 20)
            .also { link = it; it.start() }
        waitFor("login") { (connector.sockets.firstOrNull() as? FakeBandSocket)?.band?.loggedIn == true }
        assertEquals(LiveHeart.Searching, l.heart)
        val s = connector.sockets[0] as FakeBandSocket
        s.push(s.band.stats(150))
        waitFor("Live") { l.heart == LiveHeart.Live(150) }
        clock.set(9_000)
        waitFor("Held") { l.heart == LiveHeart.Held(150) }
        clock.set(21_000)
        waitFor("Searching") { l.heart == LiveHeart.Searching }
    }

    @Test fun `C20 no log line holds the key, a derived key, a nonce, or frame bytes`() {
        val connector = FakeConnector { bandSocket(it) }
        val l = link(connector)
        waitFor("login") { (connector.sockets.firstOrNull() as? FakeBandSocket)?.band?.loggedIn == true }
        val s = connector.sockets[0] as FakeBandSocket
        s.push(s.band.stats(120))
        waitFor("Live") { l.heart == LiveHeart.Live(120) }
        s.drop()
        waitFor("second login") { (connector.sockets.getOrNull(1) as? FakeBandSocket)?.band?.loggedIn == true }
        l.stop()
        waitFor("stopped") { logs.any { it.contains("stopped") } }
        val band = s.band
        val k = band.keys!!
        val secrets = listOf(TEST_KEY, k.decKey.hex(), k.encKey.hex(), k.decNonce.hex(), k.encNonce.hex(), band.phoneNonce!!.hex(), band.watchNonce.hex())
        assertTrue(logs.isNotEmpty())
        for (line in logs) {
            for (x in secrets) assertFalse(line, line.lowercase().contains(x))
            assertFalse("no hex run in: $line", Regex("[0-9a-fA-F]{8,}").containsMatchIn(line))
        }
    }
}
