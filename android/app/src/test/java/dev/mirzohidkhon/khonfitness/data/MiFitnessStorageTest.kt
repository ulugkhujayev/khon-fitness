package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MiFitnessStorageTest {
    private val day = LocalDate.of(2025, 7, 13)
    private val from = at(9, 0, day)
    private val to = at(9, 40, day)
    private val pool = Exercise("water", "Pool", Kind.CARDIO, modalityId = "swim")
    private val swim = Session("s", day.iso(), from, to, ItemType.CARDIO, exerciseId = pool.id,
        timedFrom = from, timedTo = to, sourceId = "pool-timer", avgHr = 115)
    private val gym = Session("g", day.iso(), to + 5 * MIN - 500, to + 80 * MIN, ItemType.PROGRAM,
        timedFrom = to + 5 * MIN - 500, timedTo = to + 80 * MIN)
    private val round = IntervalLog("work", swim.id, 1, 117, startedAt = from, endedAt = to)
    private val range = HrRange(from, to)
    private val clocks = FakeClocks(to + 90 * MIN)
    private val header = "sport,start,end,minute,bpm,average,maximum"
    private val window = "swim,${day}T09:00:00+05:00,${day}T09:40:00+05:00,"
    private val first = "${window}09:01,119,,"
    private val second = "${window}09:25,120,,"
    private val summary = "gym,${day}T09:45:00+05:00,${day}T11:02:00+05:00,,,123,161"
    private val csv = "$first\n$summary\n$second"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val source = FakeHeart()
    private val initial = hrRow(swim.id, range, readHeart(sparse(range), range), clocks.wall, null)
    private var zone: ZoneId = TEST_ZONE
    private lateinit var db: KhonDatabase
    private lateinit var dao: KhonDao
    private lateinit var repo: KhonRepository
    private lateinit var fill: HeartFill

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
        dao = db.dao()
        repo = KhonRepository(dao, clocks = clocks, zone = { zone })
        fill = repo.heartFill(source, scope)
        dao.upsert(pool)
        dao.upsertSessions(listOf(swim, gym))
        dao.upsertIntervalLogs(listOf(round))
        dao.upsertSessionHr(initial)
    }

    @After fun close() {
        source.release()
        scope.cancel()
        db.close()
    }

    private suspend fun preview(data: String = csv) = repo.previewMiFitness("$header\n$data\n".byteInputStream())
    private suspend fun row() = requireNotNull(dao.sessionHr(swim.id))
    private suspend fun supplement() = miFitnessOf(swim, hrFacts(swim, row(), zone))

    @Test fun explicitConfirmationAddsOnlyTheSeparateReadingsAndSummary() = runBlocking {
        dao.recordBandHr(swim.id, from + 30, 106)
        val original = repo.exportJson()
        val plan = preview()
        assertEquals(listOf(MiMatchState.READY, MiMatchState.READY), plan.items.map { it.state })
        assertEquals(original, repo.exportJson())
        assertTrue(repo.importMiFitness(plan))
        val swimRow = row()
        assertEquals(initial, swimRow.copy(miFitness = null))
        assertEquals(listOf(MiMinute(from + MIN, 119), MiMinute(from + 25 * MIN, 120)), supplement()!!.minutes)
        assertNull(supplement()!!.average)
        assertNull(supplement()!!.maximum)
        val gymRow = requireNotNull(dao.sessionHr(gym.id))
        assertEquals(123, gymRow.miFitness!!.average)
        assertEquals(161, gymRow.miFitness.maximum)
        assertEquals(gym.timedTo!! + 2 * MIN, gymRow.miFitness.toMs)
        assertTrue(gymRow.miFitness.minutes.isEmpty())
        assertEquals(0, gymRow.sampleCount)
        assertEquals("", gymRow.samples)
        assertNull(gymRow.avgHr)
        assertNull(gymRow.maxHr)
        assertNull(roundAverage(hrFacts(swim, swimRow, zone), round))
        assertEquals(swim, dao.session(swim.id))
        assertEquals(gym, dao.session(gym.id))
        assertEquals(listOf(round), dao.intervalLogsOnce())
        assertEquals(listOf(BandHr(swim.id, from + 30, 106)), dao.bandHrOnce())
        assertFalse(repo.importMiFitness(plan))
        val again = preview("$second\n$summary\n$first")
        assertTrue(again.items.all { it.state == MiMatchState.ALREADY_SAVED })
        assertFalse(repo.importMiFitness(again))
    }

    @Test fun denseMinutesNeverCountTowardProviderCoverageOrRoundAverages() = runBlocking {
        dao.deleteSessionHr(swim.id)
        val points = (1..37 step 3).joinToString("\n") { "${window}09:${it.toString().padStart(2, '0')},126,," }
        assertTrue(repo.importMiFitness(preview(points)))
        val row = row()
        assertEquals(13, supplement()!!.minutes.size)
        assertEquals(HrState.WAITING, row.state)
        assertEquals(0, row.rawCount)
        assertEquals(0, row.sampleCount)
        assertTrue(rowBuckets(row).isEmpty())
        assertNull(row.avgHr)
        assertNull(row.maxHr)
        assertNull(roundAverage(hrFacts(swim, row, zone), round))
    }

    @Test fun movesOnlyForwardWhenTheOwnerAddsNonconflictingPointsOrASummary() = runBlocking {
        assertTrue(repo.importMiFitness(preview(first)))
        val original = row()
        val bad = preview(first.replace("119", "118"))
        assertEquals(MiMatchState.CONFLICT, bad.items.single().state)
        assertFalse(repo.importMiFitness(bad))
        assertEquals(original, row())
        assertTrue(repo.importMiFitness(preview(second)))
        assertTrue(repo.importMiFitness(preview("${window},,145,166")))
        assertEquals(2, supplement()!!.minutes.size)
        assertEquals(145, supplement()!!.average)
        assertEquals(MiMatchState.CONFLICT, preview("${window},,142,166").items.single().state)
        assertEquals(MiMatchState.ALREADY_SAVED, preview(first).items.single().state)
        val stronger = hrRow(swim.id, range, readHeart(everyMinute(range), range), clocks.wall, null)
        dao.upsertSessionHr(stronger)
        assertTrue(repo.importMiFitness(preview(first)))
        assertEquals(stronger, row().copy(miFitness = null))
        assertEquals(HrState.FILLED, row().state)
    }

    @Test fun confirmationRechecksAllAssignmentsUnderTheWriteLock() = runBlocking {
        val plan = preview()
        suspend fun rejected() {
            assertFalse(repo.importMiFitness(plan))
            assertNull(dao.sessionHr(gym.id))
        }
        dao.upsert(pool.copy(modalityId = "rowing"))
        rejected()
        dao.upsert(pool)
        zone = ZoneId.of("Asia/Tokyo")
        rejected()
        zone = TEST_ZONE
        dao.upsert(swim.copy(timedTo = to - 500))
        rejected()
        dao.upsert(swim)
        dao.upsert(swim.copy(id = "same"))
        rejected()
        dao.deleteSession("same")
        dao.upsertSessionHr(initial.copy(origin = "a different provider"))
        rejected()
        dao.upsertSessionHr(initial)
        repo.importJson(repo.exportJson(), false)
        rejected()
        assertEquals(initial, row())
    }

    @Test fun anErrorOnTheSecondWriteRollsBackBoth() = runBlocking {
        val plan = preview()
        assertEquals(listOf(gym.id, swim.id), plan.items.map { it.session?.id })
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_update BEFORE UPDATE ON session_hr WHEN NEW.sessionId = 's' BEGIN SELECT RAISE(ABORT, 'full'); END"
        )
        val failure = runCatching { repo.importMiFitness(plan) }.exceptionOrNull()
        assertNotNull(failure)
        assertNull(dao.sessionHr(gym.id))
        assertEquals(initial, row())
    }

    @Test fun aReadAlreadyInFlightCannotUndoTheImport() = runBlocking {
        source.answer = { everyMinute(it) }
        source.hold()
        val inFlight = async { fill.rereadHeartRate(swim.id) }
        withTimeout(5_000) { source.reached.await() }
        try {
            assertTrue(repo.importMiFitness(preview()))
        } finally {
            source.release()
        }
        assertEquals(HrReread.DROPPED, inFlight.await())
        val saved = supplement()
        assertNotNull(saved)
        assertEquals(initial, row().copy(miFitness = null))
        assertEquals(HrReread.FILLED, fill.rereadHeartRate(swim.id))
        assertEquals(130, row().avgHr)
        assertEquals(saved, supplement())
    }

    @Test fun providerReadsKeepSupplementOnlyForTheOriginalRange() = runBlocking {
        assertTrue(repo.importMiFitness(preview()))
        val saved = supplement()
        fill.pass()
        assertEquals(saved, supplement())
        assertEquals(initial.samples, row().samples)
        source.answer = { throw IllegalStateException() }
        assertEquals(HrReread.FAILED, fill.refreshSwim(swim.id))
        assertEquals(saved, supplement())
        source.answer = { emptyList() }
        assertEquals(HrReread.WAITING, fill.rereadHeartRate(swim.id))
        assertEquals(saved, supplement())
        source.answer = { everyMinute(it) }
        assertEquals(HrReread.FILLED, fill.refreshSwim(swim.id))
        assertEquals(saved, supplement())
        dao.upsert(swim.copy(timedFrom = from - MIN))
        assertEquals(HrReread.FILLED, fill.rereadHeartRate(swim.id))
        assertNull(row().miFitness)
        assertEquals(MiMatchState.READY, preview(first).items.single().state)
        dao.upsert(swim.copy(timedFrom = null))
        fill.pass()
        assertNull(dao.sessionHr(swim.id))
    }

    @Test fun removalAndDeletionBlockStalePreviewAndPendingRead() = runBlocking {
        assertTrue(repo.importMiFitness(preview(first)))
        val preview = preview(second)
        source.hold()
        val reading = async { fill.rereadHeartRate(swim.id) }
        withTimeout(5_000) { source.reached.await() }
        try {
            assertTrue(fill.removeHeartRate(swim.id))
        } finally {
            source.release()
        }
        assertEquals(HrReread.DROPPED, reading.await())
        assertFalse(repo.importMiFitness(preview))
        assertNull(row().miFitness)
        assertEquals(HrState.OFF, row().state)
        assertEquals(MiMatchState.REMOVED, preview(first).items.single().state)
        val mixed = preview()
        assertTrue(repo.importMiFitness(mixed))
        assertEquals(HrState.OFF, row().state)
        assertNotNull(dao.sessionHr(gym.id)?.miFitness)
        dao.deleteSessionWithLogs(gym.id)
        assertNull(dao.sessionHr(gym.id))
        assertFalse(repo.importMiFitness(mixed))
    }

    @Test fun backupRestoresOnlyValidSupplementsAndMergePreservesLocalRemoval() = runBlocking {
        val legacy = repo.exportJson()
        assertFalse(legacy.contains("miFitness"))
        assertTrue(repo.importMiFitness(preview()))
        val backup = repo.exportJson()
        val saved = row()
        val duplicate = dao.backupSnapshot().copy(sessionHr = listOf(initial, saved))
        assertTrue(fill.removeHeartRate(swim.id))
        repo.importJson(backup, false)
        assertEquals(HrState.OFF, row().state)
        assertNull(row().miFitness)
        repo.importJson(backup, true)
        assertEquals(saved, row())
        assertEquals(161, dao.sessionHr(gym.id)?.miFitness?.maximum)
        repo.importJson(legacy, true)
        assertEquals(initial, row())
        assertNull(dao.sessionHr(gym.id))
        repo.importJson(Json.encodeToString(duplicate), true)
        assertEquals(saved, row())
        val data = saved.miFitness!!
        val corrupt = listOf(
            data.copy(offsetMinutes = Int.MIN_VALUE), data.copy(sport = "gym"), data.copy(average = 180, maximum = 130),
            data.copy(minutes = listOf(MiMinute(from - MIN, 146))), data.copy(minutes = listOf(MiMinute(from + 10, 146))),
            data.copy(minutes = data.minutes.reversed()), data.copy(minutes = listOf(MiMinute(from, 250))),
        )
        for (candidate in corrupt) {
            val b = duplicate.copy(sessionHr = listOf(saved.copy(miFitness = candidate)))
            repo.importJson(Json.encodeToString(b), true)
            assertEquals(initial, row())
        }
        repo.importJson(backup.replace("\"offsetMinutes\": 300", "\"offsetMinutes\": []"), true)
        assertEquals(initial, row())
        val wrongSport = duplicate.copy(exercises = listOf(pool.copy(modalityId = "cycling")))
        repo.importJson(Json.encodeToString(wrongSport), true)
        assertEquals(initial, row())
        val removed = SessionHr(swim.id, from, to, HrState.OFF, fetchedAt = 32, miFitness = data)
        dao.importBackup(duplicate.copy(sessionHr = listOf(removed)), true)
        assertEquals(removed.copy(miFitness = null), row())
    }

    @Test fun importCanRecoverAnOlderSwimWithoutAProvider() = runBlocking {
        dao.deleteSessionHr(swim.id)
        clocks.pass(50 * DAY_MS)
        assertTrue(repo.importMiFitness(preview(first)))
        assertEquals(HrState.NONE, row().state)
        assertEquals(119, supplement()!!.minutes.single().bpm)
        assertTrue(source.calls.isEmpty())
    }

    @Test fun theSameMinuteCannotBeClaimedByTwoWorkoutsAcrossFilesOrBackups() = runBlocking {
        val strength = gym.copy(startedAt = from - 5 * MIN, timedFrom = from - 5 * MIN, timedTo = to, finishedAt = to)
        dao.upsert(swim.copy(startedAt = from - DAY_MS, finishedAt = to - DAY_MS,
            timedFrom = from - DAY_MS, timedTo = to - DAY_MS, date = day.minusDays(1).iso()))
        dao.upsert(strength)
        val overlap = "gym,${day}T03:55:00Z,${day}T04:40:00Z,04:01,147,,"
        val earlier = preview(overlap)
        assertEquals(MiMatchState.READY, earlier.items.single().state)
        val gymData = earlier.items.single().workout
        dao.upsert(swim)
        assertEquals(MiMatchState.AMBIGUOUS, preview(overlap).items.single().state)
        assertFalse(repo.importMiFitness(earlier))
        dao.upsert(gym)
        assertTrue(repo.importMiFitness(preview(first)))
        dao.upsert(strength)
        assertFalse(repo.importMiFitness(earlier))
        assertEquals(MiMatchState.CONFLICT, preview(overlap).items.single().state)
        val gymRow = SessionHr(gym.id, from - 5 * MIN, to, HrState.NONE, fetchedAt = to, miFitness = gymData)
        val snapshot = dao.backupSnapshot()
        dao.importBackup(snapshot.copy(sessionHr = snapshot.sessionHr + gymRow), true)
        assertTrue(dao.sessionHrOnce().count { it.miFitness != null } <= 1)
        dao.importBackup(snapshot, true)
        dao.deleteSessionWithLogs(gym.id)
        dao.importBackup(snapshot.copy(sessions = listOf(strength), sessionHr = listOf(gymRow)), false)
        assertNotNull(row().miFitness)
        assertNull(dao.sessionHr(gym.id)?.miFitness)
    }

    @Test fun relabelledExerciseCannotShowSwimReadingsOnEitherScreen() = runBlocking {
        assertTrue(repo.importMiFitness(preview(first)))
        val bike = pool.copy(modalityId = "cycling")
        suspend fun hidden() {
            assertEquals(initial, repo.sessionHr(swim.id).first())
            assertEquals(initial, repo.allSessionHr.first().single { it.sessionId == swim.id })
            assertEquals(MiMatchState.NO_MATCH, preview(first).items.single().state)
        }
        val backup = dao.backupSnapshot()
        repo.saveExerciseEdits(pool, bike)
        hidden()
        repo.saveExerciseEdits(bike, pool)
        assertNotNull(repo.sessionHr(swim.id).first()?.miFitness)
        dao.importBackup(backup.copy(exercises = listOf(bike)), false)
        hidden()
        dao.importBackup(backup, true)
        dao.upsert(bike.copy(id = "ride"))
        assertTrue(dao.mergeExercise(pool.id, "ride"))
        hidden()
    }

    @Test fun importedSummaryKeepsAnOlderUnreadWorkoutEligibleForItsFirstPass() = runBlocking {
        clocks.pass(10 * DAY_MS)
        assertTrue(repo.importMiFitness(preview(summary)))
        source.answer = { everyMinute(it, 139) }
        fill.pass()
        val row = requireNotNull(dao.sessionHr(gym.id))
        assertEquals(HrState.FILLED, row.state)
        assertEquals(139, row.avgHr)
        assertEquals(123, row.miFitness?.average)
    }
}
