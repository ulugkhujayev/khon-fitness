package dev.mirzohidkhon.khonfitness.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/** The origin of the band's stored values in a heart rate read. */
const val BAND_ORIGIN = "dev.mirzohidkhon.khonfitness.band"

/** Where the timer puts each band value it receives; [record] never blocks and never throws. */
fun interface BandHrSink {
    fun record(sessionId: String, timeMs: Long, bpm: Int)
}

/**
 * The one writer of `band_hr` in the process. [record] queues the value; one consumer on [scope] writes the queue in
 * order ([KhonDao.recordBandHr]), so the first value received at a time is the one stored. A write that throws, a
 * cancellation of that write included, is dropped and the consumer goes on; only the cancellation of the consumer's
 * own job ends it. A Replace import and a reset call [drained] before their transaction, after the timer run has
 * stopped its link.
 */
class BandHrWriter(private val dao: KhonDao, scope: CoroutineScope) : BandHrSink {
    private sealed interface Item
    private class Value(val sessionId: String, val timeMs: Long, val bpm: Int) : Item
    private class Mark(val done: CompletableDeferred<Unit>) : Item

    private val queue = Channel<Item>(Channel.UNLIMITED)

    /** Runs before each value's write; a test holds the consumer here. */
    internal var beforeWrite: suspend () -> Unit = {}

    private val worker: Job = scope.launch {
        for (item in queue) when (item) {
            is Mark -> item.done.complete(Unit)
            is Value -> try {
                beforeWrite()
                dao.recordBandHr(item.sessionId, item.timeMs, item.bpm)
            } catch (e: CancellationException) {
                if (!isActive) throw e
            } catch (e: Exception) {
                Unit
            }
        }
    }

    init {
        worker.invokeOnCompletion { release() }
    }

    /** The consumer ended: no item is taken any more, and every waiting [drained] returns. */
    private fun release() {
        queue.close()
        while (true) {
            val item = queue.tryReceive().getOrNull() ?: break
            if (item is Mark) item.done.complete(Unit)
        }
    }

    override fun record(sessionId: String, timeMs: Long, bpm: Int) {
        runCatching { queue.trySend(Value(sessionId, timeMs, bpm)) }
    }

    /**
     * Returns when every value recorded before the call is written or dropped, or when the consumer ends, whichever
     * comes first: a mark the consumer took but never completed does not hold it.
     */
    suspend fun drained() {
        val mark = Mark(CompletableDeferred())
        if (queue.trySend(mark).isFailure) return
        select<Unit> {
            mark.done.onAwait {}
            worker.onJoin {}
        }
    }
}

/** The stored band values could not be read: the read fails without asking Health Connect's answer. */
class BandReadFailed(cause: Exception) : Exception("band values could not be read", cause)

/**
 * The stored band values whose time is in the range, of any session, as one record of [BAND_ORIGIN] ordered by time
 * then session id; no record when there is none. It reads after every value received before the read is written.
 */
class BandHeartSource(private val dao: KhonDao, private val writer: BandHrWriter) : HeartSource {
    override suspend fun records(range: HrRange): List<HeartRecord> {
        writer.drained()
        val rows = dao.bandHrIn(range.fromMs, range.toMs)
        return if (rows.isEmpty()) emptyList() else listOf(HeartRecord(BAND_ORIGIN, rows.map { HeartPoint(it.timeMs, it.bpm) }))
    }
}

/** Health Connect could not be read and the band has values in the range: [band] holds them. */
class HealthReadFailed(val band: List<HeartRecord>, cause: Exception) : Exception("Health Connect could not be read", cause)

/**
 * The band's records plus Health Connect's. A cancellation propagates. A failed band read throws [BandReadFailed]. A
 * failed Health Connect read throws [HealthReadFailed] with the band's records when there are any, else that same
 * exception.
 */
class CombinedHeartSource(private val health: HeartSource, private val band: HeartSource) : HeartSource {
    override suspend fun records(range: HrRange): List<HeartRecord> {
        val fromBand = try {
            band.records(range)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BandReadFailed(e)
        }
        val fromHealth = try {
            health.records(range)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (fromBand.isEmpty()) throw e
            throw HealthReadFailed(fromBand, e)
        }
        return fromBand + fromHealth
    }
}
