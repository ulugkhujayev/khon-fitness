package dev.mirzohidkhon.khonfitness.band

import android.Manifest
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.data.BandHr
import dev.mirzohidkhon.khonfitness.data.BandHrSink
import dev.mirzohidkhon.khonfitness.data.FakeClocks
import dev.mirzohidkhon.khonfitness.data.IntervalLog
import dev.mirzohidkhon.khonfitness.data.ItemType
import dev.mirzohidkhon.khonfitness.data.Session
import dev.mirzohidkhon.khonfitness.data.SystemClocks
import dev.mirzohidkhon.khonfitness.timer.Phase
import dev.mirzohidkhon.khonfitness.timer.PhaseKind
import dev.mirzohidkhon.khonfitness.timer.TimerService
import dev.mirzohidkhon.khonfitness.timer.TimerSnapshots
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The real [TimerService] under Robolectric with a fake band behind [TimerService.bandConnector]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = KhonApp::class)
class BandServiceTest {
    private val app = ApplicationProvider.getApplicationContext<KhonApp>()
    private val dao get() = app.db.dao()
    private val appJob get() = app.scope.coroutineContext[Job]!!
    private val main get() = shadowOf(Looper.getMainLooper())
    private var controller: ServiceController<TimerService>? = null
    private var connector = FakeConnector { FakeBandSocket(FakeBand()) }

    @Before fun open() {
        TimerService.state.value = null
        TimerService.finished.value = null
        TimerSnapshots.clearAll(app)
        TimerService.bandConnector = { connector.forLink() }
        runBlocking {
            BandKey.of(app).clear()
            for (id in listOf("a", "b")) dao.insertSessionWithLogs(
                Session(id, "2026-11-20", System.currentTimeMillis(), itemType = ItemType.CARDIO, exerciseId = "nor", exerciseName = "Norwegian 4x4"),
                emptyList(), (0 until 2).map { IntervalLog("$id$it", id, it) },
            )
        }
    }

    @After fun close() {
        controller?.destroy()
        TimerService.bandConnector = ::RfcommConnector
        TimerService.bandHr = { (it.applicationContext as KhonApp).bandHrWriter }
        TimerService.wall = SystemClocks
        app.bandHrWriter.beforeWrite = {}
        TimerService.state.value = null
        TimerService.finished.value = null
        TimerSnapshots.clearAll(app)
    }

    private fun service(): TimerService = (controller ?: Robolectric.buildService(TimerService::class.java).create().also { controller = it }).get()

    private fun allowed(key: Boolean = true, permission: Boolean = true) {
        if (key) runBlocking { assertTrue(BandKey.of(app).set(TEST_KEY)) }
        if (permission) shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        else shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun send(action: String, id: String? = null, work: Int = 5, rounds: Int = 1, rest: Int = 0) {
        val i = Intent().setAction(action)
        if (id != null) i.putExtra("sessionId", id).putExtra("warmup", 0).putExtra("work", work).putExtra("rest", rest).putExtra("rounds", rounds)
        service().onStartCommand(i, 0, 1)
    }

    private fun awaitMain(message: String, condition: () -> Boolean) {
        repeat(2_000) {
            if (condition()) return
            main.idle()
            Thread.sleep(5)
        }
        assertTrue(message, condition())
    }

    /** Idles the main looper in real time, long enough for a wanted link to have connected. */
    private fun idleReal(ms: Long = 600) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { main.idle(); Thread.sleep(5) }
    }

    private fun begin(id: String, work: Int = 5, rounds: Int = 1, rest: Int = 0) {
        send(TimerService.ACTION_START, id, work, rounds, rest)
        send(TimerService.ACTION_BEGIN)
        awaitMain("the run gets its number") { TimerService.state.value?.clock != null }
    }

    private fun band(n: Int = 0) = (connector.sockets[n] as FakeBandSocket).band

    private fun beginLoggedIn(id: String = "a", work: Int = 5) {
        allowed()
        begin(id, work)
        awaitMain("the link logs in") { connector.sockets.isNotEmpty() && band().loggedIn }
    }

    /** The service loop until the run is done; returns each phase index the run passed through. */
    private fun loopToEnd(): List<Int> {
        val seen = mutableListOf<Int>()
        repeat(2_000) {
            val s = TimerService.state.value
            if (s?.done != false) return seen
            if (seen.lastOrNull() != s.index) seen += s.index
            main.idleFor(Duration.ofMillis(50))
        }
        throw AssertionError("the loop ends the run")
    }

