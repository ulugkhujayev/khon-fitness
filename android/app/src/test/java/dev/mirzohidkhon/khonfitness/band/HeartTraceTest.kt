package dev.mirzohidkhon.khonfitness.band

import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.timer.acceptsSample
import dev.mirzohidkhon.khonfitness.timer.buildPhases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartTraceTest {
    @Test fun `H3 two samples in one second of run time keep one point with the second value`() {
        val t = emptyList<HeartPoint>().plusSample(20.2f, 150).plusSample(20.7f, 153).plusSample(21.0f, 154)
        assertEquals(listOf(HeartPoint(20.7f, 153), HeartPoint(21.0f, 154)), t)
    }

    @Test fun `H1 samples at 10, 12 and 15 s stay in order`() {
        val t = emptyList<HeartPoint>().plusSample(10f, 120).plusSample(12f, 125).plusSample(15f, 131)
        assertEquals(listOf(HeartPoint(10f, 120), HeartPoint(12f, 125), HeartPoint(15f, 131)), t)
    }

    @Test fun `H8 zones by percent of max 181, each lower edge inclusive`() {
        val bpm = listOf(108, 109, 126, 127, 145, 163, 181, 200)
        assertEquals(listOf(0, 1, 1, 2, 3, 4, 4, 4), bpm.map { HeartZones.zoneOf(it.toDouble(), 181) })
    }

    /** The expected pieces are what the mockup's runs() in lhr05/session.js gives for the same points. */
    @Test fun `H7 pieces never cross a section, take the zone of the mean, and a gap over 6 s is a bridge`() {
        val sections = traceSections(listOf(60, 60))
        val p = listOf(10 to 110, 12 to 118, 14 to 125, 16 to 131, 23 to 133, 25 to 135, 59 to 140, 60 to 150, 62 to 152, 68 to 152)
            .map { (t, v) -> HeartPoint(t.toFloat(), v) }
        val got = tracePieces(p, sections, 200).map { listOf(it.zone, it.section, it.bridge, it.points.map { pt -> pt.atSec.toInt() }) }
        assertEquals(
            listOf(
                listOf(0, 0, false, listOf(10, 12)),
                listOf(1, 0, false, listOf(12, 14, 16)),
                listOf(1, 0, true, listOf(16, 23)),
                listOf(1, 0, false, listOf(23, 25)),
                listOf(1, 0, true, listOf(25, 59)),
                listOf(2, 1, false, listOf(60, 62, 68)),
            ),
            got,
        )
    }

    @Test fun `without a max the pieces have no zone and split only by section and bridge`() {
        val p = listOf(HeartPoint(1f, 90), HeartPoint(2f, 170), HeartPoint(3f, 100), HeartPoint(10f, 101))
        val got = tracePieces(p, traceSections(listOf(60)), null)
        assertEquals(listOf(null to false, null to true), got.map { it.zone to it.bridge })
        assertEquals(listOf(1f, 2f, 3f), got[0].points.map { it.atSec })
    }

    @Test fun `a point on a section edge belongs to the section that starts there`() {
        val s = traceSections(listOf(600, 240, 180))
        assertEquals(listOf(0, 1, 1, 2, 2), listOf(599.9f, 600f, 839.9f, 840f, 2000f).map { s.indexAt(it) })
    }

    @Test fun `H2 a sample counts only while its run is counting`() {
        val run = TimerState("s", "t", buildPhases(0, 60, 30, 2), remaining = 60.0, runId = "r1")
        val active = run.copy(awaitingStart = false)
        assertTrue(acceptsSample(active, "r1"))
        assertFalse("another run", acceptsSample(active, "r0"))
        assertFalse("before Start", acceptsSample(run.copy(awaitingStart = true), "r1"))
        assertFalse("get ready", acceptsSample(active.copy(preparation = 2.0), "r1"))
        assertFalse("paused", acceptsSample(active.copy(paused = true), "r1"))
        assertFalse("after the last round", acceptsSample(active.copy(index = 3), "r1"))
        assertFalse("no run", acceptsSample(null, "r1"))
    }
}
