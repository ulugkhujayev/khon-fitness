package dev.mirzohidkhon.khonfitness.sync

import android.app.Application
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.data.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MiSyncScheduleTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences("schedule-test", Context.MODE_PRIVATE)
    private val schedule = MiScanSchedule(prefs)
    private val day = LocalDate.of(2025, 5, 21)
    private val from = at(14, 0, day)
    private val end = from + 38 * MIN
    private val gym = Session("private-workout", day.iso(), from, end, ItemType.PROGRAM, timedFrom = from, timedTo = end)
    private val scan = miSyncWork(listOf(gym), emptySet(), emptyList(), TEST_ZONE, end, 0) { 300 }.scans.single()
    private val partial = scan.copy(source = scan.source.copy(minutes = listOf(MiMinute(from + MIN, 114))),
        minutes = scan.minutes.drop(2))

    @Test fun aPartialOlderSessionGetsACheckAndAFailedStartDoesNotBlockItForADay() {
        val now = end + 3 * DAY_MS
        assertEquals(listOf(partial), schedule.due(listOf(partial), now))
        schedule.attempted(partial, now)
        val restart = MiScanSchedule(prefs)
        assertTrue(restart.due(listOf(partial), now + MIN).isEmpty())
        assertEquals(listOf(partial), restart.due(listOf(partial), now + 10 * MIN))
        assertFalse(prefs.all.toString().contains(gym.id))
        restart.due(emptyList(), now)
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun dailyVisitsRotateRetriesAndCheckUntriedWorkoutsFirstAcrossRestarts() {
        val workouts = (1..4).map { scan.copy(session = gym.copy(id = "workout-$it")) }
        var now = end + 3 * DAY_MS
        repeat(5) { visit ->
            val restart = MiScanSchedule(prefs)
            val queue = restart.due(workouts, now).take(3)
            assertEquals(workouts[(visit * 3) % 4], queue.first())
            queue.forEachIndexed { i, target -> restart.attempted(target, now + i, MiSyncStatus.NO_READINGS) }
            now += 25 * 60 * MIN
        }
        assertEquals(partial, schedule.due(workouts + partial, now).first())
    }

    @Test fun backgroundChecksNeedBothPermissionsAndPlatformSupport() {
        val flags = listOf(false, true)
        val scheduler = app.getSystemService(JobScheduler::class.java)
        for (supported in flags) for (hr in flags) for (background in flags) {
            val access = MiSyncAccess(MiFitness.ABSENT, supported, hr, background)
            val enabled = supported && hr && background
            assertEquals(enabled, access.canSchedule)
            repeat(2) { assertEquals(enabled, MiSyncJob.schedule(app, access.canSchedule)) }
            val jobs = scheduler.allPendingJobs.filter { it.id == MiSyncJob.ID }
            assertEquals(if (enabled) 1 else 0, jobs.size)
            jobs.forEach {
                assertTrue(it.isPersisted)
                assertTrue(it.isPeriodic)
                assertEquals(30 * MIN, it.intervalMillis)
            }
        }
        MiSyncJob.schedule(app, false)
        assertNull(scheduler.getPendingJob(MiSyncJob.ID))
    }

    @Test fun retryNewReadingsButCompleteAnOlderScanAndPrioritizeEmptyWorkouts() {
        val later = partial.copy(session = gym.copy(id = "unrelated"))
        assertEquals(listOf(scan, later), schedule.due(listOf(later, scan), end + DAY_MS))
        schedule.attempted(scan, end, MiSyncStatus.NO_READINGS)
        assertTrue(schedule.due(listOf(scan), end + 29 * MIN).isEmpty())
        assertEquals(listOf(scan), schedule.due(listOf(scan), end + 30 * MIN))
        schedule.attempted(scan, end + 30 * MIN, MiSyncStatus.SAVED)
        assertTrue(schedule.due(listOf(partial), end + 35 * MIN).isEmpty())
        assertEquals(listOf(partial), schedule.due(listOf(partial), end + DAY_MS))
        schedule.attempted(partial, end + DAY_MS, MiSyncStatus.NO_READINGS)
        assertTrue(schedule.due(listOf(partial), end + 7 * DAY_MS).isEmpty())
        assertEquals(listOf(scan), schedule.due(listOf(scan), end + 7 * DAY_MS))
    }
}