    private fun assertStopped() {
        assertEquals(LiveHeart.Off, TimerService.heart.value)
        waitFor("the stop command reaches the band") { Pair(8L, 46L) in band().encryptedCommands }
        waitFor("the socket closes") { (connector.sockets[0] as FakeBandSocket).closed }
        val calls = connector.calls.get()
        idleReal(800)
        assertEquals(calls, connector.calls.get())
        assertEquals(LiveHeart.Off, TimerService.heart.value)
    }

    @Test fun `C13 a stored band key never appears in the backup export`() = runBlocking {
        assertTrue(BandKey.of(app).set(TEST_KEY.uppercase()))
        assertEquals(TEST_KEY, BandKey.of(app).flow.first())
        val export = app.repo.exportJson()
        assertFalse(export.lowercase().contains(TEST_KEY))
        assertTrue(export.contains("Norwegian 4x4"))
    }

    @Test fun `C14 an interval run with a key and the permission starts the link once and heart leaves Off`() {
        assertEquals(LiveHeart.Off, TimerService.heart.value)
        beginLoggedIn()
        assertNotEquals(LiveHeart.Off, TimerService.heart.value)
        (connector.sockets[0] as FakeBandSocket).push(band().stats(142))
        awaitMain("the bpm shows") { TimerService.heart.value == LiveHeart.Live(142) }
        send(TimerService.ACTION_PAUSE)
        send(TimerService.ACTION_RESUME)
        send(TimerService.ACTION_START, "a")
        idleReal()
        assertEquals(1, connector.calls.get())
        assertEquals(LiveHeart.Live(142), TimerService.heart.value)
    }

    @Test fun `C15 a stretch run never starts the link`() {
        allowed()
        val steps = Json.encodeToString(listOf(Phase(PhaseKind.WORK, 30, 1, label = "Hip flexor")))
        service().onStartCommand(Intent().setAction(TimerService.ACTION_START_STRETCH).putExtra("sessionId", "r:a").putExtra("steps", steps), 0, 1)
        send(TimerService.ACTION_BEGIN)
        idleReal()
        assertTrue(TimerService.state.value!!.stretch)
        assertEquals(0, connector.calls.get())
        assertEquals(LiveHeart.Off, TimerService.heart.value)
    }

    @Test fun `C15 no key, or no permission, never starts the link`() {
        allowed(key = false)
        begin("a")
        idleReal()
        assertEquals(0, connector.calls.get())
        assertEquals(LiveHeart.Off, TimerService.heart.value)
        send(TimerService.ACTION_STOP)

        allowed(key = true, permission = false)
        begin("b")
        idleReal()
        assertEquals(0, connector.calls.get())
        assertEquals(LiveHeart.Off, TimerService.heart.value)
    }

    @Test fun `C15 a run on Ready, before Start, has no link`() {
        allowed()
        send(TimerService.ACTION_START, "a")
        idleReal()
        assertEquals(0, connector.calls.get())
    }

    @Test fun `C16 Stop ends the link with the stop command and heart Off`() {
        beginLoggedIn()
        send(TimerService.ACTION_STOP)
        assertStopped()
    }

    @Test fun `C16 the end of the last round ends the link`() {
        beginLoggedIn(work = 3)
        loopToEnd()
        assertStopped()
    }

    @Test fun `C16 a destroyed service ends the link`() {
        beginLoggedIn()
        controller!!.destroy()
        controller = null
        assertStopped()
    }

    @Test fun `C17 a link that always throws leaves the run as a run without a link`() {
        allowed(key = false)
        begin("a", work = 2, rounds = 2, rest = 1)
        val plain = loopToEnd()
        awaitMain("the plain run ends") { TimerService.finished.value != null }
        val plainEnd = TimerService.finished.value!!

        controller!!.destroy()
        controller = null
        TimerService.state.value = null
        TimerService.finished.value = null
        connector = FakeConnector { n ->
            if (n % 2 == 1) throw IllegalStateException("connect")
            object : BandSocket {
                override fun read(buffer: ByteArray): Int = throw IllegalStateException("read")
                override fun write(bytes: ByteArray) = throw IllegalStateException("write")
                override fun close() = throw IllegalStateException("close")
            }
        }
        allowed()
        begin("b", work = 2, rounds = 2, rest = 1)
        awaitMain("the link tries") { connector.calls.get() >= 2 }
        val linked = loopToEnd()
        awaitMain("the linked run ends") { TimerService.finished.value != null }
        val linkedEnd = TimerService.finished.value!!

        assertEquals(plain, linked)
        assertEquals(plainEnd.elapsedSec, linkedEnd.elapsedSec)
        assertEquals(plainEnd.early, linkedEnd.early)
        assertEquals("b", linkedEnd.sessionId)
        assertEquals(LiveHeart.Off, TimerService.heart.value)
        val calls = connector.calls.get()
        idleReal(800)
        assertEquals(calls, connector.calls.get())
        assertTrue(appJob.isActive)
    }

