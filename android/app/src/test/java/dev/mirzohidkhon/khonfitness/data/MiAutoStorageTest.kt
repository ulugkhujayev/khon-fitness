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
class MiAutoStorageTest {
    private val day = LocalDate.of(2025, 4, 18)
    private val start = at(10, 0, day)
    private val stop = start + 39 * MIN
    private val swim = Session("water", day.iso(), start + 520, stop + 900, ItemType.CARDIO, exerciseId = "pool",
        timedFrom = start + 520, timedTo = stop + 900, sourceId = "hc", avgHr = 127)
    private val gym = Session("gym", day.iso(), stop + 9 * MIN, stop + 74 * MIN, ItemType.PROGRAM,
        timedFrom = stop + 9 * MIN, timedTo = stop + 74 * MIN)
    private val clock = FakeClocks(stop + 90 * MIN)
    private var zone: ZoneId = TEST_ZONE
    private val source = FakeHeart()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: KhonDatabase
    private lateinit var dao: KhonDao
    private lateinit var repo: KhonRepository
    private lateinit var fill: HeartFill
    private val offsets = WorkoutOffsets(ApplicationProvider.getApplicationContext<Application>()
        .getSharedPreferences("workout_offsets", 0))

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
        dao = db.dao()
        repo = KhonRepository(dao, clocks = clock, zone = { zone }, workoutOffsets = offsets)
        fill = repo.heartFill(source, scope)
        dao.upsert(Exercise("pool", "Pool", Kind.CARDIO, modalityId = "swim"))
        dao.upsertSessions(listOf(swim, gym))
        for (session in listOf(swim, gym)) offsets.remember(session, java.time.ZoneOffset.ofHours(5))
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

    private suspend fun scan(s: Session = swim) = repo.pendingMiSync().scans.single { it.session.id == s.id }

    @Test fun fullMinutesOnlyAndOneAutomaticSaveEvenAfterBackupAndProviderReread() = runBlocking {
        val target = scan()
        assertEquals((601..638).toList(), target.minutes)
        for (bad in listOf(mapOf(600 to 101), mapOf(639 to 111), mapOf(603 to 29), mapOf(604 to 231))) {
            assertEquals(0, repo.saveMiScan(target, bad) { true })
        }
        val points = mapOf(601 to 111, 613 to 112, 620 to 111)
        assertEquals(3, repo.saveMiScan(target, points) { true })
        val saved = requireNotNull(dao.sessionHr(swim.id))
        assertEquals(listOf(MiMinute(start + MIN, 111), MiMinute(start + 13 * MIN, 112), MiMinute(start + 20 * MIN, 111)),
            saved.miFitness!!.minutes)
        assertNull(saved.avgHr)
        assertEquals(swim, dao.session(swim.id))
        assertEquals(0, repo.saveMiScan(target, points) { true })
        assertEquals(0, repo.saveMiScan(scan(), mapOf(601 to 199)) { true })
        val backup = repo.exportJson()
        assertFalse(backup.contains("automatic_sync"))
        repo.importJson(backup, true)
        assertEquals(saved, dao.sessionHr(swim.id))
        source.answer = { everyMinute(it) }
        assertEquals(HrReread.FILLED, fill.rereadHeartRate(swim.id))
        assertEquals(saved.miFitness, dao.sessionHr(swim.id)?.miFitness)
        assertFalse(repo.pendingMiSync().scans.any { it.session == swim })
    }

    @Test fun gymSummaryRetainsItsOwnBoundsAndManualData() = runBlocking {
        val csv = "sport,start,end,minute,bpm,average,maximum\n" +
            "gym,${day}T10:48:00+05:00,${day}T11:55:00+05:00,,,121,153\n"
        assertTrue(repo.importMiFitness(repo.previewMiFitness(csv.byteInputStream())))
        val before = requireNotNull(dao.sessionHr(gym.id)?.miFitness)
        val target = scan(gym)
        assertEquals(712, target.minutes.last())
        assertEquals(1, repo.saveMiScan(target, mapOf(657 to 114)) { true })
        assertEquals(before.copy(minutes = listOf(MiMinute(at(10, 57, day), 114))), dao.sessionHr(gym.id)?.miFitness)
        assertEquals(gym, dao.session(gym.id))
    }

    @Test fun otherSportPartialOverlapAndExtraCardioMinuteNeverCount() = runBlocking {
        val local = swim.copy(sourceId = null, timedTo = stop - MIN, finishedAt = stop)
        dao.upsert(local)
        dao.upsert(swim.copy(id = "other", exerciseId = "bike", timedFrom = start + 5 * MIN - 1,
            timedTo = start + 9 * MIN + 1))
        val target = scan()
        assertEquals((601..637).toList() - (604..609).toSet(), target.minutes)
        assertEquals(0, repo.saveMiScan(target, mapOf(607 to 118)) { true })
        assertEquals(0, repo.saveMiScan(target, mapOf(638 to 118)) { true })
        dao.upsert(gym.copy(timedFrom = start, timedTo = stop))
        assertEquals(listOf(638), scan(gym).minutes)
        dao.upsert(gym.copy(timedFrom = start, timedTo = stop - MIN))
        assertTrue(repo.pendingMiSync().scans.isEmpty())
    }

