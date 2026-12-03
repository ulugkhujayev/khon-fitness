package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The band's stored values: the one writer, its checks, and every path that deletes them, against Room. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BandHrStoreTest {
    private lateinit var db: KhonDatabase
    private lateinit var dao: KhonDao
    private lateinit var repo: KhonRepository
    private lateinit var writer: BandHrWriter
    private lateinit var scope: CoroutineScope
    private val t = at(18, 0)

    @Before fun open() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
        dao = db.dao()
        repo = KhonRepository(dao, clocks = FakeClocks(at(19, 0)), zone = { TEST_ZONE })
        writer = BandHrWriter(dao, scope) { repo.generation }
    }

    @After fun close() { scope.cancel(); db.close() }

    private suspend fun run(id: String, finished: Boolean = false) = dao.insertSessionWithLogs(
        Session(id, "2026-11-20", t, finishedAt = if (finished) t + 40 * MIN else null, itemType = ItemType.CARDIO, exerciseId = "nor",
            exerciseName = "Norwegian 4x4", timeSec = 2_100, timedFrom = t, timedTo = t + 35 * MIN),
        emptyList(), (0 until 4).map { IntervalLog("$id$it", id, it) },
    )

    private suspend fun drained() = withTimeout(10_000) { writer.drained() }
    private suspend fun rows() = dao.bandHrOnce()
    private fun failOn(table: String, op: String) =
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_$op BEFORE $op ON $table BEGIN SELECT RAISE(ABORT, 'boom'); END")

    /** Holds the consumer before its next write until [release]; [reached] completes when it stopped there. */
    private inner class Hold {
        val reached = CompletableDeferred<Unit>()
        private val gate = CompletableDeferred<Unit>()
        init { var once = true; writer.beforeWrite = { if (once) { once = false; reached.complete(Unit); gate.await() } } }
        fun release() = gate.complete(Unit)
    }

    @Test fun `C4 two values at the same ms keep the first, without an error`() = runBlocking {
        run("a")
        writer.record("a", t, 140)
        writer.record("a", t, 141)
        writer.record("a", t + 1, 142)
        drained()
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 1, 142)), rows())
    }

    @Test fun `C5 a deleted or unknown session takes no value, a finished one does`() = runBlocking {
        run("gone"); run("done", finished = true)
        repo.deleteSession("gone")
        writer.record("gone", t, 140)
        writer.record("never", t, 141)
        writer.record("done", t, 142)
        drained()
        assertEquals(listOf(BandHr("done", t, 142)), rows())
    }

    @Test fun `C6 a write that throws is dropped and the writer goes on`() = runBlocking {
        run("a")
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_66 BEFORE INSERT ON band_hr WHEN NEW.bpm = 66 BEGIN SELECT RAISE(ABORT, 'boom'); END")
        writer.record("a", t, 140)
        writer.record("a", t + 1, 66)
        writer.record("a", t + 2, 142)
        drained()
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 2, 142)), rows())
    }

    @Test fun `C6 a closed database throws in no caller and drained still returns`() = runBlocking {
        run("a")
        db.close()
        writer.record("a", t, 140)
        writer.record("a", t + 1, 141)
        drained()
        writer.record("a", t + 2, 142)
        drained()
    }

    @Test fun `C11 a delete takes the session's values and keeps the others, all or nothing`() = runBlocking {
        run("a"); run("b", finished = true)
        for (i in 0 until 3) { writer.record("a", t + i, 140); writer.record("b", t + i, 150) }
        drained()
        failOn("sessions", "DELETE")
        try { repo.deleteSession("a"); fail("the delete throws") } catch (e: Exception) { Unit }
        assertEquals(6, rows().size)
        assertEquals(2, dao.sessionsOnce().size)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_DELETE")
        repo.deleteSession("a")
        repo.deleteSession("missing")
        assertEquals((0 until 3).map { BandHr("b", t + it, 150) }, rows())
        repo.deleteSession("b")
        assertEquals(emptyList<BandHr>(), rows())
    }

    @Test fun `C11 a value queued before a delete leaves no row in either order`() = runBlocking {
        run("a")
        writer.record("a", t, 140)
        drained()
        val hold = Hold()
        writer.record("a", t + 1, 141)
        hold.reached.await()
        repo.deleteSession("a")
        hold.release()
        drained()
        assertEquals(emptyList<BandHr>(), rows())
    }

    @Test fun `C12 a Replace import and a reset leave band_hr empty`() = runBlocking {
        run("a")
        val file = repo.exportJson()
        writer.record("a", t, 140); drained()
        repo.importJson(file, replace = true)
        assertEquals(emptyList<BandHr>(), rows())
        assertEquals(listOf("a"), dao.sessionsOnce().map { it.id })
        writer.record("a", t + 1, 141); drained()
        assertEquals(1, rows().size)
        repo.resetToSeed()
        assertEquals(emptyList<BandHr>(), rows())
    }

    @Test fun `C27 a failed Replace or reset rolls back, a Merge keeps the local values`() = runBlocking {
        run("a")
        val file = repo.exportJson()
        writer.record("a", t, 140); writer.record("a", t + 1, 141); drained()
        val before = rows()
        failOn("sessions", "DELETE")
        for ((name, write) in listOf<Pair<String, suspend () -> Unit>>("replace" to { repo.importJson(file, replace = true) }, "reset" to { repo.resetToSeed() })) {
            try { write(); fail("$name throws") } catch (e: Exception) { Unit }
            assertEquals(name, before, rows())
            assertEquals(name, listOf("a"), dao.sessionsOnce().map { it.id })
        }
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_DELETE")
        repo.importJson(file, replace = false)
        assertEquals(before, rows())
    }

    @Test fun `C18 a value queued before Replace restores the same unfinished session is dropped`() = runBlocking {
        run("a")
        val file = repo.exportJson()
        val hold = Hold()
        writer.record("a", t, 140)
        hold.reached.await()
        repo.importJson(file, replace = true)
        hold.release()
        drained()
        assertEquals(emptyList<BandHr>(), rows())
        assertEquals(listOf("a"), dao.sessionsOnce().map { it.id })
    }

    @Test fun `C18 a value queued before a delete and a Merge import of the same id is dropped`() = runBlocking {
        run("a")
        val file = repo.exportJson()
        val hold = Hold()
        writer.record("a", t, 140)
        hold.reached.await()
        repo.deleteSession("a")
        repo.importJson(file, replace = false)
        assertTrue(dao.session("a")!!.finishedAt == null)
        hold.release()
        drained()
        assertEquals(emptyList<BandHr>(), rows())
    }

    @Test fun `C20 the consumer writes in the order of receipt with the times given at the call`() = runBlocking {
        run("a")
        val hold = Hold()
        writer.record("a", t, 140)
        hold.reached.await()
        writer.record("a", t, 141)
        writer.record("a", t + 10_000, 150)
        writer.record("a", t + 10_001, 151)
        hold.release()
        drained()
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 10_000, 150), BandHr("a", t + 10_001, 151)), rows())
    }

    @Test fun `C16 values after a restore append to the rows before`() = runBlocking {
        run("a")
        writer.record("a", t, 140); drained()
        val restarted = BandHrWriter(dao, scope) { repo.generation }
        restarted.record("a", t + 5_000, 141)
        restarted.record("a", t, 199)
        withTimeout(10_000) { restarted.drained() }
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 5_000, 141)), rows())
    }
}