    @Test fun `a sample ages on elapsed realtime, so a wall clock change cannot keep it Live`() {
        beginLoggedIn(work = 600)
        val first = connector.sockets[0] as FakeBandSocket
        first.push(band().stats(142))
        awaitMain("the bpm shows") { TimerService.heart.value == LiveHeart.Live(142) }
        first.drop()
        awaitMain("the link logs in again") { connector.sockets.size == 2 && band(1).loggedIn }
        assertEquals(LiveHeart.Live(142), TimerService.heart.value)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(9))
        awaitMain("Held 9 s after the sample") { TimerService.heart.value == LiveHeart.Held(142) }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(12))
        awaitMain("Searching 21 s after the sample") { TimerService.heart.value == LiveHeart.Searching }
    }

    @Test fun `removing the key during a run stops the link within 1 s, the run goes on, and a new key starts it again`() {
        beginLoggedIn(work = 600)
        val run = TimerService.state.value!!
        runBlocking { BandKey.of(app).clear() }
        val t0 = System.currentTimeMillis()
        awaitMain("Off once the key is gone") { TimerService.heart.value == LiveHeart.Off }
        assertTrue("Off within 1 s", System.currentTimeMillis() - t0 < 1_000)
        waitFor("the stop command reaches the band") { Pair(8L, 46L) in band().encryptedCommands }
        waitFor("the socket closes") { (connector.sockets[0] as FakeBandSocket).closed }
        val now = TimerService.state.value!!
        assertEquals(run.runId, now.runId)
        assertFalse(now.done)

        runBlocking { assertTrue(BandKey.of(app).set(TEST_KEY)) }
        awaitMain("a saved key starts the link again") { connector.sockets.size == 2 && band(1).loggedIn }
        assertNotEquals(LiveHeart.Off, TimerService.heart.value)
        assertEquals(run.runId, TimerService.state.value!!.runId)
    }

    private fun sock(n: Int = 0) = connector.sockets[n] as FakeBandSocket
    private val trace get() = TimerService.trace.value

    /** The run as counting at [elapsed] s of run time; the service loop does not run while the test holds the clock. */
    private fun at(elapsed: Double, paused: Boolean = false) {
        TimerService.state.value = TimerService.state.value!!.copy(preparation = 0.0, elapsed = elapsed, paused = paused)
    }

    private fun sample(bpm: Int) {
        sock().push(band().stats(bpm))
        awaitMain("the bpm $bpm shows") { TimerService.heart.value == LiveHeart.Live(bpm) }
    }

    private fun traced(bpm: Int) {
        sock().push(band().stats(bpm))
        awaitMain("the bpm $bpm joins the trace") { trace.lastOrNull()?.bpm == bpm }
    }

    @Test fun `H1 samples at 10, 12 and 15 s of run time are the trace, in order`() {
        beginLoggedIn(work = 600)
        at(10.0); traced(120)
        at(12.0); traced(125)
        at(15.0); traced(131)
        assertEquals(listOf(HeartPoint(10f, 120), HeartPoint(12f, 125), HeartPoint(15f, 131)), trace)
    }

    @Test fun `H3 two samples in one second of run time leave one point with the second value`() {
        beginLoggedIn(work = 600)
        at(20.2); traced(140)
        at(20.7); traced(143)
        assertEquals(listOf(HeartPoint(20.7f, 143)), trace)
    }

    @Test fun `H2 samples in get ready and in a pause change heart but add no point`() {
        beginLoggedIn(work = 600)
        assertTrue(TimerService.state.value!!.preparing)
        sample(150)
        idleReal(100)
        assertEquals(emptyList<HeartPoint>(), trace)
        at(30.0); traced(151)
        at(31.0, paused = true)
        sample(152)
        idleReal(100)
        assertEquals(listOf(HeartPoint(30f, 151)), trace)
    }

    @Test fun `H4 Stop empties the trace`() {
        beginLoggedIn(work = 600)
        at(10.0); traced(120)
        send(TimerService.ACTION_STOP)
        assertEquals(emptyList<HeartPoint>(), trace)
    }

    @Test fun `H4 a new run starts with an empty trace`() {
        beginLoggedIn(work = 600)
        at(10.0); traced(120)
        send(TimerService.ACTION_START, "b")
        assertEquals(emptyList<HeartPoint>(), trace)
    }

    @Test fun `H4 the service's end empties the trace`() {
        beginLoggedIn(work = 600)
        at(10.0); traced(120)
        controller!!.destroy()
        controller = null
        assertEquals(emptyList<HeartPoint>(), trace)
    }

    @Test fun `H4 a removed key keeps the trace`() {
        beginLoggedIn(work = 600)
        at(10.0); traced(120)
        runBlocking { BandKey.of(app).clear() }
        awaitMain("Off once the key is gone") { TimerService.heart.value == LiveHeart.Off }
        assertEquals(listOf(HeartPoint(10f, 120)), trace)
    }

    @Test fun `H4 H6 the run's end empties the trace, and no trace value reaches the snapshot or the export`() {
        beginLoggedIn(work = 5)
        var steps = 0
        while (TimerService.state.value?.active != true && steps++ < 200) main.idleFor(Duration.ofMillis(50))
        assertTrue(TimerService.state.value!!.active)
        traced(187)
        main.idleFor(Duration.ofMillis(1_100))
        traced(193)
        val snapshots = app.getSharedPreferences("timer_snapshot", android.content.Context.MODE_PRIVATE)
        val during = snapshots.all.values.joinToString("\n")
        loopToEnd()
        awaitMain("the run ends") { TimerService.finished.value != null }
        assertEquals(emptyList<HeartPoint>(), trace)
        val after = snapshots.all.values.joinToString("\n")
        val export = runBlocking { app.repo.exportJson() }
        assertTrue(during.isNotEmpty())
        for ((name, text) in listOf("live snapshot" to during, "staged run" to after, "export" to export))
            for (bpm in listOf(187, 193)) assertFalse("$name holds $bpm", Regex("\\b$bpm\\b").containsMatchIn(text))
    }

    private val clock = FakeClocks(System.currentTimeMillis())
    private val calls = AtomicInteger()

    /** The app's writer behind a sink that counts its calls, on the test's wall clock. */
    private fun counted() {
        TimerService.wall = clock
        TimerService.bandHr = { context -> val real = (context.applicationContext as KhonApp).bandHrWriter; BandHrSink { id, t, bpm -> calls.incrementAndGet(); real.record(id, t, bpm) } }
    }

    private fun stored(): List<BandHr> = runBlocking { app.bandHrWriter.drained(); dao.bandHrOnce() }

    private fun awaitCalls(n: Int) = waitFor("$n values reach the writer") { calls.get() >= n }

    @Test fun `C2 a value of a begun run is stored with its session and wall time, and joins the trace`() {
        counted()
        beginLoggedIn(work = 600)
        at(10.0); traced(142)
        awaitCalls(1)
        assertEquals(listOf(BandHr("a", clock.wall, 142)), stored())
        assertEquals(listOf(HeartPoint(10f, 142)), trace)
    }

    @Test fun `C3 a value in a pause or in get ready is stored but not traced`() {
        counted()
        beginLoggedIn(work = 600)
        assertTrue(TimerService.state.value!!.preparing)
        sample(150)
        awaitCalls(1)
        clock.pass(1_000)
        at(31.0, paused = true)
        sample(120)
        awaitCalls(2)
        assertEquals(listOf(BandHr("a", clock.wall - 1_000, 150), BandHr("a", clock.wall, 120)), stored())
        assertEquals(emptyList<HeartPoint>(), trace)
    }

    @Test fun `C6 a writer that throws, or none at all, leaves the run and the link going`() {
        TimerService.bandHr = { BandHrSink { _, _, _ -> throw IllegalStateException("database closed") } }
        beginLoggedIn(work = 600)
        at(10.0); traced(142)
        at(12.0); traced(143)
        assertEquals(LiveHeart.Live(143), TimerService.heart.value)
        assertFalse(TimerService.state.value!!.done)
        assertEquals(1, connector.calls.get())
        send(TimerService.ACTION_STOP)
        assertStopped()

        controller!!.destroy(); controller = null
        TimerService.state.value = null
        connector = FakeConnector { FakeBandSocket(FakeBand()) }
        TimerService.bandHr = { error("no writer") }
        beginLoggedIn("b", work = 600)
        at(10.0); traced(150)
        assertEquals(listOf(HeartPoint(10f, 150)), trace)
        assertEquals(emptyList<BandHr>(), stored())
    }

    @Test fun `C20 a held writer stores the callback times, and the first value of a time`() {
        counted()
        val gate = CompletableDeferred<Unit>()
        app.bandHrWriter.beforeWrite = { gate.await() }
        beginLoggedIn(work = 600)
        val t = clock.wall
        sample(140); awaitCalls(1)
        sample(141); awaitCalls(2)
        clock.wall = t + 10_000
        sample(150); awaitCalls(3)
        clock.wall = t + 10_001
        sample(151); awaitCalls(4)
        clock.wall = t + 60_000
        assertEquals(emptyList<BandHr>(), runBlocking { dao.bandHrOnce() })
        gate.complete(Unit)
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 10_000, 150), BandHr("a", t + 10_001, 151)), stored())
    }

    @Test fun `C16 C25 a key saved again, a failed write and a restore after death keep the session and append`() {
        counted()
        app.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_66 BEFORE INSERT ON band_hr WHEN NEW.bpm = 66 BEGIN SELECT RAISE(ABORT, 'boom'); END")
        beginLoggedIn(work = 600)
        val t = clock.wall
        sample(140); awaitCalls(1)
        runBlocking { BandKey.of(app).clear() }
        awaitMain("Off once the key is gone") { TimerService.heart.value == LiveHeart.Off }
        runBlocking { assertTrue(BandKey.of(app).set(TEST_KEY)) }
        awaitMain("a saved key starts the link again") { connector.sockets.size == 2 && band(1).loggedIn }
        clock.wall = t + 1_000
        sock(1).push(band(1).stats(66))
        awaitCalls(2)
        clock.wall = t + 2_000
        sock(1).push(band(1).stats(141))
        awaitCalls(3)
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 2_000, 141)), stored())

        controller!!.destroy(); controller = null
        TimerService.state.value = null
        service().onStartCommand(Intent().setAction(TimerService.ACTION_RESTORE), 0, 1)
        awaitMain("the run comes back") { TimerService.state.value != null }
        assertEquals("a", TimerService.state.value!!.sessionId)
        awaitMain("the restored run links again") { connector.sockets.size == 3 && band(2).loggedIn }
        clock.wall = t + 3_000
        sock(2).push(band(2).stats(142))
        awaitCalls(4)
        assertEquals(listOf(BandHr("a", t, 140), BandHr("a", t + 2_000, 141), BandHr("a", t + 3_000, 142)), stored())
    }

    @Test fun `C29 deleting the live run's session halts it, and a Merge copy gets no value from the old link`() {
        counted()
        beginLoggedIn(work = 600)
        val first = sock()
        at(10.0); traced(139)
        assertEquals(listOf(139), stored().map { it.bpm })
        runBlocking {
            val file = app.repo.exportJson()
            app.repo.deleteSession("a")
            assertEquals(null, TimerService.state.value)
            assertEquals(LiveHeart.Off, TimerService.heart.value)
            app.repo.importJson(file, replace = false)
            assertFalse(dao.session("a")!!.finished)
        }
        waitFor("the old socket closes") { first.closed }
        clock.pass(1_000)
        first.push(band().stats(187))
        idleReal(300)
        assertEquals(emptyList<BandHr>(), stored())
        assertEquals(1, calls.get())
        assertEquals(1, connector.calls.get())
        assertFalse(TimerSnapshots.exists(app))
    }

    @Test fun `C29 deleting another session keeps the live run and its link`() {
        counted()
        beginLoggedIn(work = 600)
        runBlocking { app.repo.deleteSession("b") }
        assertEquals("a", TimerService.state.value!!.sessionId)
        at(10.0); traced(140)
        awaitCalls(1)
        assertEquals(listOf(BandHr("a", clock.wall, 140)), stored())
    }
}
