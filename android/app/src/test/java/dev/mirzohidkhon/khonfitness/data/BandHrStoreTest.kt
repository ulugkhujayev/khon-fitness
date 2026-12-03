package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    private val events = java.util.Collections.synchronizedList(mutableListOf<String>())

    /** A live timer run of [live]; each call is an event. */
    private val timer = object : TimerControl {
        @Volatile var live: String? = null
        override suspend fun halt(): HaltedRun? { events += "halt"; return live?.let { HaltedRun(it, "run") }.also { live = null } }
        override suspend fun haltFor(sessionId: String): HaltedRun? =
            if (live != sessionId) null else { events += "halt $sessionId"; live = null; HaltedRun(sessionId, "run") }
        override fun clear() { events += "clear" }
        override fun clearFor(sessionId: String, halted: HaltedRun?) { events += "clear $sessionId" }
        override fun resume(halted: HaltedRun?) { events += "resume" }
        override fun resultPending(): Boolean = false
    }

    @Before fun open() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
        dao = db.dao()
        writer = BandHrWriter(dao, scope)
        repo = KhonRepository(dao, clocks = FakeClocks(at(19, 0)), zone = { TEST_ZONE }, timer = timer, drainBand = { writer.drained() })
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

    /** Every value written to `band_hr` goes to a log table too, which no clear touches. */
    private fun logInserts() = db.openHelper.writableDatabase.run {
        execSQL("CREATE TABLE inserted (bpm INTEGER NOT NULL)")
        execSQL("CREATE TRIGGER log_insert AFTER INSERT ON band_hr BEGIN INSERT INTO inserted VALUES (NEW.bpm); END")
    }
    private fun inserted(): List<Int> = db.openHelper.readableDatabase.query("SELECT bpm FROM inserted ORDER BY rowid").use { c ->
        buildList { while (c.moveToNext()) add(c.getInt(0)) }
    }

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

    @Test fun `C11 a value queued before a delete is written first and deleted with the session`() = runBlocking {
        run("a")
        logInserts()
        writer.record("a", t, 140)
        drained()
        val hold = Hold()
        writer.record("a", t + 1, 141)
        hold.reached.await()
        val delete = async(Dispatchers.Default) { repo.deleteSession("a") }
        delay(300)
        assertTrue(delete.isActive)
        hold.release()
        delete.await()
        drained()
        assertEquals(listOf(140, 141), inserted())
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

    @Test fun `C18 Replace halts the run and writes the queued value before its clear, which takes it`() = runBlocking {
        run("a")
        val file = repo.exportJson()
        run("b")
        logInserts()
        timer.live = "a"
        val held = Hold()
        writer.record("a", t, 140)
        held.reached.await()
        val replace = async(Dispatchers.Default) { repo.importJson(file, replace = true); events += "replaced" }
        delay(300)
        assertTrue(replace.isActive)
        assertEquals(listOf("halt"), events)
        assertEquals(listOf("a", "b"), dao.sessionsOnce().map { it.id }.sorted())
        held.release()
        replace.await()
        assertEquals(listOf("halt", "clear", "replaced"), events)
        assertEquals(listOf(140), inserted())
        assertEquals(emptyList<BandHr>(), rows())
        assertEquals(listOf("a"), dao.sessionsOnce().map { it.id })
    }

    @Test fun `C29 a delete halts the session's live run and writes its queued values first, a Merge copy gets none`() = runBlocking {
        run("a"); run("b")
        val file = repo.exportJson()
        timer.live = "a"
        val held = Hold()
        writer.record("a", t, 140)
        held.reached.await()
        val delete = async(Dispatchers.Default) { repo.deleteSession("a"); events += "deleted" }
        delay(300)
        assertTrue(delete.isActive)
        assertEquals(listOf("halt a"), events)
        held.release()
        delete.await()
        assertEquals(listOf("halt a", "clear a", "deleted"), events)
        assertEquals(emptyList<BandHr>(), rows())
        repo.importJson(file, replace = false)
        assertTrue(dao.session("a")!!.finishedAt == null)
        drained()
        assertEquals(emptyList<BandHr>(), rows())

        events.clear()
        timer.live = "b"
        repo.deleteSession("a")
        assertEquals(listOf("clear a"), events)
        assertEquals("b", timer.live)
    }

    @Test fun `C29 a failed delete brings the halted run back and keeps its values`() = runBlocking {
        run("a")
        timer.live = "a"
        writer.record("a", t, 140)
        failOn("sessions", "DELETE")
        try { repo.deleteSession("a"); fail("the delete throws") } catch (e: Exception) { Unit }
        assertEquals(listOf("halt a", "resume"), events)
        assertEquals(listOf(BandHr("a", t, 140)), rows())
        assertEquals(listOf("a"), dao.sessionsOnce().map { it.id })
    }

    @Test fun `C30 a failed Replace, reset or Merge loses no queued value`() = runBlocking {
        run("a")
        val file = repo.exportJson()
        writer.record("a", t, 139)
        drained()
        failOn("sessions", "DELETE")
        failOn("eating_window", "INSERT")
        val after = mutableListOf<List<Int>>()
        for (index in 0..2) {
            val hold = Hold()
            writer.record("a", t + index + 1, 140 + index)
            hold.reached.await()
            val operation = async(Dispatchers.Default) {
                runCatching {
                    when (index) {
                        0 -> repo.importJson(file, replace = true)
                        1 -> repo.resetToSeed()
                        else -> repo.importJson(file, replace = false)
                    }
                }.exceptionOrNull()
            }
            withTimeoutOrNull(500) { operation.join() }
            hold.release()
            assertNotNull(operation.await())
            drained()
            assertEquals("a", dao.session("a")?.id)
            after += rows().map { it.bpm }
        }
        assertEquals(listOf(listOf(139, 140), listOf(139, 140, 141), listOf(139, 140, 141, 142)), after)
        assertEquals(listOf("halt", "resume", "halt", "resume"), events)
    }

    @Test fun `C31 a cancelled write is dropped and the writer goes on`() = runBlocking {
        run("a")
        var first = true
        val cancelOnce = object : KhonDao by dao {
            override suspend fun recordBandHr(sessionId: String, timeMs: Long, bpm: Int) {
                if (first) { first = false; throw kotlinx.coroutines.CancellationException("one write cancelled") }
                dao.recordBandHr(sessionId, timeMs, bpm)
            }
        }
        val subject = BandHrWriter(cancelOnce, scope)
        subject.record("a", t, 139)
        subject.record("a", t + 1, 142)
        withTimeout(2_000) { subject.drained() }
        assertTrue(scope.isActive)
        assertEquals(listOf(142), rows().map { it.bpm })
    }

    @Test fun `C31 drained returns at once when the writer's own scope ended, before and after`() = runBlocking {
        run("a")
        val own = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val subject = BandHrWriter(dao, own)
        val reached = CompletableDeferred<Unit>()
        subject.beforeWrite = { reached.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        subject.record("a", t, 140)
        reached.await()
        val waiting = async(Dispatchers.Default) { subject.drained() }
        delay(100)
        assertTrue(waiting.isActive)
        own.cancel()
        withTimeout(2_000) { waiting.await() }
        withTimeout(2_000) { subject.drained() }
        subject.record("a", t + 1, 141)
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
        val restarted = BandHrWriter(dao, scope)
        restarted.record("a", t + 5_000, 141)
        restarted.record("a", t, 199)
        withTimeout(10_000) { restarted.drained() }
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 5_000, 141)), rows())
    }

    /** Runs each dispatched task only when the test asks, on the test thread. */
    private class Controlled : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { synchronized(tasks) { tasks.addLast(block) } }
        fun runAll() { while (true) { (synchronized(tasks) { tasks.removeFirstOrNull() } ?: return).run() } }
    }

    @Test fun `C37 drained returns when the worker ends after it took the mark but before it ran`() {
        val controlled = Controlled()
        val parent = SupervisorJob()
        val held = BandHrWriter(dao, CoroutineScope(parent + controlled))
        controlled.runAll()
        val idle = CoroutineScope(controlled).launch(start = CoroutineStart.UNDISPATCHED) { held.drained() }
        controlled.runAll()
        assertTrue("an idle writer reaches the mark", idle.isCompleted)

        val drain = CoroutineScope(controlled).launch(start = CoroutineStart.UNDISPATCHED) { held.drained() }
        assertTrue(!drain.isCompleted)
        parent.children.single().cancel()
        controlled.runAll()
        assertTrue(parent.isActive)
        assertTrue("the drain returns when the worker ends", drain.isCompleted)
        val later = CoroutineScope(controlled).launch(start = CoroutineStart.UNDISPATCHED) { held.drained() }
        controlled.runAll()
        assertTrue(later.isCompleted)
        parent.cancel()
    }
}
