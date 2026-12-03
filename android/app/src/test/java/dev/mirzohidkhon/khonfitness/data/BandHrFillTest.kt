package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The heart rate fill over the band's stored values and Health Connect ([CombinedHeartSource]) against Room: which
 * origin wins, the failure rules, the reread guard of a band-filled row, and the commit checks with the real DAO.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BandHrFillTest {
    private lateinit var db: KhonDatabase
    private lateinit var dao: KhonDao
    private lateinit var repo: KhonRepository
    private lateinit var writer: BandHrWriter
    private lateinit var fill: HeartFill
    private lateinit var scope: CoroutineScope
    private lateinit var heart: FakeHeart
    private lateinit var clocks: FakeClocks
    private val t = at(18, 0)
    /** A run's range: `[timedFrom, timedTo + 60 s)` of a run from 18:00 to 18:35, finished at 18:40. */
    private val range = HrRange(t, t + 36 * MIN)
    private val mi = "com.mi.health"

    @Before fun open() = open(band = { BandHeartSource(it, writer) })

    private fun open(band: (KhonDao) -> HeartSource) {
        heart = FakeHeart()
        clocks = FakeClocks(t + 40 * MIN)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
        dao = db.dao()
        writer = BandHrWriter(dao, scope)
        repo = KhonRepository(dao, clocks = clocks, zone = { TEST_ZONE }, requestFill = { fill.fillHeartRate() }, drainBand = { writer.drained() })
        fill = HeartFill(dao, CombinedHeartSource(heart, band(dao)), scope, { repo.generation }, clocks, { TEST_ZONE })
    }

    @After fun close() { scope.cancel(); db.close() }

    private fun fresh() { close(); open() }

    private fun round(id: String, i: Int) = IntervalLog("$id$i", id, i, startedAt = t + (3 + 7 * i) * MIN, endedAt = t + (7 + 7 * i) * MIN)

    private suspend fun run(id: String, finished: Boolean = true): Session {
        val s = Session(id, "2026-11-20", t, finishedAt = if (finished) t + 40 * MIN else null, itemType = ItemType.CARDIO, exerciseId = "nor",
            exerciseName = "Norwegian 4x4", timeSec = 2_100, timedFrom = t, timedTo = t + 35 * MIN)
        dao.insertSessionWithLogs(s, emptyList(), (0 until 4).map { round(id, it) })
        return s
    }

    /** A band value every [stepMs] in `[from, to)`; inside round i at 160 + i, else 120. */
    private suspend fun band(id: String, from: Long = t, to: Long = t + 35 * MIN, stepMs: Long = 5_000, bpm: (Long) -> Int = ::roundBpm) {
        for (time in from until to step stepMs) writer.record(id, time, bpm(time))
        withTimeout(10_000) { writer.drained() }
    }

    private fun roundBpm(time: Long): Int = (0 until 4).firstOrNull { time - t in (3 + 7 * it) * MIN until (7 + 7 * it) * MIN }?.let { 160 + it } ?: 120

    private fun miEveryMinute(from: Long, count: Int, bpm: Int = 130) = listOf(HeartRecord(mi, (0 until count).map { HeartPoint(from + it * MIN, bpm) }))

    private suspend fun row(id: String) = dao.sessionHr(id)
    private suspend fun awaitPasses(n: Int) { withTimeout(10_000) { fill.passes.first { it >= n } } }
    private val noPermission: suspend (HrRange) -> List<HeartRecord> = { error("no heart rate permission") }

    private suspend fun bandFilled(id: String = "c"): SessionHr {
        run(id); band(id)
        assertEquals(HrReread.FILLED, fill.rereadHeartRate(id))
        return row(id)!!.also { assertEquals(BAND_ORIGIN, it.origin) }
    }

    @Test fun `C7 Save after a run with band values fills the row from the band and every round shows its average`() = runBlocking {
        val opened = run("c", finished = false)
        band("c")
        val saved = repo.saveCardioEdits(opened, opened.copy(note = "4x4"), emptyMap(), clocks.wall)
        assertEquals(CardioSaveResult.Saved, saved)
        awaitPasses(1)
        val r = row("c")!!
        assertEquals(HrState.FILLED, r.state)
        assertEquals(BAND_ORIGIN, r.origin)
        assertEquals(range, HrRange(r.fromMs, r.toMs))
        assertEquals(420, r.sampleCount)
        assertEquals(163, r.maxHr)
        assertNotNull(r.avgHr)
        val facts = hrFacts(dao.session("c")!!, r, TEST_ZONE)
        assertEquals(listOf(160, 161, 162, 163), dao.intervalLogsFor("c").map { roundAverage(facts, it) })
    }

    @Test fun `C8 Health Connect unavailable or without permission still fills from the band`() = runBlocking {
        run("c"); band("c")
        heart.answer = noPermission
        fill.fillHeartRate()
        awaitPasses(1)
        assertEquals(HrState.FILLED, row("c")!!.state)
        assertEquals(BAND_ORIGIN, row("c")!!.origin)
        assertEquals(BAND_ORIGIN, row("c")!!.origins)
    }

    @Test fun `a failed Health Connect reread with a short band start keeps the row Health Connect filled`() = runBlocking {
        run("c"); band("c", to = t + 2 * MIN, stepMs = 2_400)
        heart.answer = { miEveryMinute(t, 35, bpm = 145) }
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("c"))
        val filled = row("c")!!
        assertEquals(mi, filled.origin)
        assertEquals(145, filled.avgHr)
        heart.answer = noPermission
        assertEquals(HrReread.FAILED, fill.rereadHeartRate("c"))
        assertEquals(filled, row("c"))
    }

    @Test fun `a failed Health Connect reread never replaces a filled row, also when the band alone is complete`() = runBlocking {
        run("c")
        band("c", to = t + 3 * MIN, stepMs = 18_000) { 120 }
        band("c", from = t + 32 * MIN, to = t + 35 * MIN, stepMs = 18_000) { 120 }
        heart.answer = { listOf(HeartRecord(mi, (0 until 35).map { HeartPoint(t + it * MIN, roundBpm(t + it * MIN)) })) }
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("c"))
        val filled = row("c")!!
        assertEquals(mi, filled.origin)
        val rounds = (0 until 4).map { roundAverage(HrFacts.Filled(filled), round("c", it)) }
        assertEquals(listOf(160, 161, 162, 163), rounds)
        heart.answer = noPermission
        assertEquals(HrReread.FAILED, fill.rereadHeartRate("c"))
        assertEquals(filled, row("c"))
    }

    @Test fun `a failed Health Connect pass with a short band start leaves the waiting row for the next pass`() = runBlocking {
        run("c"); band("c", to = t + 2 * MIN, stepMs = 2_400)
        heart.answer = { emptyList() }
        assertEquals(HrReread.WAITING, fill.rereadHeartRate("c"))
        val waiting = row("c")!!
        clocks.wall = t + 8 * DAY_MS
        heart.answer = noPermission
        fill.fillHeartRate()
        awaitPasses(1)
        assertEquals(waiting, row("c"))
        heart.answer = { miEveryMinute(t, 35, bpm = 145) }
        fill.fillHeartRate()
        awaitPasses(2)
        assertEquals(HrState.FILLED, row("c")!!.state)
        assertEquals(mi, row("c")!!.origin)
    }

    @Test fun `C9 Health Connect throws and no band value is in the window fails and writes nothing`() = runBlocking {
        run("c")
        band("c", from = t - 60 * MIN, to = t - 1)
        heart.answer = noPermission
        fill.fillHeartRate()
        awaitPasses(1)
        assertNull(row("c"))
        assertEquals(HrReread.FAILED, fill.rereadHeartRate("c"))
        assertNull(row("c"))
    }

    @Test fun `C9 C22 Health Connect's failure without band values is rethrown as the same exception`() = runBlocking {
        val boom = IllegalStateException("Health Connect is not available")
        val source = CombinedHeartSource({ throw boom }, BandHeartSource(dao, writer))
        try { source.records(range); fail("throws") } catch (e: IllegalStateException) { assertSame(boom, e) }
    }

    @Test fun `C10 Mi Fitness values and band values list both origins, the band has the most samples`() = runBlocking {
        run("c")
        band("c", stepMs = 5_000, to = t + 400 * 5_000L)
        heart.answer = { miEveryMinute(t, 35) }
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("c"))
        val r = row("c")!!
        assertEquals(BAND_ORIGIN, r.origin)
        assertEquals(400, r.sampleCount)
        assertEquals(listOf(BAND_ORIGIN, mi).sorted().joinToString(","), r.origins)
    }

    @Test fun `C21 a dense band start loses to the only complete origin`() = runBlocking {
        run("c")
        band("c", to = t + 2 * MIN, stepMs = 1_000) { 150 }
        heart.answer = { miEveryMinute(t, 35) }
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("c"))
        val r = row("c")!!
        assertEquals(mi, r.origin)
        assertEquals(35, r.sampleCount)
        assertEquals(130, r.avgHr)

        val reading = readHeart(listOf(HeartRecord(BAND_ORIGIN, (0 until 120).map { HeartPoint(t + it * 1_000L, 150) })) + miEveryMinute(t, 35), range)
        assertEquals(mi, reading.origin)
        assertTrue(reading.complete)
    }

    @Test fun `C21 no complete origin keeps the most samples, as before`() {
        val band = HeartRecord(BAND_ORIGIN, (0 until 120).map { HeartPoint(t + it * 1_000L, 150) })
        val reading = readHeart(listOf(band) + miEveryMinute(t, 5), range)
        assertEquals(BAND_ORIGIN, reading.origin)
        assertEquals(false, reading.complete)
    }

    @Test fun `C13 reread after a Replace import that took the band values away keeps the band-filled row`() = runBlocking {
        val filled = bandFilled()
        val file = repo.exportJson()
        repo.importJson(file, replace = true)
        assertEquals(emptyList<BandHr>(), dao.bandHrOnce())
        assertEquals(filled, row("c"))
        heart.answer = { emptyList() }
        assertEquals(HrReread.DROPPED, fill.rereadHeartRate("c"))
        assertEquals(filled, row("c"))
        val facts = hrFacts(dao.session("c")!!, row("c"), TEST_ZONE)
        assertEquals(listOf(160, 161, 162, 163), dao.intervalLogsFor("c").map { roundAverage(facts, it) })
    }

    @Test fun `C14 reread with the band values present reads them again and fills`() = runBlocking {
        val first = bandFilled()
        clocks.pass(MIN)
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("c"))
        val again = row("c")!!
        assertEquals(BAND_ORIGIN, again.origin)
        assertTrue(again.fetchedAt > first.fetchedAt)
        assertEquals(first.copy(fetchedAt = again.fetchedAt), again)
    }

    @Test fun `C23 reread of a restored band-filled row with no band values`() = runBlocking {
        val cases: List<Triple<String, Long, suspend (HrRange) -> List<HeartRecord>>> = listOf(
            Triple("empty, waiting age", t + 40 * MIN, { emptyList() }),
            Triple("empty, none age", range.toMs + 8 * DAY_MS, { emptyList() }),
            Triple("incomplete, waiting age", t + 40 * MIN, { miEveryMinute(t, 3) }),
            Triple("incomplete, none age", range.toMs + 8 * DAY_MS, { miEveryMinute(t, 3) }),
        )
        for ((name, now, answer) in cases) {
            fresh()
            val filled = bandFilled()
            dao.clearBandHr()
            clocks.wall = now
            heart.answer = answer
            assertEquals(name, HrReread.DROPPED, fill.rereadHeartRate("c"))
            assertEquals(name, filled, row("c"))
        }

        fresh()
        val filled = bandFilled()
        dao.clearBandHr()
        heart.answer = noPermission
        assertEquals(HrReread.FAILED, fill.rereadHeartRate("c"))
        assertEquals(filled, row("c"))
        heart.answer = { miEveryMinute(t, 35) }
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("c"))
        assertEquals(mi, row("c")!!.origin)
        assertEquals(130, row("c")!!.avgHr)
    }

    @Test fun `C24 Remove keeps the band values, a pass keeps off, a reread fills again from them`() = runBlocking {
        bandFilled()
        val values = dao.bandHrOnce()
        assertTrue(fill.removeHeartRate("c"))
        val off = row("c")!!
        assertEquals(HrState.OFF, off.state)
        assertEquals(values, dao.bandHrOnce())
        fill.fillHeartRate()
        awaitPasses(1)
        assertEquals(off, row("c"))
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("c"))
        assertEquals(BAND_ORIGIN, row("c")!!.origin)
        assertEquals(HrState.FILLED, row("c")!!.state)
    }

    @Test fun `C17 values of another session in the window count for both, the lower session id wins a tie`() = runBlocking {
        run("a"); run("b")
        band("a", from = t, to = range.toMs) { 140 }
        writer.record("a", t - 1, 200)
        writer.record("a", range.toMs, 200)
        writer.record("b", t, 100)
        writer.record("b", range.toMs - 1, 101)
        withTimeout(10_000) { writer.drained() }
        val source = BandHeartSource(dao, writer)
        val records = source.records(range)
        assertEquals(records, source.records(range))
        val points = records.single().samples
        assertEquals(HeartPoint(t, 140), points[0])
        assertEquals(HeartPoint(t, 100), points[1])
        assertEquals(HeartPoint(range.toMs - 1, 101), points.last())
        assertTrue(points.none { it.bpm == 200 })

        fill.fillHeartRate()
        awaitPasses(1)
        val a = row("a")!!
        assertEquals(HrState.FILLED, a.state)
        assertEquals(a.copy(sessionId = "b", fetchedAt = 0), row("b")!!.copy(fetchedAt = 0))
        assertEquals(433, a.sampleCount)
        assertEquals("0:140", a.samples.substringBefore(","))
        assertEquals("2155:121", a.samples.substringAfterLast(","))

        repo.deleteSession("b")
        assertEquals(HrReread.FILLED, fill.rereadHeartRate("a"))
        assertEquals(432, row("a")!!.sampleCount)
        assertEquals("2155:140", row("a")!!.samples.substringAfterLast(","))
    }

    @Test fun `C19 a pass after Save waits for the queued values and reads them all`() = runBlocking {
        val opened = run("c", finished = false)
        val reached = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        writer.beforeWrite = { reached.complete(Unit); gate.await() }
        for (time in t until t + 35 * MIN step 5_000) writer.record("c", time, roundBpm(time))
        reached.await()
        assertEquals(CardioSaveResult.Saved, repo.saveCardioEdits(opened, opened, emptyMap(), clocks.wall))
        delay(300)
        assertEquals(0, fill.passes.value)
        assertEquals(emptyList<HrRange>(), heart.calls)
        gate.complete(Unit)
        awaitPasses(1)
        assertEquals(420, dao.bandHrOnce().size)
        assertEquals(HrState.FILLED, row("c")!!.state)
        assertEquals(420, row("c")!!.sampleCount)
    }

    @Test fun `C22 a cancellation from Health Connect with band values propagates and writes nothing`() = runBlocking {
        run("c"); band("c")
        val stop = CancellationException("hc cancelled")
        heart.answer = { throw stop }
        try { fill.rereadHeartRate("c"); fail("propagates") } catch (e: CancellationException) { assertSame(stop, e) }
        assertNull(row("c"))
        try { CombinedHeartSource(heart, BandHeartSource(dao, writer)).records(range); fail("propagates") } catch (e: CancellationException) { assertSame(stop, e) }
    }

    @Test fun `C22 C32 a failed band query with good Health Connect data is BAND_FAILED and writes nothing`() = runBlocking {
        close()
        open(band = { d -> BandHeartSource(object : KhonDao by d { override suspend fun bandHrIn(fromMs: Long, toMs: Long) = error("band query") }, writer) })
        run("c"); band("c")
        heart.answer = { miEveryMinute(t, 35) }
        assertEquals(HrReread.BAND_FAILED, fill.rereadHeartRate("c"))
        assertEquals(emptyList<HrRange>(), heart.calls)
        assertNull(row("c"))
        fill.fillHeartRate()
        awaitPasses(1)
        assertNull(row("c"))
    }

    @Test fun `C28 a held combined read writes nothing after the session, its range, an import or Remove changed`() = runBlocking {
        val cases: List<Pair<String, suspend (String) -> Unit>> = listOf(
            "deleted" to { _ -> repo.deleteSession("c") },
            "date moved" to { _ -> repo.setSessionDate("c", LocalDate.of(2026, 11, 21)) },
            "newer timer run" to { _ -> dao.setTimerClock("c", t, t + 30 * MIN, 2) },
            "replace" to { file -> repo.importJson(file, replace = true) },
            "merge" to { file -> repo.importJson(file, replace = false) },
            "remove" to { _ -> assertTrue(fill.removeHeartRate("c")) },
        )
        for ((name, change) in cases) {
            fresh()
            run("c")
            val file = repo.exportJson()
            band("c")
            heart.answer = { emptyList() }
            heart.hold()
            val read = async { fill.pass() }
            heart.reached.await()
            change(file)
            heart.release()
            read.await()
            when (name) {
                "remove" -> assertEquals(name, HrState.OFF, row("c")!!.state)
                "deleted" -> { assertNull(name, row("c")); assertEquals(name, emptyList<BandHr>(), dao.bandHrOnce()) }
                else -> assertNull(name, row("c"))
            }
        }
    }

    @Test fun `C31 a provider read cancelled inside a pass ends that pass only, the next pass fills`() = runBlocking {
        run("c"); band("c")
        val cancelled = CompletableDeferred<Unit>()
        heart.answer = { cancelled.complete(Unit); throw CancellationException("one provider read cancelled") }
        fill.fillHeartRate()
        withTimeout(5_000) { cancelled.await() }
        awaitPasses(1)
        assertTrue(scope.isActive)
        assertNull(row("c"))
        heart.answer = { emptyList() }
        fill.fillHeartRate()
        awaitPasses(2)
        assertEquals(BAND_ORIGIN, row("c")!!.origin)
        assertEquals(HrState.FILLED, row("c")!!.state)
    }
}
