package dev.mirzohidkhon.khonfitness.data

import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What [HeartFill.rereadHeartRate] did. [DROPPED]: the read ended, but its session, range, row, or data changed
 * meanwhile. [BAND_FAILED]: the stored band values could not be read ([BandReadFailed]); [FAILED]: any other failed read.
 */
enum class HrReread { FILLED, WAITING, NONE, FAILED, BAND_FAILED, NO_RANGE, DROPPED }

const val FOREGROUND_GAP_MS = 10 * 60_000L

/**
 * The automatic reader only writes `session_hr`. One runner: a request while a pass runs makes it run
 * once more after it ends, and no caller waits for it. One provider read at a time, for the runner and the explicit
 * calls alike. [generation] is the repository's ([KhonRepository.generation]).
 */
class HeartFill(
    private val dao: KhonDao,
    private val source: HeartSource,
    private val scope: CoroutineScope,
    private val generation: () -> Long,
    private val clocks: Clocks = SystemClocks,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val readTimeoutMs: Long = 15_000L,
) {
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private var runner: Job? = null

    /**
     * The runner while the scope is active; a new one when the last one ended. A pass that throws, a cancellation from
     * inside it included, ends only that pass; the cancellation of the runner's own job ends the runner.
     */
    private fun ensureRunner() = synchronized(requests) {
        if (runner?.isActive == true || !scope.isActive) return@synchronized
        runner = scope.launch {
            for (r in requests) {
                try {
                    pass()
                } catch (e: CancellationException) {
                    if (!isActive) throw e
                } catch (e: Exception) {
                    Unit
                }
                passCount.value++
            }
        }
    }
    private val readLock = Mutex()
    internal val importSource = HeartSource { range -> readLock.withLock { readRecords(range) } }
    private enum class Trigger { PASS, SWIM_REVIEW, EXPLICIT }
    private val rereads = mutableMapOf<String, CompletableDeferred<HrReread>>()
    private var lastForeground: Long? = null

    private val askedCount = MutableStateFlow(0)
    val asked: StateFlow<Int> = askedCount

    private val passCount = MutableStateFlow(0)
    /** The number of passes ended since the start. */
    val passes: StateFlow<Int> = passCount

    /** Runs after a pass chose a stale row and before it deletes it; a test holds the cleanup here. */
    internal var beforeCleanup: suspend (SessionHr) -> Unit = {}

    /** Asks for a pass and returns at once. */
    fun fillHeartRate() {
        askedCount.update { it + 1 }
        ensureRunner()
        requests.trySend(Unit)
    }

    /** The app came to the foreground: a pass, at most once per [FOREGROUND_GAP_MS] of elapsed real time. */
    fun foreground() {
        val now = clocks.elapsedMs()
        synchronized(this) {
            val last = lastForeground
            if (last != null && now - last in 0 until FOREGROUND_GAP_MS) return
            lastForeground = now
        }
        fillHeartRate()
    }

    /**
     * Reads [sessionId] now, at any age and from any row, `off` and `none` too; the old row stays until a read commits.
     * Two calls for one session at once share one read.
     */
    suspend fun rereadHeartRate(sessionId: String): HrReread {
        var mine = false
        val shared = synchronized(rereads) {
            rereads.getOrPut(sessionId) { mine = true; CompletableDeferred() }
        }
        if (!mine) return shared.await()
        try {
            val result = read(sessionId, Trigger.EXPLICIT)
            shared.complete(result)
            return result
        } catch (e: Throwable) {
            shared.completeExceptionally(e)
            throw e
        } finally {
            synchronized(rereads) { rereads.remove(sessionId) }
        }
    }

    suspend fun refreshSwim(sessionId: String): HrReread = read(sessionId, Trigger.SWIM_REVIEW)

    suspend fun previewRecovery(): HeartRecoveryPlan = dao.previewRecovery(zone(), clocks.wallMs(), generation())

    suspend fun recoverHistory(plan: HeartRecoveryPlan): HeartRecoveryResult = recover(plan, null)

    internal suspend fun recoverOlder(plan: HeartRecoveryPlan, history: OlderHeartSource): HeartRecoveryResult =
        recover(plan.olderOnly(), history)

    private class WorkoutChanged : Exception()

    private suspend fun olderRecords(
        plan: HeartRecoveryPlan, workout: HeartRecoveryWorkout, history: OlderHeartSource,
    ): List<HeartRecord> = readLock.withLock {
        if (history.access() != HistoryAccess.GRANTED) throw SecurityException("History access unavailable")
        readRecords(workout.sampleRange) { range ->
            history.records(range) {
                val current = previewRecovery()
                if (current.generation != plan.generation || current.zone != plan.zone ||
                    workout !in current.olderOnly().workouts || generation() != plan.generation || zone() != plan.zone) {
                    throw WorkoutChanged()
                }
            }
        }
    }

    private suspend fun recover(plan: HeartRecoveryPlan, history: OlderHeartSource?): HeartRecoveryResult {
        val rows = mutableListOf<SessionHr>()
        val failed = mutableSetOf<String>()
        val denied = HeartRecoveryResult(0, plan.workouts.size, 0)
        for (workout in plan.workouts) {
            currentCoroutineContext().ensureActive()
            if (plan.generation != generation() || plan.zone != zone()) {
                return HeartRecoveryResult(0, 0, plan.workouts.size)
            }
            var bandOnly = false
            val records = try {
                if (history == null) importSource.records(workout.range) else olderRecords(plan, workout, history)
            } catch (_: WorkoutChanged) {
                continue
            } catch (e: HealthReadFailed) {
                if (history != null) {
                    failed += workout.session.id
                    continue
                }
                bandOnly = true
                e.band
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (history != null && e is SecurityException) return denied
                failed += workout.session.id
                continue
            }
            val row = dao.historyReading(workout, records, clocks.wallMs())
            if (row != null) rows += row
            else if (bandOnly) failed += workout.session.id
        }
        currentCoroutineContext().ensureActive()
        return try {
            dao.commitRecovery(plan, rows, failed, zone, clocks, generation) {
                if (history != null && history.access() != HistoryAccess.GRANTED) {
                    throw SecurityException("History access unavailable")
                }
            }
        } catch (e: SecurityException) {
            if (history == null) throw e
            denied
        }
    }

    private suspend fun readRecords(range: HrRange, reader: HeartSource = source): List<HeartRecord> {
        val result = withTimeoutOrNull(readTimeoutMs) {
            val read = runCatching { reader.records(range) }
            currentCoroutineContext().ensureActive()
            read
        } ?: error("Heart rate read timed out")
        return result.getOrThrow()
    }

    /** "Remove" ([KhonDao.removeSessionHr]): the row becomes `off`, so no pass reads it and a running read cannot commit. */
    suspend fun removeHeartRate(sessionId: String): Boolean = dao.removeSessionHr(sessionId, zone, clocks.wallMs())

    /**
     * One pass over finished sessions: first every row that is not `off` and not for its session's range goes, checked
     * only in its delete with the zone read there; then each session whose range ended in the last 30 days and that
     * has no row or a `waiting` row is read.
     */
    internal suspend fun pass() {
        val sessions = dao.sessionsOnce().associateBy { it.id }
        for (row in dao.sessionHrOnce()) {
            if (row.state == HrState.OFF) continue
            beforeCleanup(row)
            dao.deleteStaleSessionHr(row, zone)
        }
        val rows = dao.sessionHrOnce().associateBy { it.sessionId }
        val now = clocks.wallMs()
        val zone = zone()
        sessions.values
            .filter { s -> hrWindow(s, zone)?.let { fillDue(it.toMs, now) } == true && rows[s.id].let { it == null || it.state == HrState.WAITING } }
            .sortedBy { it.startedAt }
            .forEach { read(it.id, Trigger.PASS) }
    }

    /**
     * One read of [sessionId] under the read lock and its commit ([KhonDao.commitSessionHr]); a failed read writes nothing.
     * A `filled` row of the band stays when the new read is not `filled`: a restored backup has no band values to read again.
     * When Health Connect failed, the band's values alone count only if they fill a session that has no `filled` row;
     * else the read failed: without Health Connect's answer a read never replaces a summary.
     */
    private suspend fun read(sessionId: String, trigger: Trigger): HrReread = readLock.withLock {
        val began = generation()
        val session = dao.session(sessionId) ?: return@withLock HrReread.NO_RANGE
        val currentZone = zone()
        val range = hrWindow(session, currentZone) ?: return@withLock HrReread.NO_RANGE
        val from = dao.sessionHr(sessionId)
        suspend fun isSwim(): Boolean {
            if (session.itemType != ItemType.CARDIO) return false
            val id = session.exerciseId ?: return false
            if (trigger == Trigger.PASS) return dao.exercise(id)?.modalityId == "swim"
            return id in dao.swimExerciseIds()
        }
        when (trigger) {
            Trigger.PASS -> if (from != null && from.state != HrState.WAITING || !fillDue(range.toMs, clocks.wallMs())) return@withLock HrReread.DROPPED
            Trigger.SWIM_REVIEW -> {
                if (range.toMs > clocks.wallMs() || !isSwim()) return@withLock HrReread.NO_RANGE
                when (hrFacts(session, from, currentZone)) {
                    HrFacts.Removed, is HrFacts.Filled -> return@withLock HrReread.DROPPED
                    else -> Unit
                }
            }
            Trigger.EXPLICIT -> Unit
        }
        var healthFailed = false
        val records = try {
            readRecords(range)
        } catch (e: CancellationException) {
            if (trigger == Trigger.EXPLICIT) throw e
            currentCoroutineContext().ensureActive()
            return@withLock HrReread.FAILED
        } catch (e: BandReadFailed) {
            return@withLock HrReread.BAND_FAILED
        } catch (e: HealthReadFailed) {
            healthFailed = true
            e.band
        } catch (e: Exception) {
            return@withLock HrReread.FAILED
        }
        val fresh = hrRow(sessionId, range, readHeart(records, range), clocks.wallMs(), from)
        if (healthFailed && (fresh.state != HrState.FILLED || from?.state == HrState.FILLED)) return@withLock HrReread.FAILED
        if (from?.state == HrState.FILLED && from.origin == BAND_ORIGIN && fresh.state != HrState.FILLED) return@withLock HrReread.DROPPED
        val row = if (trigger != Trigger.EXPLICIT && from != null &&
            from.fromMs == range.fromMs && from.toMs == range.toMs && from.samples.isNotEmpty() &&
            (session.itemType == ItemType.PROGRAM || isSwim()) &&
            (from.origin != fresh.origin || fresh.sampleCount < from.sampleCount ||
                !rowBuckets(fresh).toSet().containsAll(rowBuckets(from)))
        ) {
            when {
                fresh.state == HrState.FILLED -> fresh.keepEarlier(from)
                from.state == fresh.state -> return@withLock HrReread.DROPPED
                else -> from.copy(state = fresh.state, fetchedAt = fresh.fetchedAt)
            }
        } else fresh
        val target = session.takeIf { trigger == Trigger.SWIM_REVIEW }
        val wrote = try {
            dao.commitSessionHr(row, from, zone, target) { generation() == began }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withLock HrReread.FAILED
        }
        when {
            !wrote -> HrReread.DROPPED
            row.state == HrState.FILLED -> HrReread.FILLED
            row.state == HrState.WAITING -> HrReread.WAITING
            else -> HrReread.NONE
        }
    }
}
