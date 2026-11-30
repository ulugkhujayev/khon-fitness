package dev.mirzohidkhon.khonfitness.band

import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The link's [BandLink] onSample: once per bpm the band sends, never for the ticker's repeats, never after stop. */
class BandSampleTest {
    private val samples = CopyOnWriteArrayList<Int>()
    private val hearts = CopyOnWriteArrayList<LiveHeart>()
    private var link: BandLink? = null

    @After fun close() { link?.stop() }

    @Test fun `H5 one call per band sample, none for the ticker's repeats, none after stop returns`() {
        val connector = FakeConnector { FakeBandSocket(FakeBand()) }
        val l = BandLink(hexBytes(TEST_KEY), connector, onHeart = { hearts += it }, phoneName = "p", sdk = 35, tickMs = 10, onSample = { samples += it })
            .also { link = it; it.start() }
        waitFor("login") { (connector.sockets.firstOrNull() as? FakeBandSocket)?.band?.loggedIn == true }
        val s = connector.sockets[0] as FakeBandSocket
        s.push(s.band.stats(150))
        waitFor("Live") { l.heart == LiveHeart.Live(150) }
        Thread.sleep(300)
        assertEquals(listOf(150), samples)
        s.push(s.band.stats(150))
        s.push(s.band.stats(151))
        waitFor("the second value") { samples.size == 3 }
        Thread.sleep(200)
        assertEquals(listOf(150, 150, 151), samples)

        l.stop()
        val atStop = samples.toList()
        repeat(5) { s.push(s.band.stats(160 + it)) }
        Thread.sleep(300)
        assertEquals(atStop, samples)
        assertEquals(LiveHeart.Off, l.heart)
    }
}
