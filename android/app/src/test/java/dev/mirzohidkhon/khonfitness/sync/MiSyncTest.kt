package dev.mirzohidkhon.khonfitness.sync

import android.app.job.JobScheduler
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.data.*
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = KhonApp::class)
class MiSyncTest {
    private val app = ApplicationProvider.getApplicationContext<KhonApp>()
    private val dao get() = app.db.dao()
    private val from = java.time.LocalDate.now().minusDays(1).atTime(11, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val gym = Session("sync-gym", localDate(from, ZoneId.systemDefault()), from, from + 41 * MIN, ItemType.PROGRAM,
        timedFrom = from, timedTo = from + 41 * MIN)
    private val source = FakeHeart()
    private val heart = app.repo.heartFill(source, app.scope)
    private var grant = MiSyncAccess(MiFitness.HOLDS_BAND, true, true, true)
    private val sync = MiSync(app, { grant }, heart::refreshMissing)
    private var canLaunch = true
    private var inMi = false
    private var knownScreen = true
    private var opens = 0
    private var scans = 0
    private var stops = 0
    private var beforeSave: suspend () -> Unit = {}
    private val host = object : MiSyncHost {
        override fun canLaunch() = canLaunch
        override fun launchMiFitness(): Boolean {
            opens++
            inMi = true
            return true
        }
        override fun returnToKhon() { inMi = false }
    }
    private val reader = object : MiChartReader {
        override fun onMiScreen() = inMi
        override fun readyForScan() = knownScreen && inMi
        override fun stop() { stops++ }
        override suspend fun read(
            scan: MiScan, open: (() -> Boolean)?, allowed: () -> Boolean, save: suspend (Map<Int, Int>) -> Int,
        ): MiResult {
            assertTrue(allowed())
            if (open != null) assertTrue(open())
            assertTrue(inMi)
            scans++
            beforeSave()
            val count = save(mapOf(scan.minutes.first() to 123))
            return MiResult(if (count > 0) MiSyncStatus.SAVED else MiSyncStatus.INTERRUPTED, count)
        }
    }

    @Before fun setup() = runBlocking {
        dao.upsert(gym)
        sync.resumed(host)
        sync.connect(reader)
    }

    @After fun clean() {
        source.release()
        sync.setEnabled(false)
        app.scope.cancel()
    }

    @Test fun defaultOffAndOptOutKeepBothReadersIdleAndCancelTheJob() = runBlocking {
        sync.visible()
        sync.background()
        assertTrue(source.calls.isEmpty())
        assertEquals(0, scans)
        sync.setEnabled(true)
        sync.visible()
        assertEquals(1, source.calls.size)
        assertEquals(1, opens)
        assertEquals(1, dao.sessionHr(gym.id)?.miFitness?.minutes?.size)
        assertFalse(inMi)
        assertTrue(sync.state.value.scheduled)
        sync.setEnabled(false)
        sync.background()
        sync.visible()
        assertEquals(1, source.calls.size)
        assertEquals(1, scans)
        assertEquals(1, stops)
        assertFalse(MiSync(app).state.value.enabled)
        assertNull(app.getSystemService(JobScheduler::class.java).getPendingJob(MiSyncJob.ID))
        assertEquals(1, dao.sessionHr(gym.id)?.miFitness?.minutes?.size)
    }

    @Test fun backgroundNeverTouchesTheChartAndRetriesWhenSystemGrantsReturn() = runBlocking {
        grant = grant.copy(background = false)
        sync.setEnabled(true)
        sync.paused(host)
        sync.background()
        assertTrue(source.calls.isEmpty())
        grant = grant.copy(background = true)
        source.answer = { everyMinute(it) }
        sync.background()
        assertEquals(HrState.FILLED, dao.sessionHr(gym.id)?.state)
        sync.resumed(host)
        sync.visible()
        assertEquals(1, source.calls.size)
        assertEquals(0, scans)
        assertEquals(0, opens)
    }

    @Test fun noHealthAccessStillAllowsTheVisibleChartAndARepeatedVisitCannotStartALoop() = runBlocking {
        val other = gym.copy(id = "later", timedFrom = from + 55 * MIN, timedTo = from + 96 * MIN, finishedAt = from + 96 * MIN)
        dao.upsert(other)
        grant = grant.copy(heart = false, background = false)
        sync.setEnabled(true)
        canLaunch = false
        sync.visible()
        assertEquals(0, scans)
        canLaunch = true
        sync.visible()
        assertEquals(2, scans)
        assertEquals(2, sync.state.value.saved)
        assertEquals(1, dao.sessionHr(gym.id)?.miFitness?.minutes?.size)
        assertEquals(1, dao.sessionHr(other.id)?.miFitness?.minutes?.size)
        assertEquals(MiSyncStatus.SAVED, sync.state.value.status)
        sync.paused(host)
        sync.resumed(host)
        sync.visible()
        assertEquals(1, opens)
        assertTrue(source.calls.isEmpty())
    }

    @Test fun reEnableCannotCommitOrReportAnEarlierCapture() = runBlocking {
        sync.setEnabled(true)
        beforeSave = {
            sync.setEnabled(false)
            sync.setEnabled(true)
            sync.connect(reader)
        }
        sync.visible()
        assertEquals(1, scans)
        assertNull(dao.sessionHr(gym.id)?.miFitness)
        assertEquals(MiSyncStatus.IDLE, sync.state.value.status)
        assertEquals(0, sync.state.value.saved)
    }

    @Test fun workoutInProgressAndAppSwitchPreventAnyVisibleWork() = runBlocking {
        sync.setEnabled(true)
        dao.upsert(gym.copy(id = "incomplete", finishedAt = null))
        sync.visible()
        assertTrue(source.calls.isEmpty())
        assertEquals(0, scans)
        dao.deleteSession("incomplete")
        sync.paused(host)
        sync.visible()
        assertEquals(0, scans)
        inMi = true
        beforeSave = { inMi = false }
        sync.visible()
        assertNull(dao.sessionHr(gym.id)?.miFitness)
        assertEquals(0, opens)
        assertEquals(MiSyncStatus.INTERRUPTED, sync.state.value.status)
    }

    @Test fun aDifferentMiPageDoesNotSpendTheWorkoutsRetry() = runBlocking {
        grant = grant.copy(heart = false)
        sync.setEnabled(true)
        sync.paused(host)
        inMi = true
        knownScreen = false
        sync.visible()
        assertEquals(0, scans)
        knownScreen = true
        sync.visible()
        assertEquals(1, scans)
    }
}
