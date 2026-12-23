package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HeartRetentionTest {
    private val day = LocalDate.of(2025, 4, 18)
    private val start = at(10, 0, day)
    private val stop = start + 39 * MIN
    private val swim = Session("water", day.iso(), start + 520, stop + 900, ItemType.CARDIO, exerciseId = "pool",
        timedFrom = start + 520, timedTo = stop + 900, sourceId = "hc", avgHr = 127)
    private val gym = Session("gym", day.iso(), stop + 9 * MIN, stop + 74 * MIN, ItemType.PROGRAM,
        timedFrom = stop + 9 * MIN, timedTo = stop + 74 * MIN)
    private val clock = FakeClocks(stop + 90 * MIN)
    private val zone: ZoneId = TEST_ZONE
    private val source = FakeHeart()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: KhonDatabase
    private lateinit var dao: KhonDao
    private lateinit var repo: KhonRepository
    private lateinit var fill: HeartFill

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
        dao = db.dao()
        repo = KhonRepository(dao, clocks = clock, zone = { zone })
        fill = repo.heartFill(source, scope)
        dao.upsert(Exercise("pool", "Pool", Kind.CARDIO, modalityId = "swim"))
        dao.upsertSessions(listOf(swim, gym))
    }

    @After fun close() {
        source.release()
        scope.cancel()
        db.close()
    }

    @Test fun emptyOrConflictingRetriesCannotReplacePartialGymOrSwimRecords() = runBlocking {
        for (workout in listOf(gym, swim)) {
            val range = requireNotNull(hrWindow(workout, zone))
            val row = hrRow(workout.id, range, readHeart(sparse(range, 127), range), clock.wall, null)
            dao.upsertSessionHr(row)
        }
        val original = dao.sessionHrOnce().associate { it.sessionId to it.samples }
        for (reply in listOf<suspend (HrRange) -> List<HeartRecord>>({ emptyList() }, { sparse(it, 138) })) {
            source.answer = reply
            fill.pass()
            assertEquals(original, dao.sessionHrOnce().associate { it.sessionId to it.samples })
        }
    }

    @Test fun swimReviewRechecksTheSessionAndSwimExerciseBeforeWriting() = runBlocking {
        val pool = requireNotNull(dao.exercise("pool"))
        source.answer = { everyMinute(it) }
        suspend fun heldRead(change: suspend () -> Unit) = coroutineScope {
            source.hold()
            val pending = async { fill.refreshSwim(swim.id) }
            withTimeout(5_000) { source.reached.await() }
            change()
            source.release()
            pending.await()
        }
        for (other in listOf(pool.copy(modalityId = "bike"), pool.copy(kind = Kind.STRENGTH))) {
            assertEquals(HrReread.DROPPED, heldRead { dao.upsert(other) })
            assertNull(dao.sessionHr(swim.id))
            dao.upsert(pool)
        }
        assertEquals(HrReread.DROPPED, heldRead { dao.upsert(swim.copy(note = "changed")) })
        assertNull(dao.sessionHr(swim.id))
        assertEquals(HrReread.FILLED, heldRead { dao.upsert(pool.copy(name = "Renamed")) })
    }

    @Test fun removalDuringReviewPreventsProviderCommit() = runBlocking {
        source.answer = { everyMinute(it) }
        source.hold()
        val next = async { fill.refreshSwim(swim.id) }
        withTimeout(5_000) { source.reached.await() }
        assertTrue(fill.removeHeartRate(swim.id))
        source.release()
        assertEquals(HrReread.DROPPED, next.await())
        assertEquals(HrState.OFF, dao.sessionHr(swim.id)?.state)
    }

    @Test fun aCompleteForegroundReadKeepsEveryEarlierBucketSeparateFromNewStatistics() = runBlocking {
        for (s in listOf(swim, gym)) {
            val range = requireNotNull(hrWindow(s, zone))
            val partial = hrRow(s.id, range, readHeart(sparse(range, 127), range), clock.wall - FOREGROUND_GAP_MS, null)
            dao.upsertSessionHr(partial)
            source.answer = { everyMinute(it, 138) }
            fill.pass()
            val current = requireNotNull(dao.sessionHr(s.id))
            assertEquals(138, current.avgHr)
            assertEquals(138, current.maxHr)
            assertTrue(rowBuckets(current).all { it.bpm == 138 })
            assertEquals(listOf(EarlierHr(partial.origin, partial.samples)), current.earlier)
        }
    }

    @Test fun completeLateDataCoexistsWithTheChartAndEarlierBucketsAcrossBackupAndRemoval() = runBlocking {
        val range = requireNotNull(hrWindow(swim, zone))
        val partial = hrRow(swim.id, range, readHeart(sparse(range, 127), range), clock.wall, null)
        dao.upsertSessionHr(partial)
        val file = "sport,start,end,minute,bpm,average,maximum\n" +
            "swim,${day}T10:00:00+05:00,${day}T10:39:00+05:00,10:10,114,,\n"
        assertTrue(repo.importMiFitness(repo.previewMiFitness(file.byteInputStream())))
        val supplement = requireNotNull(dao.sessionHr(swim.id)?.miFitness)
        clock.pass(FOREGROUND_GAP_MS)
        source.answer = { everyMinute(it, 138, "watch") }
        assertEquals(HrReread.FILLED, fill.refreshSwim(swim.id))
        val promoted = requireNotNull(dao.sessionHr(swim.id))
        assertEquals(listOf(EarlierHr("mi", partial.samples)), promoted.earlier)
        assertEquals(supplement, promoted.miFitness)
        assertEquals("watch", promoted.origin)
        assertEquals(138, promoted.avgHr)
        val backup = repo.exportJson()
        assertTrue(backup.contains(partial.samples))
        repo.importJson(backup, true)
        assertEquals(promoted, dao.sessionHr(swim.id))
        assertEquals(HrReread.FILLED, fill.rereadHeartRate(swim.id))
        assertEquals(promoted.earlier, dao.sessionHr(swim.id)?.earlier)
        assertTrue(fill.removeHeartRate(swim.id))
        assertEquals(HrState.OFF, dao.sessionHr(swim.id)?.state)
        assertNull(dao.sessionHr(swim.id)?.earlier)
        assertNull(dao.sessionHr(swim.id)?.miFitness)
        assertFalse(repo.exportJson().contains(partial.samples))
    }

    @Test fun aStrictExtensionNeedsNoSecondCopyButBothReviewAndOrdinaryReadsSaveChangedBuckets() = runBlocking {
        val range = requireNotNull(hrWindow(swim, zone))
        val partial = hrRow(swim.id, range, readHeart(sparse(range, 127), range), clock.wall - FOREGROUND_GAP_MS, null)
        dao.upsertSessionHr(partial)
        source.answer = { everyMinute(it, 127) }
        fill.pass()
        assertEquals(HrState.FILLED, dao.sessionHr(swim.id)?.state)
        assertNull(dao.sessionHr(swim.id)?.earlier)
        for (review in listOf(false, true)) {
            dao.upsertSessionHr(partial)
            source.answer = { everyMinute(it, 130) }
            if (review) fill.refreshSwim(swim.id) else fill.pass()
            val updated = requireNotNull(dao.sessionHr(swim.id))
            assertEquals(130, updated.avgHr)
            assertEquals(listOf(EarlierHr(partial.origin, partial.samples)), updated.earlier)
        }
    }

    @Test fun anInvalidEarlierSampleCannotEraseTheMainRecordingOrChangeItsStats() = runBlocking {
        val range = requireNotNull(hrWindow(swim, zone))
        val row = hrRow(swim.id, range, readHeart(everyMinute(range, 130), range), clock.wall, null)
        val valid = EarlierHr("watch", "0:111,5:120")
        dao.upsertSessionHr(row.copy(earlier = listOf(valid, valid, EarlierHr("bad", "5:111,5:120"),
            EarlierHr("bad", "0:9"), EarlierHr("bad", "1:110"), EarlierHr("bad", "3000:110"))))
        val exported = repo.exportJson()
        repo.importJson(exported, true)
        assertEquals(row.copy(earlier = listOf(valid)), dao.sessionHr(swim.id))
        val malformed = exported.replace("\"samples\": \"0:111,5:120\"", "\"samples\": {}")
        assertNotEquals(exported, malformed)
        repo.importJson(malformed, true)
        assertEquals(row, dao.sessionHr(swim.id))
        val removed = row.copy(state = HrState.OFF, samples = "", avgHr = null, maxHr = null)
        assertNull(importedHr(listOf(removed.copy(earlier = listOf(valid))), setOf(swim.id)).single().earlier)
    }
}
