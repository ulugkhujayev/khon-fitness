package dev.mirzohidkhon.khonfitness

import android.Manifest
import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MiSyncRemovalTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val info = app.packageManager.getPackageInfo(app.packageName,
        PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS)

    @Test fun androidCannotBindAChartReaderOrRunThePeriodicSync() {
        val services = info.services.orEmpty()
        assertTrue(services.any { it.name.endsWith(".TimerService") })
        assertFalse(services.any { it.permission == Manifest.permission.BIND_ACCESSIBILITY_SERVICE })
        assertFalse(services.any { it.name.endsWith(".MiSyncJob") || it.name.endsWith(".MiChartService") })
    }

    @Test fun foregroundAndBandReadsStayAvailableWithoutBackgroundOrWriteAccess() {
        val permissions = info.requestedPermissions.orEmpty()
        assertTrue("android.permission.health.READ_HEART_RATE" in permissions)
        assertTrue("android.permission.health.READ_EXERCISE" in permissions)
        assertTrue(Manifest.permission.BLUETOOTH_CONNECT in permissions)
        assertFalse("android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" in permissions)
        val production = java.io.File("src/main/AndroidManifest.xml").readText()
        assertFalse(production.contains("android.permission.health.WRITE_"))
    }

    @Test fun upgradeClearsOnlyTheOldJobAndItsPreferencesEvenWhenTheSwitchWasOffOrMissing() {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        fun schedule(id: Int, service: String) {
            val job = JobInfo.Builder(id, ComponentName(app, app.packageName + service))
                .setPeriodic(30 * 60_000L).setPersisted(true).build()
            assertEquals(JobScheduler.RESULT_SUCCESS, scheduler.schedule(job))
            assertEquals(job.service, scheduler.getPendingJob(id)?.service)
        }
        val timer = app.getSharedPreferences("timer_snapshot", 0)
        timer.edit().putString("test", "saved").commit()
        schedule(42, ".OtherJob")
        for (enabled in listOf(true, false, null)) {
            if (enabled != null) app.getSharedPreferences("automatic_sync", 0).edit().putBoolean("enabled", enabled).commit()
            app.getSharedPreferences("workout_offsets", 0).edit().putString("old", "offset").commit()
            schedule(3817, ".sync.MiSyncJob")
            repeat(2) { app.removeLegacyMiSync() }
            assertNull(scheduler.getPendingJob(3817))
            assertTrue(app.getSharedPreferences("automatic_sync", 0).all.isEmpty())
            assertTrue(app.getSharedPreferences("workout_offsets", 0).all.isEmpty())
            assertEquals("saved", timer.getString("test", null))
            assertEquals(42, scheduler.getPendingJob(42)?.id)
        }
        schedule(3817, ".OtherJob")
        app.removeLegacyMiSync()
        assertEquals(app.packageName + ".OtherJob", scheduler.getPendingJob(3817)?.service?.className)
    }

    @Test fun savedWorkoutAndMeasurementsSurviveReopeningTheExistingDatabase() = runBlocking {
        val start = 1_740_000_000_000L
        val end = start + 1_800_000L
        val swim = Session("swim", "2025-02-19", start, end, ItemType.CARDIO, exerciseId = "pool",
            timedFrom = start, timedTo = end, avgHr = 130, note = "pool")
        val supplement = MiWorkout("swim", start, end, 300, listOf(MiMinute(start + 60_000, 114)))
        val row = SessionHr(swim.id, start, end, HrState.WAITING, "0:125", 1, 1, "watch", "watch",
            fetchedAt = end, miFitness = supplement, earlier = listOf(EarlierHr("band", "5:126")))
        suspend fun withDatabase(block: suspend (KhonDao) -> Unit) {
            val database = KhonDatabase.build(app)
            try {
                assertEquals(8, database.openHelper.readableDatabase.version)
                block(database.dao())
            } finally {
                database.close()
            }
        }
        try {
            withDatabase { dao ->
                dao.upsert(swim)
                dao.upsertSessionHr(row)
                dao.recordBandHr(swim.id, start + 5_000, 126)
            }
            app.getSharedPreferences("automatic_sync", 0).edit().putBoolean("enabled", true).commit()
            app.removeLegacyMiSync()
            withDatabase { dao ->
                assertEquals(swim, dao.session(swim.id))
                assertEquals(row, dao.sessionHr(swim.id))
                assertEquals(listOf(BandHr(swim.id, start + 5_000, 126)), dao.bandHrOnce())
            }
        } finally {
            app.deleteDatabase("khon.db")
        }
    }
}