    @Test fun recheckConsentZoneGenerationOverlapAndCurrentSportInsideCommit() = runBlocking {
        val target = scan()
        val input = mapOf(610 to 117)
        var calls = 0
        assertEquals(0, repo.saveMiScan(target, input) { ++calls == 1 })
        zone = ZoneId.of("Asia/Samarkand")
        assertEquals(0, repo.saveMiScan(target, input) { true })
        zone = TEST_ZONE
        dao.upsert(Exercise("pool", "Bike", Kind.CARDIO, modalityId = "bike"))
        assertEquals(0, repo.saveMiScan(target, input) { true })
        dao.upsert(Exercise("pool", "Pool", Kind.CARDIO, modalityId = "swim"))
        dao.upsert(gym.copy(timedFrom = start, timedTo = stop))
        assertEquals(0, repo.saveMiScan(target, input) { true })
        dao.upsert(gym)
        repo.importJson(repo.exportJson(), false)
        assertEquals(0, repo.saveMiScan(target, input) { true })
        val replaced = scan()
        repo.importJson(repo.exportJson(), true)
        assertEquals(0, repo.saveMiScan(replaced, input) { true })
        val removed = scan()
        assertTrue(fill.removeHeartRate(swim.id))
        assertEquals(0, repo.saveMiScan(removed, input) { true })
        assertEquals(HrState.OFF, dao.sessionHr(swim.id)?.state)
        val deleted = scan(gym)
        dao.deleteSession(gym.id)
        assertEquals(0, repo.saveMiScan(deleted, mapOf(660 to 121)) { true })
        assertNull(dao.sessionHr(gym.id))
    }

    @Test fun providerReadsNoneAfterSevenDaysButSkipsRemovedAndOverThirtyDays() = runBlocking {
        clock.wall = requireNotNull(swim.timedTo) + 8 * DAY_MS
        fill.pass()
        assertEquals(HrState.NONE, dao.sessionHr(swim.id)?.state)
        assertTrue(fill.removeHeartRate(gym.id))
        clock.wall = swim.timedTo + FILL_AGE_MS
        assertEquals(listOf(swim.id), repo.pendingMiSync().providerIds)
        source.answer = { everyMinute(it) }
        assertEquals(HrReread.DROPPED, fill.refreshMissing(gym.id) { true })
        assertEquals(HrReread.DROPPED, fill.refreshMissing(swim.id) { false })
        assertEquals(HrReread.FILLED, fill.refreshMissing(swim.id) { true })
        dao.deleteSessionHr(swim.id)
        clock.wall++
        assertTrue(repo.pendingMiSync().providerIds.isEmpty())
        assertTrue(repo.pendingMiSync().scans.isEmpty())
        assertEquals(HrReread.DROPPED, fill.refreshMissing(swim.id) { true })
    }

