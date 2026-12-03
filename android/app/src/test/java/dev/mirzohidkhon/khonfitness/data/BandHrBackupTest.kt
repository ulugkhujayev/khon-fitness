package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The backup does not carry the band's stored values: the export is the same with or without them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BandHrBackupTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
    private val dao = db.dao()
    private val repo = KhonRepository(dao, clocks = FakeClocks(at(19, 0)), zone = { TEST_ZONE })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val writer = BandHrWriter(dao, scope) { repo.generation }
    private val t = at(18, 0)

    @After fun close() { scope.cancel(); db.close() }

    @Test fun `C15 an export with band values is byte-equal to the export without them and has no band_hr key`() = runBlocking {
        dao.insertSessionWithLogs(
            Session("c", "2026-11-20", t, finishedAt = t + 40 * MIN, itemType = ItemType.CARDIO, exerciseId = "nor", exerciseName = "Norwegian 4x4",
                timeSec = 2_100, timedFrom = t, timedTo = t + 35 * MIN),
            emptyList(), listOf(IntervalLog("c0", "c", 0)),
        )
        dao.upsertSessionHr(SessionHr("c", t, t + 36 * MIN, HrState.FILLED, "0:140", 1, 1, BAND_ORIGIN, BAND_ORIGIN, t, t, null, 140, 140, fetchedAt = t + 41 * MIN))
        val without = repo.exportJson()
        for (i in 0 until 50) writer.record("c", t + i * 5_000L, 177)
        writer.drained()
        assertEquals(50, dao.bandHrOnce().size)
        val with = repo.exportJson()
        assertEquals(without, with)
        val keys = Json.parseToJsonElement(with).jsonObject.keys
        assertTrue(keys.none { it.contains("band", ignoreCase = true) })
        assertTrue("sessionHr" in keys)
        assertFalse(Regex("\\b177\\b").containsMatchIn(with))
    }
}
