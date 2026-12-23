package dev.mirzohidkhon.khonfitness.data

import java.time.ZoneId

internal enum class HistoryAccess { UNAVAILABLE, REQUESTABLE, GRANTED }

internal interface OlderHeartSource : HeartSource {
    suspend fun access(): HistoryAccess

    suspend fun records(range: HrRange, beforePage: suspend () -> Unit): List<HeartRecord> {
        beforePage()
        return records(range)
    }
}

@ConsistentCopyVisibility
data class HeartRecoveryWorkout internal constructor(
    val session: Session,
    val range: HrRange,
    internal val previous: SessionHr?,
) {
    internal val sampleRange: HrRange
        get() = HrRange(range.fromMs, minOf(session.timedTo ?: range.toMs, range.toMs))
}

class HeartRecoveryPlan internal constructor(
    val workouts: List<HeartRecoveryWorkout>,
    val zone: ZoneId,
    internal val generation: Long,
    private val previewMs: Long,
) {
    internal fun olderOnly(): HeartRecoveryPlan {
        val older = workouts.filter {
            spanMs(it.sampleRange.toMs, previewMs) > FILL_AGE_MS && it.previous?.miFitness?.minutes.isNullOrEmpty()
        }
        return HeartRecoveryPlan(older, zone, generation, previewMs)
    }
}

data class HeartRecoveryResult(val saved: Int, val failed: Int, val changed: Int)

internal fun recoveryRange(session: Session, zone: ZoneId, now: Long): HrRange? {
    if ((session.finishedAt ?: return null) > now) return null
    val range = hrWindow(session, zone) ?: confirmableBounds(session, zone) ?: return null
    return range.takeIf { it.fromMs >= 0 && it.toMs <= now }
}

internal fun overlappingWorkouts(sessions: List<Session>): Set<String> {
    val spans = sessions.mapNotNull { session ->
        val range = when {
            session.timedFrom != null && session.timedTo != null && session.timedFrom < session.timedTo ->
                HrRange(session.timedFrom, session.timedTo)
            session.finishedAt != null && session.startedAt < session.finishedAt ->
                HrRange(session.startedAt, session.finishedAt)
            else -> return@mapNotNull null
        }
        session.id to range
    }.sortedBy { it.second.fromMs }
    val conflicts = mutableSetOf<String>()
    var longest: Pair<String, HrRange>? = null
    for (span in spans) {
        val prior = longest
        if (prior != null && span.second.fromMs < prior.second.toMs) {
            conflicts += span.first
            conflicts += prior.first
        }
        if (prior == null || span.second.toMs > prior.second.toMs) longest = span
    }
    return conflicts
}

internal fun recoveryPlan(
    sessions: List<Session>, rows: List<SessionHr>, swims: Set<String>, zone: ZoneId, now: Long, generation: Long,
): HeartRecoveryPlan {
    val byId = rows.associateBy { it.sessionId }
    val overlaps = overlappingWorkouts(sessions)
    val entries = sessions.mapNotNull { session ->
        if (session.id in overlaps) return@mapNotNull null
        if (session.itemType != ItemType.PROGRAM &&
            (session.itemType != ItemType.CARDIO || session.exerciseId !in swims)) return@mapNotNull null
        val range = recoveryRange(session, zone, now) ?: return@mapNotNull null
        val row = byId[session.id]
        if (row != null && (session.timedFrom == null || row.fromMs != range.fromMs || row.toMs != range.toMs ||
                row.state != HrState.NONE && row.state != HrState.WAITING || row.samples.isNotEmpty() || row.sampleCount != 0 ||
                row.avgHr != null || row.maxHr != null || !row.earlier.isNullOrEmpty())) return@mapNotNull null
        HeartRecoveryWorkout(session, range, row)
    }.sortedByDescending { it.range.fromMs }
    return HeartRecoveryPlan(entries, zone, generation, now)
}

internal suspend fun KhonDao.historyReading(
    workout: HeartRecoveryWorkout, records: List<HeartRecord>, now: Long,
): SessionHr? {
    val session = workout.session
    val range = workout.range
    val until = workout.sampleRange.toMs
    val ownBand = if (records.any { it.origin == BAND_ORIGIN }) {
        bandHrIn(range.fromMs, until).filter { it.sessionId == session.id }.map { HeartPoint(it.timeMs, it.bpm) }.toSet()
    } else emptySet()
    val filtered = records.map { record ->
        record.copy(samples = record.samples.filter {
            it.timeMs < until && (record.origin != BAND_ORIGIN || it in ownBand)
        })
    }
    val reading = readHeart(filtered, range)
    if (reading.sampleCount == 0) return null
    return hrRow(session.id, range, reading, now, workout.previous)
}
