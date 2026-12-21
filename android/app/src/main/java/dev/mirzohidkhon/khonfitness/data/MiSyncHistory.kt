package dev.mirzohidkhon.khonfitness.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val MINUTE = 60_000L

data class MiScan(
    val session: Session,
    val source: MiWorkout,
    val day: LocalDate,
    val minutes: List<Int>,
    val zone: ZoneId,
    val generation: Long,
) {
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()

    internal fun selected(values: Map<Int, Int>): MiWorkout? {
        if (values.isEmpty() || values.any { (minute, bpm) -> minute !in minutes || bpm !in BPM_MIN..BPM_MAX }) return null
        val points = values.toSortedMap().map { (minute, bpm) -> MiMinute(midnight + minute * MINUTE, bpm) }
        return source.copy(minutes = points)
    }
}

data class MiSyncWork(
    val providerIds: List<String>, val scans: List<MiScan>, val missingOffsets: List<Session> = emptyList(),
    val unverifiedTime: Boolean = false,
)

internal fun miSyncWork(
    sessions: List<Session>, swimIds: Set<String>, rows: List<SessionHr>, zone: ZoneId, now: Long, generation: Long,
    offsetMinutes: (Session) -> Int?,
): MiSyncWork {
    if (sessions.any { !it.finished }) return MiSyncWork(emptyList(), emptyList())
    val byId = rows.associateBy { it.sessionId }
    val claimed = rows.asSequence().filter { it.state != HrState.OFF }.flatMap { it.miFitness?.minutes.orEmpty() }
        .map { it.timeMs }.toHashSet()
    val ranges = sessions.mapNotNull { session ->
        val start = session.timedFrom ?: return@mapNotNull null
        val stop = session.timedTo ?: return@mapNotNull null
        if (stop <= start) return@mapNotNull null
        session.id to HrRange(start, stop)
    }.toMap()
    val provider = mutableListOf<String>()
    val scans = mutableListOf<MiScan>()
    val missingOffsets = mutableListOf<Session>()
    var unverifiedTime = false
    for (s in sessions.sortedByDescending { it.timedTo }) {
        val range = hrWindow(s, zone) ?: continue
        if (!fillDue(range.toMs, now) || requireNotNull(s.finishedAt) > now) continue
        val sport = when {
            s.itemType == ItemType.PROGRAM -> "gym"
            s.itemType == ItemType.CARDIO && s.exerciseId in swimIds -> "swim"
            else -> continue
        }
        val row = byId[s.id]
        if (row != null && (row.state !in setOf(HrState.WAITING, HrState.NONE) ||
                row.fromMs != range.fromMs || row.toMs != range.toMs)) continue
        if (row == null || spanMs(row.fetchedAt, now) !in 0 until FOREGROUND_GAP_MS) provider += s.id
        val bounds = HrRange(range.fromMs, minOf(range.toMs, ranges.getValue(s.id).toMs))
        if (bounds.fromMs < 0 || bounds.toMs > 253402300799000L) continue
        val start = Instant.ofEpochMilli(bounds.fromMs).atZone(zone)
        val end = Instant.ofEpochMilli(bounds.toMs - 1).atZone(zone)
        val offset = start.offset.totalSeconds / 60
        val previous = row?.miFitness
        if (previous != null && (previous.sport != sport || !previous.fits(s, range))) continue
        val recorded = offsetMinutes(s)
        if (previous == null && recorded == null) missingOffsets += s
        if (start.offset != end.offset || start.offset.totalSeconds % 60 != 0 ||
            (recorded ?: previous?.offsetMinutes) != offset || previous != null && previous.offsetMinutes != offset) {
            unverifiedTime = true
            continue
        }
        // Round both ends down for the second-precision interchange format. Test full minutes against the original clocks.
        val source = previous ?: MiWorkout(sport, bounds.fromMs / 1000 * 1000, bounds.toMs / 1000 * 1000, offset)
        val lower = maxOf(source.fromMs, bounds.fromMs)
        val upper = minOf(source.toMs, bounds.toMs)
        val others = ranges.filter { (id, other) -> id != s.id && other.fromMs < upper && other.toMs > lower }.values
        val slots = ((lower + MINUTE - 1) / MINUTE until upper / MINUTE).map { it * MINUTE }
            .filter { time -> time !in claimed && others.none { it.fromMs < time + MINUTE && it.toMs > time } }
        for ((day, times) in slots.groupBy { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }) {
            val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
            if (day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - midnight != DAY_MS) {
                unverifiedTime = true
                continue
            }
            val minutes = times.map { ((it - midnight) / MINUTE).toInt() }
            scans += MiScan(s, source, day, minutes, zone, generation)
        }
    }
    return MiSyncWork(provider, scans, missingOffsets, unverifiedTime)
}
