package dev.mirzohidkhon.khonfitness.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BandSessionTest {
    private fun session(key: String = TEST_KEY) = BandSession(hexBytes(key), "Test phone", 35, random = { it.fill(0x11) })

    private fun loggedIn(): Pair<BandSession, FakeBand> {
        val s = session()
        val band = FakeBand()
        assertEquals(listOf(BandEvent.LoggedIn), converse(s, band))
        return s to band
    }

    private fun samples(events: List<BandEvent>) = events.filterIsInstance<BandEvent.HeartSample>().map { it.bpm }

    @Test fun `C5 with the band's key the session logs in and starts the stats stream encrypted`() {
        val (s, band) = loggedIn()
        assertTrue(s.loggedIn)
        assertTrue("step 3 carries the right HMAC", band.step3Valid)
        assertEquals(listOf(Pair(1L, 26L), Pair(1L, 27L), Pair(8L, 45L)), band.commands.toList())
        assertEquals(listOf(Pair(8L, 45L)), band.encryptedCommands.toList())
    }

    @Test fun `C6 with another key the band's HMAC fails, login is refused, and no step 3 or start goes out`() {
        val s = session()
        val band = FakeBand(OTHER_KEY)
        assertEquals(listOf(BandEvent.LoginRefused), converse(s, band))
        assertFalse(s.loggedIn)
        assertEquals(listOf(Pair(1L, 26L)), band.commands.toList())
        assertNull(s.stopCommand())
    }

    @Test fun `C7 a band that answers version 1 is unsupported and gets nothing more`() {
        val s = session()
        val band = FakeBand(version = 1)
        val sent = mutableListOf<ByteArray>()
        val first = s.opened(0).writes.also { sent += it }
        val events = mutableListOf<BandEvent>()
        for (r in band.receive(first.single())) s.received(r).also { events += it.events; sent += it.writes }
        assertEquals(listOf(BandEvent.Unsupported), events)
        assertEquals(listOf(Frames.versionRequest.hex()), sent.map { it.hex() })
        val later = s.received(Frames.encodeV2(Frames.V2_SESSION_CONFIG, 0, bytesOf(2)))
        assertTrue(later.writes.isEmpty() && later.events.isEmpty())
        assertTrue(s.tick(60_000).events.isEmpty())
    }

    @Test fun `C8 an encrypted stats event with heart rate 142 is one sample of 142`() {
        val (s, band) = loggedIn()
        assertEquals(listOf(142), samples(s.received(band.stats(142)).events))
    }

    @Test fun `C9 a stats event without the heart rate field, or with 0, 20 or 250, is no sample`() {
        val (s, band) = loggedIn()
        for (bpm in listOf(null, 0, 20, 250)) assertEquals("bpm $bpm", emptyList<Int>(), samples(s.received(band.stats(bpm)).events))
        assertEquals(listOf(30, 240), samples(s.received(band.stats(30) + band.stats(240)).events))
    }

    @Test fun `C10 three data frames from the band get three acks with their sequence numbers`() {
        val (s, band) = loggedIn()
        val before = band.acks.size
        val seqs = listOf(band.nextSeq, band.nextSeq + 1, band.nextSeq + 2)
        val frames = (0 until 3).map { band.stats(70 + it) }
        val writes = frames.flatMap { s.received(it).writes }
        assertEquals(3, writes.size)
        writes.forEach { band.receive(it) }
        assertEquals(seqs, band.acks.drop(before))
    }

    @Test fun `the stop command is the encrypted stats stop`() {
        val (s, band) = loggedIn()
        band.receive(s.stopCommand()!!)
        assertEquals(Pair(8L, 46L), band.encryptedCommands.last())
    }

    @Test fun `no version answer in 5 s or no login in 10 s stalls the session`() {
        val s = session()
        s.opened(1_000)
        assertTrue(s.tick(5_999).events.isEmpty())
        assertEquals(listOf(BandEvent.Stalled), s.tick(6_000).events)

        val t = session()
        val band = FakeBand()
        val v = band.receive(t.opened(0).writes.single())
        t.received(v.single())
        assertTrue(t.tick(9_999).events.isEmpty())
        assertEquals(listOf(BandEvent.Stalled), t.tick(10_000).events)
    }

    @Test fun `bytes from the band in any chunk size give the same login`() {
        val s = session()
        val band = FakeBand()
        var toBand = s.opened(0).writes
        val events = mutableListOf<BandEvent>()
        while (toBand.isNotEmpty()) {
            val next = mutableListOf<ByteArray>()
            for (w in toBand) for (r in band.receive(w)) for (b in r) s.received(byteArrayOf(b)).also { events += it.events; next += it.writes }
            toBand = next
        }
        assertEquals(listOf(BandEvent.LoggedIn), events)
    }
}
