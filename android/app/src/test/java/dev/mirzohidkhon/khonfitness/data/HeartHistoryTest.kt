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
class HeartHistoryTest {
    private val day = LocalDate.of(2025, 4, 18)
    private val start = at(10, 0, day) + 750
    private val stop = at(11, 0, day) + 275
    private val gym = Session("g", day.iso(), start, stop, ItemType.PROGRAM, programName = "Pull")
    private val pool = Exercise("p", "Pool", Kind.CARDIO, modalityId = "swim")
    private val swim = Session("s", day.iso(), at(8, 0, day), at(8, 45, day), ItemType.CARDIO, exerciseId = pool.id,
        timedFrom = at(8, 0, day), timedTo = at(8, 45, day), sourceId = "source", avgHr = 99)
    private val csv = "gym,${day}T10:00:00+05:00,${day}T11:00:00+05:00,"
    private val one = "${csv}10:03,128,,"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clocks = FakeClocks(stop + 95 * DAY_MS)
    private var zone = TEST_ZONE
    private val fake = FakeHeart { everyMinute(it) }
    private lateinit var db: KhonDatabase
    private lateinit var dao: KhonDao
    private lateinit var repo: KhonRepository
    private lateinit var heart: HeartFill

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
        dao = db.dao()
        repo = KhonRepository(dao, clocks = clocks, zone = { zone })
        heart = repo.heartFill(fake, scope)
        dao.upsert(pool)
        dao.upsertSessions(listOf(gym, swim))
    }

    @After fun close() {
        fake.release()
        scope.cancel()
        db.close()
    }

    private suspend fun preview(text: String = one) =
        repo.previewMiFitness("sport,start,end,minute,bpm,average,maximum\n$text\n".byteInputStream())

    private var access = HistoryAccess.GRANTED
    private val history = object : OlderHeartSource {
        override suspend fun access() = access
        override suspend fun records(range: HrRange) = fake.records(range)
    }

    @Test fun olderAgeUsesTheRecordedEndAndThePreviewClock() = runBlocking {
        for (offset in -1L..1L) {
            clocks.wall = stop + FILL_AGE_MS + offset
            val approved = heart.previewRecovery()
            clocks.wall += DAY_MS
            assertEquals(offset > 0, approved.olderOnly().workouts.any { it.session == gym })
        }
        clocks.wall = stop + FILL_AGE_MS
        val frozen = heart.previewRecovery()
        clocks.wall += DAY_MS
        assertEquals(HeartRecoveryResult(1, 0, 0), heart.recoverOlder(frozen, history))
        assertEquals(listOf(hrWindow(swim, zone)), fake.calls)
        assertEquals(gym, dao.session(gym.id))
    }

    @Test fun theOlderCheckSavesOnlyRealReadingsAndRetainsTheOriginalSummary() = runBlocking {
        val end = requireNotNull(swim.timedTo)
        val local = swim.copy(sourceId = null, finishedAt = end + MIN)
        dao.upsert(local)
        val summary = MiWorkout("swim", local.startedAt, end, 300, average = 101, maximum = 132)
        val range = requireNotNull(hrWindow(local, zone))
        val row = hrRow(local.id, range, readHeart(emptyList(), range), clocks.wall, null)
        dao.upsertSessionHr(row.copy(miFitness = summary))
        fake.answer = { window ->
            everyMinute(window) + HeartRecord("mi", listOf(HeartPoint(window.fromMs - 1, 200), HeartPoint(window.toMs, 198)))
        }
        val plan = heart.previewRecovery().olderOnly()
        assertEquals(HeartRecoveryResult(2, 0, 0), heart.recoverOlder(plan, history))
        assertEquals(listOf(HrRange(start, stop), HrRange(local.startedAt, end)), fake.calls)
        assertEquals(45, dao.sessionHr(swim.id)?.sampleCount)
        assertEquals(130, dao.sessionHr(swim.id)?.maxHr)
        assertEquals(summary, dao.sessionHr(swim.id)?.miFitness)
        assertEquals(gym.copy(timedFrom = start, timedTo = stop), dao.session(gym.id))
        assertEquals(local, dao.session(swim.id))
        assertEquals(HeartRecoveryResult(0, 0, 2), heart.recoverOlder(plan, history))
        assertEquals(2, fake.calls.size)
        val saved = dao.sessionHrOnce().associateBy { it.sessionId }
        repo.importJson(repo.exportJson(), replace = true)
        assertEquals(saved, dao.sessionHrOnce().associateBy { it.sessionId })
    }

    @Test fun revocationOrProviderDenialNeverCommitsPartOfAnOlderCheck() = runBlocking {
        val approved = heart.previewRecovery().olderOnly()
        for (at in 0..2) {
            fake.calls.clear()
            access = if (at == 0) HistoryAccess.REQUESTABLE else HistoryAccess.GRANTED
            fake.answer = { range ->
                if (fake.calls.size == at) access = HistoryAccess.UNAVAILABLE
                everyMinute(range)
            }
            assertEquals(HeartRecoveryResult(0, 2, 0), heart.recoverOlder(approved, history))
            assertEquals(at, fake.calls.size)
            assertTrue(dao.sessionHrOnce().isEmpty())
        }
        access = HistoryAccess.GRANTED
        fake.answer = {
            if (it.fromMs == swim.startedAt) throw SecurityException("Access revoked")
            everyMinute(it)
        }
        assertEquals(HeartRecoveryResult(0, 2, 0), heart.recoverOlder(approved, history))
        assertEquals(gym, dao.session(gym.id))
        assertTrue(dao.sessionHrOnce().isEmpty())
    }

    @Test fun aStaleOrOverlappingWorkoutIsSkippedBeforeTheProviderRead() = runBlocking {
        val original = heart.previewRecovery()
        val delayed = stoppedTimer().copy(timedTo = Long.MAX_VALUE)
        dao.upsert(delayed)
        assertEquals(HeartRecoveryResult(1, 0, 1), heart.recoverOlder(original, history))
        assertEquals(listOf(hrWindow(swim, zone)), fake.calls)
        assertEquals(gym, dao.session(gym.id))
        dao.deleteSession(delayed.id)
        fake.calls.clear()
        val prior = heart.previewRecovery()
        assertTrue(repo.importMiFitness(preview()))
        val recorded = dao.sessionHr(gym.id)
        assertEquals(HeartRecoveryResult(0, 0, 1), heart.recoverOlder(prior, history))
        assertEquals(recorded, dao.sessionHr(gym.id))
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun changedAccessAfterTheReadLockWaitCannotStartHistory() = runBlocking {
        fake.hold()
        val approved = heart.previewRecovery()
        val occupied = async { heart.importSource.records(HrRange(1, 2)) }
        withTimeout(5000) { fake.reached.await() }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { heart.recoverOlder(approved, history) }
        access = HistoryAccess.REQUESTABLE
        fake.release()
        occupied.await()
        assertEquals(HeartRecoveryResult(0, 2, 0), pending.await())
        assertEquals(listOf(HrRange(1, 2)), fake.calls)
        assertTrue(dao.sessionHrOnce().isEmpty())
    }

    @Test fun aChangedPreviewCannotAuthorizeAnotherHeartRateRead() = runBlocking {
        val plan = heart.previewRecovery()
        zone = ZoneId.of("UTC")
        assertEquals(HeartRecoveryResult(0, 0, 2), heart.recoverOlder(plan, history))
        zone = TEST_ZONE
        repo.importJson(repo.exportJson(), replace = true)
        assertEquals(HeartRecoveryResult(0, 0, 2), heart.recoverOlder(plan, history))
        val fresh = heart.previewRecovery()
        dao.upsert(gym.copy(finishedAt = stop - MIN))
        dao.upsert(pool.copy(modalityId = "bike"))
        assertEquals(HeartRecoveryResult(0, 0, 2), heart.recoverOlder(fresh, history))
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun lateChangesAndCancellationProtectBothTheRecordingAndTheGymTimes() = runBlocking {
        val approved = heart.previewRecovery()
        fake.hold()
        val pending = async { heart.recoverOlder(approved, history) }
        withTimeout(5000) { fake.reached.await() }
        dao.upsert(stoppedTimer())
        assertTrue(heart.removeHeartRate(swim.id))
        fake.release()
        assertEquals(HeartRecoveryResult(0, 0, 2), pending.await())
        assertEquals(1, fake.calls.size)
        assertEquals(HrState.OFF, dao.sessionHr(swim.id)?.state)
        dao.deleteSession(stoppedTimer().id)
        fake.hold()
        val cancel = launch { heart.recoverOlder(heart.previewRecovery(), history) }
        withTimeout(5000) { fake.reached.await() }
        cancel.cancelAndJoin()
        assertEquals(gym, dao.session(gym.id))
        assertNull(dao.sessionHr(gym.id))
    }

    @Test fun anOlderReadNeverFallsBackToBandOrConfirmsEmptyTimes() = runBlocking {
        val plan = heart.previewRecovery()
        dao.recordBandHr(gym.id, start + MIN, 130)
        fake.answer = {
            if (it.fromMs == start) throw HealthReadFailed(
                listOf(HeartRecord(BAND_ORIGIN, listOf(HeartPoint(start + MIN, 130)))), IllegalStateException()
            )
            emptyList()
        }
        assertEquals(HeartRecoveryResult(0, 1, 0), heart.recoverOlder(plan, history))
        assertEquals(gym, dao.session(gym.id))
        assertTrue(dao.sessionHrOnce().isEmpty())
    }

    @Test fun olderChoiceOmitsImportedMinutesAndKeepsAverages() = runBlocking {
        assertTrue(repo.importMiFitness(preview()))
        val existing = dao.sessionHr(gym.id)
        val all = heart.previewRecovery()
        assertEquals(2, all.workouts.size)
        val older = all.olderOnly()
        assertEquals(listOf(swim), older.workouts.map { it.session })
        assertEquals(existing, dao.sessionHr(gym.id))
        assertEquals(99, dao.session(swim.id)?.avgHr)
    }

    @Test fun earlierGymImportUsesOnlyTheApprovedKhonTimes() = runBlocking {
        val plan = preview()
        assertEquals(MiMatchState.READY, plan.items.single().state)
        assertEquals(gym, plan.items.single().session)
        assertEquals(gym, dao.session(gym.id))
        assertNull(dao.sessionHr(gym.id))
        assertTrue(repo.importMiFitness(plan))
        val withRange = gym.copy(timedFrom = start, timedTo = stop)
        assertEquals(withRange, dao.session(gym.id))
        val row = requireNotNull(dao.sessionHr(gym.id))
        assertEquals(listOf(MiMinute(at(10, 3, day), 128)), miFitnessOf(withRange, hrFacts(withRange, row, zone))?.minutes)
        assertEquals(HrState.NONE, row.state)
        assertFalse(repo.importMiFitness(plan))
        assertEquals(MiMatchState.ALREADY_SAVED, preview().items.single().state)
        assertEquals(row, dao.sessionHr(gym.id))
    }

    @Test fun anImportNeverInventsOrConfirmsAnUncertainPeriod() = runBlocking {
        for (invalid in listOf("${csv},,120,156", "${csv}10:00,122,,\n${csv},,120,156",
            one.replace("10:00:00", "10:00:01"), one.replace("11:00:00", "11:00:01"))) {
            assertFalse(repo.importMiFitness(preview(invalid)))
        }
        assertEquals(gym, dao.session(gym.id))
        val approval = preview()
        val other = swim.copy(timedFrom = start + 5 * MIN, timedTo = stop, startedAt = start + 5 * MIN, finishedAt = stop)
        dao.upsert(other)
        assertFalse(repo.importMiFitness(approval))
        assertNotEquals(MiMatchState.READY, preview().items.single().state)
        dao.upsert(swim)
        dao.upsert(gym.copy(id = "twice"))
        assertEquals(MiMatchState.AMBIGUOUS, preview().items.single().state)
        assertNull(dao.sessionHr(gym.id))
    }

    @Test fun recoveryUsesOnlySavedWorkoutDurationsAndDoesNotExtendAutomaticReads() = runBlocking {
        heart.pass()
        assertTrue(fake.calls.isEmpty())
        val plan = heart.previewRecovery()
        assertEquals(listOf(gym, swim), plan.workouts.map { it.session })
        assertTrue(fake.calls.isEmpty())
        assertEquals(HeartRecoveryResult(2, 0, 0), heart.recoverHistory(plan))
        assertEquals(listOf(HrRange(start, stop), hrWindow(swim, zone)), fake.calls)
        assertEquals(HrRange(start, stop), hrWindow(requireNotNull(dao.session(gym.id)), zone))
        assertEquals(swim, dao.session(swim.id))
        assertEquals(60, dao.sessionHr(gym.id)?.sampleCount)
        assertEquals(45, dao.sessionHr(swim.id)?.sampleCount)
        assertTrue(heart.previewRecovery().workouts.isEmpty())
        val file = repo.exportJson()
        repo.importJson(file, replace = true)
        assertEquals(60, dao.sessionHr(gym.id)?.sampleCount)
        assertEquals(45, dao.sessionHr(swim.id)?.sampleCount)
        assertTrue(heart.previewRecovery().workouts.isEmpty())
    }

    @Test fun emptyInvalidAndFailedReadsNeverSaveGymTimes() = runBlocking {
        val plan = heart.previewRecovery()
        fake.answer = { range ->
            if (range.fromMs != start) throw IllegalStateException()
            listOf(HeartRecord("mi", listOf(HeartPoint(start - 1, 110), HeartPoint(stop, 111), HeartPoint(start, 0))))
        }
        assertEquals(HeartRecoveryResult(0, 1, 0), heart.recoverHistory(plan))
        fake.answer = { emptyList() }
        assertEquals(HeartRecoveryResult(0, 0, 0), heart.recoverHistory(plan))
        fake.answer = { awaitCancellation() }
        val limited = HeartFill(dao, fake, scope, { repo.generation }, clocks, { zone }, readTimeoutMs = 50)
        assertEquals(HeartRecoveryResult(0, 2, 0), limited.recoverHistory(limited.previewRecovery()))
        assertEquals(gym, dao.session(gym.id))
        assertTrue(dao.sessionHrOnce().isEmpty())
    }

    @Test fun legacyDatesAndDurationsHaveStrictLimits() {
        fun eligible(s: Session) = recoveryPlan(listOf(s), emptyList(), setOf(pool.id), zone, clocks.wall, 0).workouts.isNotEmpty()
        for (length in listOf(10 * MIN, 240 * MIN)) assertTrue(eligible(gym.copy(finishedAt = start + length)))
        for (length in listOf(0, 10 * MIN - 1, 240 * MIN + 1)) assertFalse(eligible(gym.copy(finishedAt = start + length)))
        assertFalse(eligible(gym.copy(date = day.minusDays(1).iso())))
        assertFalse(eligible(gym.copy(finishedAt = null)))
        assertFalse(eligible(gym.copy(timedFrom = start)))
        assertFalse(eligible(swim.copy(timedFrom = null, timedTo = null)))
        assertFalse(eligible(swim.copy(exerciseId = "notPool")))
        clocks.wall = stop - 1
        assertFalse(eligible(gym))
        assertFalse(eligible(swim.copy(finishedAt = stop)))
        val other = swim.copy(timedFrom = stop, timedTo = stop + 30 * MIN, startedAt = stop, finishedAt = stop + 30 * MIN)
        assertTrue(overlappingWorkouts(listOf(gym, other)).isEmpty())
        assertEquals(setOf(gym.id, other.id), overlappingWorkouts(listOf(gym, other.copy(timedFrom = stop - 1))))
    }

    @Test fun offPartialStaleAndEarlierRecordingsStayExactlyAsSaved() = runBlocking {
        val range = requireNotNull(hrWindow(swim, zone))
        val partial = hrRow(swim.id, range, readHeart(sparse(range), range), clocks.wall, null)
        val empty = hrRow(swim.id, range, readHeart(emptyList(), range), clocks.wall, null)
        val removed = empty.copy(state = HrState.OFF)
        for (row in listOf(partial, removed, empty.copy(fromMs = 1),
            empty.copy(earlier = listOf(EarlierHr("band", "0:120"))))) {
            dao.upsertSessionHr(row)
            assertFalse(heart.previewRecovery().workouts.any { it.session == swim })
            assertEquals(row, dao.sessionHr(swim.id))
        }
        dao.upsertSessionHr(removed.copy(sessionId = gym.id, fromMs = start, toMs = stop))
        assertTrue(heart.previewRecovery().workouts.isEmpty())
        assertFalse(repo.importMiFitness(preview()))
        assertEquals(gym, dao.session(gym.id))
    }

    @Test fun onlyTheWorkoutsOwnBandRowsCanSupplyRecovery() = runBlocking {
        dao.recordBandHr("some-other-session", start + MIN, 144)
        val actual = HeartPoint(start + 2 * MIN, 119)
        dao.recordBandHr(gym.id, actual.timeMs, actual.bpm)
        fake.answer = { listOf(HeartRecord(BAND_ORIGIN, listOf(HeartPoint(start + MIN, 144), actual))) }
        assertEquals(1, heart.recoverHistory(heart.previewRecovery()).saved)
        val row = requireNotNull(dao.sessionHr(gym.id))
        assertEquals(1, row.sampleCount)
        assertEquals(119, rowBuckets(row).single().bpm)
        assertNull(row.avgHr)
        assertNull(dao.sessionHr(swim.id))
    }

    @Test fun recoveryRespectsRemovalsSportChangesAndNewOverlapsWhileReading() = runBlocking {
        val plan = heart.previewRecovery()
        fake.hold()
        val pending = async { heart.recoverHistory(plan) }
        withTimeout(5_000) { fake.reached.await() }
        val ride = swim.copy(id = "ride", exerciseId = "bike", startedAt = start, finishedAt = stop,
            timedFrom = start, timedTo = stop)
        dao.upsert(ride)
        assertTrue(heart.removeHeartRate(ride.id))
        dao.upsert(pool.copy(modalityId = "bike"))
        fake.release()
        assertEquals(HeartRecoveryResult(0, 0, 2), pending.await())
        assertEquals(gym, dao.session(gym.id))
        assertEquals(HrState.OFF, dao.sessionHr(ride.id)?.state)
        assertNull(dao.sessionHr(swim.id))
        assertNull(dao.sessionHr(gym.id))
    }

    @Test fun identicalRestoreAndCancellationInvalidateTheWholeRun() = runBlocking {
        val plan = heart.previewRecovery()
        fake.hold()
        val pending = async { heart.recoverHistory(plan) }
        withTimeout(5_000) { fake.reached.await() }
        repo.importJson(repo.exportJson(), replace = true)
        fake.release()
        assertEquals(0, pending.await().saved)
        assertEquals(1, fake.calls.size)
        fake.hold()
        val cancel = launch { heart.recoverHistory(heart.previewRecovery()) }
        withTimeout(5_000) { fake.reached.await() }
        cancel.cancelAndJoin()
        assertTrue(dao.sessionHrOnce().isEmpty())
        assertEquals(gym, dao.session(gym.id))
    }

    @Test fun aDifferentZoneAndChangedClockCannotAuthorizeOldTimes() = runBlocking {
        val plan = heart.previewRecovery()
        val file = preview()
        zone = ZoneId.of("UTC")
        assertEquals(0, heart.recoverHistory(plan).saved)
        assertFalse(repo.importMiFitness(file))
        zone = TEST_ZONE
        clocks.wall = swim.startedAt
        assertEquals(0, heart.recoverHistory(plan).saved)
        assertFalse(repo.importMiFitness(file))
        assertTrue(dao.sessionHrOnce().isEmpty())
        assertEquals(gym, dao.session(gym.id))
    }

    @Test fun recheckKeepsNewerDataAndTheApprovedSourceMinutes() = runBlocking {
        val original = heart.previewRecovery()
        val file = preview()
        assertTrue(repo.importMiFitness(file))
        assertEquals(HeartRecoveryResult(1, 0, 1), heart.recoverHistory(original))
        val imported = requireNotNull(dao.sessionHr(gym.id))
        assertEquals(0, imported.sampleCount)
        assertNotNull(imported.miFitness)
        val next = heart.previewRecovery()
        assertEquals(gym.id, next.workouts.single().session.id)
        assertEquals(HeartRecoveryResult(1, 0, 0), heart.recoverHistory(next))
        assertEquals(imported.miFitness, dao.sessionHr(gym.id)?.miFitness)
        assertEquals(60, dao.sessionHr(gym.id)?.sampleCount)
        assertTrue(heart.removeHeartRate(gym.id))
        assertEquals(0, heart.recoverHistory(next).saved)
        assertEquals(HrState.OFF, dao.sessionHr(gym.id)?.state)
    }

    @Test fun midnightUsesTheSavedGymDateAndChecksClaimsAgain() = runBlocking {
        val late = gym.copy(startedAt = at(23, 40, day), finishedAt = at(0, 20, day.plusDays(1)))
        dao.upsert(late)
        val point = at(0, 1, day.plusDays(1))
        val file = preview("gym,${day}T23:40:00+05:00,${day.plusDays(1)}T00:20:00+05:00,00:01,111,,")
        assertEquals(MiMatchState.READY, file.items.single().state)
        val data = file.items.single().workout
        assertEquals(listOf(MiMinute(point, 111)), data.minutes)
        dao.upsertSessionHr(SessionHr("prior", data.fromMs, data.toMs, HrState.NONE,
            fetchedAt = clocks.wall, miFitness = data))
        assertFalse(repo.importMiFitness(file))
        assertEquals(late, dao.session(gym.id))
        assertNull(dao.sessionHr(gym.id))
    }

    @Test fun aSwimNeverGetsReadingsFromTheMinuteAfterItsFinish() = runBlocking {
        val end = requireNotNull(swim.timedTo)
        dao.upsert(swim.copy(sourceId = null, finishedAt = end + MIN))
        fake.answer = { listOf(HeartRecord("mi", listOf(HeartPoint(end, 136), HeartPoint(end + 1, 134)))) }
        assertEquals(0, heart.recoverHistory(heart.previewRecovery()).saved)
        assertTrue(dao.sessionHrOnce().isEmpty())
    }

    private fun stoppedTimer() = swim.copy(id = "pending", startedAt = start + MIN, finishedAt = null,
        timedFrom = start + MIN, timedTo = start + 6 * MIN, sourceId = null)

    @Test fun timersPastOneDayProtectTheWholeSpanWithoutBlockingUnrelatedReads() = runBlocking {
        val original = heart.previewRecovery()
        val file = preview()
        dao.upsert(stoppedTimer().copy(timedTo = start + MIN + DAY_MS + 1))
        assertEquals(listOf(swim), heart.previewRecovery().workouts.map { it.session })
        assertEquals(MiMatchState.AMBIGUOUS, preview().items.single().state)
        assertFalse(repo.importMiFitness(file))
        assertEquals(HeartRecoveryResult(1, 0, 1), heart.recoverHistory(original))
        assertEquals(gym, dao.session(gym.id))
        assertNull(dao.sessionHr(gym.id))
        assertEquals(45, dao.sessionHr(swim.id)?.sampleCount)
        assertTrue(fake.calls.all { it.lengthMs <= MAX_READ_MS })
    }

    @Test fun anyPositiveSpanBlocksAllIntersectionsButNeverTouchingEndpoints() {
        val timer = stoppedTimer()
        val other = gym.copy(id = "second", startedAt = stop, finishedAt = stop + 20 * MIN)
        for (end in listOf(start + MIN + DAY_MS, start + MIN + DAY_MS + 1, Long.MAX_VALUE)) {
            val timed = timer.copy(timedTo = end)
            val saved = timer.copy(timedFrom = null, timedTo = null, finishedAt = end)
            for (entry in listOf(timed, saved, timed.copy(finishedAt = end))) {
                val all = listOf(gym, entry, other, swim)
                assertEquals(setOf(gym.id, entry.id, other.id), overlappingWorkouts(all))
                assertEquals(overlappingWorkouts(all), overlappingWorkouts(all.reversed()))
            }
        }
        val adjacent = timer.copy(timedFrom = other.finishedAt, timedTo = Long.MAX_VALUE)
        assertTrue(overlappingWorkouts(listOf(gym, other, adjacent)).isEmpty())
        assertTrue(overlappingWorkouts(listOf(gym, timer.copy(timedTo = timer.timedFrom))).isEmpty())
        assertTrue(overlappingWorkouts(listOf(gym, timer.copy(timedTo = start))).isEmpty())
    }

    @Test fun fileRecoverySkipsOnlyOverlappingWorkoutsEvenForConfirmedTimes() = runBlocking {
        dao.upsert(gym.copy(timedFrom = start, timedTo = stop))
        val records = "$one\nswim,${day}T08:00:00+05:00,${day}T08:45:00+05:00,08:02,119,,"
        val approved = preview(records)
        dao.upsert(stoppedTimer().copy(timedTo = start + 2 * DAY_MS))
        assertFalse(repo.importMiFitness(approved))
        val fresh = preview(records)
        assertEquals(MiMatchState.AMBIGUOUS, fresh.items.single { it.session?.id == gym.id }.state)
        assertEquals(MiMatchState.READY, fresh.items.single { it.session == swim }.state)
        assertTrue(repo.importMiFitness(fresh))
        assertNull(dao.sessionHr(gym.id))
        assertEquals(1, dao.sessionHr(swim.id)?.miFitness?.minutes?.size)
    }

    @Test fun overlapCheckAgreesWithPairwiseComparisonsForMixedWorkouts() {
        val random = kotlin.random.Random(47)
        repeat(150) {
            val sessions = List(30) { n ->
                val from = start + random.nextLong(48) * 60 * MIN
                val to = from + listOf(1L, MIN, 60 * MIN, DAY_MS, DAY_MS + 1, 2 * DAY_MS).random(random)
                if (n % 3 == 0) gym.copy(id = "g$n", startedAt = from, finishedAt = to)
                else swim.copy(id = "s$n", startedAt = from, finishedAt = to.takeIf { n % 3 == 1 },
                    timedFrom = from, timedTo = to)
            }
            fun end(s: Session) = s.timedTo ?: requireNotNull(s.finishedAt)
            val expected = sessions.filter { a ->
                sessions.any { b -> a.id != b.id && a.startedAt < end(b) && b.startedAt < end(a) }
            }.map { it.id }.toSet()
            assertEquals(expected, overlappingWorkouts(sessions))
        }
    }

    @Test fun aStoppedTimerBlocksAnOverlappingWorkoutBeforeSave() = runBlocking {
        dao.upsert(stoppedTimer())
        assertEquals(listOf(swim), heart.previewRecovery().workouts.map { it.session })
        assertEquals(MiMatchState.AMBIGUOUS, preview().items.single().state)
    }

    @Test fun aTimerThatStopsAfterApprovalBlocksBothWrites() = runBlocking {
        val file = preview()
        val plan = heart.previewRecovery()
        dao.upsert(stoppedTimer())
        assertFalse(repo.importMiFitness(file))
        assertEquals(HeartRecoveryResult(1, 0, 1), heart.recoverHistory(plan))
        assertNull(dao.sessionHr(gym.id))
        assertEquals(gym, dao.session(gym.id))
    }

    @Test fun theProviderTailDoesNotOverlapTheNextWorkout() = runBlocking {
        val adjacent = swim.copy(timedTo = start, finishedAt = start + MIN, sourceId = null)
        dao.upsert(adjacent)
        assertEquals(listOf(gym, adjacent), heart.previewRecovery().workouts.map { it.session })
        assertEquals(MiMatchState.READY, preview().items.single().state)
        dao.upsert(adjacent.copy(timedTo = start + 1))
        assertTrue(heart.previewRecovery().workouts.isEmpty())
        assertEquals(MiMatchState.AMBIGUOUS, preview().items.single().state)
    }

    @Test fun failedProviderReadsRequireUsableBandDataForThisSession() = runBlocking {
        val own = HeartPoint(start + MIN, 140)
        dao.recordBandHr(gym.id, own.timeMs, own.bpm)
        dao.recordBandHr("other", swim.startedAt, 125)
        fake.answer = { range ->
            val sample = if (range.fromMs == start) own else HeartPoint(swim.startedAt, 125)
            throw HealthReadFailed(listOf(HeartRecord(BAND_ORIGIN, listOf(sample))), SecurityException())
        }
        assertEquals(HeartRecoveryResult(1, 1, 0), heart.recoverHistory(heart.previewRecovery()))
        assertEquals(1, dao.sessionHr(gym.id)?.sampleCount)
        assertNull(dao.sessionHr(swim.id))
    }

    @Test fun emptyAndFailedReadsRecheckTheApprovedSessionsOnlyOnce() = runBlocking {
        val plan = heart.previewRecovery()
        fake.answer = { range ->
            if (range.fromMs == start) throw SecurityException()
            emptyList()
        }
        dao.upsert(swim.copy(finishedAt = swim.finishedAt!! + MIN))
        assertEquals(HeartRecoveryResult(0, 1, 1), heart.recoverHistory(plan))
        dao.upsert(gym.copy(finishedAt = stop + MIN))
        assertEquals(HeartRecoveryResult(0, 0, 2), heart.recoverHistory(plan))
        assertTrue(dao.sessionHrOnce().isEmpty())
    }

    @Test fun providerAndFileImportsRollBackNewTimesOnDatabaseFailure() = runBlocking {
        val both = preview("$one\nswim,${day}T08:00:00+05:00,${day}T08:45:00+05:00,08:02,119,,")
        assertTrue(both.items.all { it.state == MiMatchState.READY })
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_insert BEFORE INSERT ON session_hr WHEN NEW.sessionId = 's' BEGIN SELECT RAISE(ABORT, 'full'); END"
        )
        assertTrue(runCatching { repo.importMiFitness(both) }.isFailure)
        assertTrue(dao.sessionHrOnce().isEmpty())
        assertEquals(gym, dao.session(gym.id))
        assertTrue(runCatching { heart.recoverHistory(heart.previewRecovery()) }.isFailure)
        assertTrue(dao.sessionHrOnce().isEmpty())
        assertEquals(gym, dao.session(gym.id))
    }
}