    @Test fun automaticReadRechecksTheSessionAndSwimExerciseBeforeWriting() = runBlocking {
        val pool = requireNotNull(dao.exercise("pool"))
        source.answer = { everyMinute(it) }
        suspend fun heldRead(change: suspend () -> Unit) = coroutineScope {
            source.hold()
            val pending = async { fill.refreshMissing(swim.id) { true } }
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

    @Test fun disableDuringReadOrRemoveBeforeSavePreventsProviderCommit() = runBlocking {
        var enabled = true
        source.answer = { everyMinute(it) }
        source.hold()
        val pending = async { fill.refreshMissing(swim.id) { enabled } }
        withTimeout(5_000) { source.reached.await() }
        enabled = false
        source.release()
        assertEquals(HrReread.DROPPED, pending.await())
        assertNull(dao.sessionHr(swim.id))
        source.hold()
        val next = async { fill.refreshMissing(swim.id) { true } }
        withTimeout(5_000) { source.reached.await() }
        assertTrue(fill.removeHeartRate(swim.id))
        source.release()
        assertEquals(HrReread.DROPPED, next.await())
        assertEquals(HrState.OFF, dao.sessionHr(swim.id)?.state)
    }

    @Test fun skipActiveSessionsAndHandleNewYearButRejectClockChanges() = runBlocking {
        dao.upsert(gym.copy(finishedAt = null))
        assertTrue(repo.pendingMiSync().scans.isEmpty())
        assertTrue(repo.pendingMiSync().providerIds.isEmpty())
        dao.deleteSession(gym.id)
        suspend fun place(date: LocalDate, h: Int, m: Int) {
            val from = date.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
            clock.wall = from + 90 * MIN
            val workout = swim.copy(date = date.iso(), startedAt = from, finishedAt = clock.wall,
                timedFrom = from, timedTo = from + 40 * MIN)
            offsets.remember(workout, zone.rules.getOffset(java.time.Instant.ofEpochMilli(from)))
            dao.upsert(workout)
        }
        place(LocalDate.of(2025, 12, 31), 23, 40)
        val both = repo.pendingMiSync().scans
        assertEquals(listOf(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 1)), both.map { it.day })
        assertEquals((1420..1439).toList(), both.first().minutes)
        assertEquals((0..19).toList(), both.last().minutes)
        zone = ZoneId.of("America/New_York")
        for (date in listOf(LocalDate.of(2025, 3, 9), LocalDate.of(2025, 11, 2))) {
            place(date, 1, 45)
            assertTrue(repo.pendingMiSync().scans.isEmpty())
        }
    }

    @Test fun aShortRecordedWorkoutStillOwnsItsTime() = runBlocking {
        dao.upsert(swim.copy(id = "brief", timedFrom = start + 11 * MIN, timedTo = start + 12 * MIN, exerciseId = "bike"))
        assertFalse(611 in scan().minutes)
    }

    @Test fun theFirstScanCannotMoveAnEarlierWorkoutFromUtcPlusFiveToPlusSix() = runBlocking {
        zone = ZoneId.of("Asia/Bishkek")
        val pending = repo.pendingMiSync()
        assertEquals(setOf(swim.id, gym.id), pending.providerIds.toSet())
        assertTrue(pending.scans.isEmpty())
        assertTrue(dao.sessionHrOnce().isEmpty())
    }

    @Test fun aKnownStartOffsetSurvivesRestartButCannotTransferToAnotherWorkoutOrBeAssumed() = runBlocking {
        val target = scan()
        val restarted = WorkoutOffsets(ApplicationProvider.getApplicationContext<Application>()
            .getSharedPreferences("workout_offsets", 0))
        assertEquals(300, restarted.minutes(swim))
        assertNull(restarted.minutes(swim.copy(startedAt = start + MIN)))
        restarted.remove(swim.id)
        assertTrue(repo.pendingMiSync().missingOffsets.contains(swim))
        assertEquals(0, repo.saveMiScan(target, mapOf(610 to 118)) { true })
        repo.saveWorkoutOffset(swim, java.time.ZoneOffset.ofHours(5)) { false }
        assertNull(restarted.minutes(swim))
        repo.saveWorkoutOffset(swim, java.time.ZoneOffset.ofHours(5)) { true }
        assertEquals(target, scan())
        repo.deleteSession(swim.id)
        assertNull(restarted.minutes(swim))
    }

    @Test fun bothKindsOfNewWorkoutKeepTheirStartOffsetAfterThePhoneClockChanges() = runBlocking {
        dao.upsertPrograms(listOf(Program("p", "Lifts")))
        val program = requireNotNull(repo.startProgramSession("p", day))
        assertEquals(300, offsets.minutes(program))
        val local = repo.startCardioSession(Exercise("pool", "Pool", Kind.CARDIO, modalityId = "swim"), day)
        zone = ZoneId.of("Asia/Bishkek")
        assertEquals(300, offsets.minutes(local))
        assertEquals(300, offsets.minutes(program))
        repo.resetToSeed()
        assertNull(offsets.minutes(program))
        assertNull(offsets.minutes(local))
    }

    @Test fun verifiedSupplementsCanAnchorALegacyWorkoutButAConflictingStartOffsetCannot() = runBlocking {
        val target = scan()
        assertEquals(1, repo.saveMiScan(target, mapOf(610 to 114)) { true })
        offsets.clear()
        assertEquals(300, scan().source.offsetMinutes)
        offsets.remember(swim, java.time.ZoneOffset.ofHours(6))
        assertTrue(repo.pendingMiSync().scans.isEmpty())
    }

    @Test fun aCompleteAutomaticReadKeepsEveryEarlierBucketSeparateFromNewStatistics() = runBlocking {
        for (s in listOf(swim, gym)) {
            val range = requireNotNull(hrWindow(s, zone))
            val partial = hrRow(s.id, range, readHeart(sparse(range, 127), range), clock.wall - FOREGROUND_GAP_MS, null)
            dao.upsertSessionHr(partial)
            source.answer = { everyMinute(it, 138) }
            assertEquals(HrReread.FILLED, fill.refreshMissing(s.id) { true })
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
        assertEquals(1, repo.saveMiScan(scan(), mapOf(610 to 114)) { true })
        val supplement = requireNotNull(dao.sessionHr(swim.id)?.miFitness)
        clock.pass(FOREGROUND_GAP_MS)
        source.answer = { everyMinute(it, 138, "watch") }
        assertEquals(HrReread.FILLED, fill.refreshMissing(swim.id) { true })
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
