package dev.mirzohidkhon.khonfitness.data

import androidx.room.TypeConverter
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class MiMinute(val timeMs: Long, val bpm: Int)

@Serializable
data class MiWorkout(
    val sport: String,
    val fromMs: Long,
    val toMs: Long,
    val offsetMinutes: Int,
    val minutes: List<MiMinute> = emptyList(),
    val average: Int? = null,
    val maximum: Int? = null,
)

class MiWorkoutConverter {
    @TypeConverter fun encode(value: MiWorkout?): String? = value?.let { Json.encodeToString(it) }
    @TypeConverter fun decode(value: String?): MiWorkout? = value?.let { Json.decodeFromString<MiWorkout>(it) }
}

enum class MiMatchState { READY, NO_MATCH, AMBIGUOUS, REMOVED, ALREADY_SAVED, CONFLICT, OUTSIDE }

data class MiMatch(val session: Session?, val workout: MiWorkout, val state: MiMatchState, val omittedMinutes: Int = 0)

class MiPreview internal constructor(
    val items: List<MiMatch>,
    internal val input: List<MiWorkout>,
    internal val generation: Long,
    internal val zone: ZoneId,
    internal val previous: Map<String, SessionHr?>,
)

private const val MINUTE = 60_000L
private const val MAX_FILE_BYTES = 128 * 1024
private const val MAX_ROWS = 1024
private const val HEADER = "sport,start,end,minute,bpm,average,maximum"
private val DATE_TIME = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:[0-9]{2})?(Z|[+-][0-9]{2}:[0-9]{2})""")
private val CLOCK_MINUTE = Regex("""[0-9]{2}:[0-9]{2}""")

private fun MiWorkout.hasValidBounds() =
    fromMs >= 0 && toMs <= 253402300799000L && fromMs < toMs && offsetMinutes in -1080..1080 &&
        fromMs % 1000 == 0L && toMs % 1000 == 0L && when (sport) {
            "swim" -> toMs - fromMs in CARDIO_RANGE_MS
            "gym" -> toMs - fromMs in GYM_RANGE_MS
            else -> false
        }

private fun MiWorkout.valid(): Boolean {
    if (!hasValidBounds() || minutes.size > MAX_ROWS || (minutes.isEmpty() && average == null)) return false
    if (average == null && maximum != null) return false
    if (average != null && (average !in BPM_MIN..BPM_MAX || maximum == null || maximum !in average..BPM_MAX)) return false
    if (minutes.any { it.bpm !in BPM_MIN..BPM_MAX || it.timeMs % MINUTE != 0L || it.timeMs !in fromMs..toMs - MINUTE }) return false
    return minutes.zipWithNext().all { (a, b) -> a.timeMs < b.timeMs }
}

private fun InputStream.utf8(): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer, 0, minOf(buffer.size, MAX_FILE_BYTES + 1 - bytes.size()))
        if (n < 0) break
        require(n > 0 && bytes.size() + n <= MAX_FILE_BYTES)
        bytes.write(buffer, 0, n)
    }
    return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
}

private fun parseTime(text: String): OffsetDateTime {
    require(DATE_TIME.matches(text) && !text.endsWith("-00:00"))
    return OffsetDateTime.parse(text)
}

private fun bpm(text: String): Int {
    require(text.length in 2..3 && text.all { it in '0'..'9' })
    return text.toInt().also { require(it in BPM_MIN..BPM_MAX) }
}

private class MiRows(val workout: MiWorkout) {
    val minutes = sortedMapOf<Long, Int>()
    var summary: Pair<Int, Int>? = null

    fun addSummary(average: Int, maximum: Int) {
        val pair = average to maximum
        require(average <= maximum && (summary == null || summary == pair))
        summary = pair
    }

    fun build() = workout.copy(
        minutes = minutes.map { (time, value) -> MiMinute(time, value) },
        average = summary?.first, maximum = summary?.second,
    )
}

internal fun readMiFitnessCsv(input: InputStream): List<MiWorkout> {
    val lines = input.utf8().lineSequence().iterator()
    require(lines.hasNext() && lines.next() == HEADER)
    val groups = linkedMapOf<Pair<String, Long>, MiRows>()
    val owner = mutableMapOf<Long, MiRows>()
    var rows = 0
    for (line in lines) {
        if (line.isEmpty()) continue
        require(++rows <= MAX_ROWS && line.length <= 160)
        val fields = line.split(',')
        require(fields.size == 7)
        val start = parseTime(fields[1])
        val end = parseTime(fields[2])
        require(start.offset == end.offset)
        val workout = MiWorkout(fields[0], start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli(), start.offset.totalSeconds / 60)
        require(workout.hasValidBounds())
        val group = groups.getOrPut(workout.sport to workout.fromMs) { MiRows(workout) }
        require(group.workout == workout && groups.size <= 64)
        if (fields[3].isEmpty()) {
            require(fields[4].isEmpty())
            group.addSummary(bpm(fields[5]), bpm(fields[6]))
        } else {
            require(CLOCK_MINUTE.matches(fields[3]) && fields[5].isEmpty() && fields[6].isEmpty())
            val clock = LocalTime.parse(fields[3])
            val date = if (start.toLocalDate() != end.toLocalDate() && clock <= end.toLocalTime()) end.toLocalDate() else start.toLocalDate()
            val time = date.atTime(clock).toInstant(start.offset).toEpochMilli()
            val value = bpm(fields[4])
            require(owner.getOrPut(time) { group } === group && group.minutes.getOrPut(time) { value } == value)
        }
    }
    require(groups.isNotEmpty())
    return groups.values.map { it.build() }.sortedByDescending { it.fromMs }
}

private fun MiWorkout.matches(window: HrRange): Boolean {
    if (!hasValidBounds() || window.fromMs < 0 || window.fromMs >= window.toMs) return false
    val endTolerance = if (sport == "swim") MINUTE else 5 * MINUTE
    if (fromMs - window.fromMs !in -MINUTE..MINUTE || toMs - window.toMs !in -endTolerance..endTolerance) return false
    val overlap = minOf(toMs, window.toMs) - maxOf(fromMs, window.fromMs)
    return overlap * 10 >= maxOf(toMs - fromMs, window.lengthMs) * 9
}

private fun workoutBounds(session: Session, range: HrRange) =
    HrRange(range.fromMs, minOf(range.toMs, session.timedTo ?: range.toMs))

private fun MiWorkout.inside(bounds: HrRange) = minutes.filter {
    it.timeMs >= maxOf(fromMs, bounds.fromMs) && it.timeMs <= minOf(toMs, bounds.toMs) - MINUTE
}

internal fun MiWorkout.fits(session: Session, range: HrRange): Boolean {
    val correctKind = if (sport == "gym") session.itemType == ItemType.PROGRAM else session.itemType == ItemType.CARDIO
    val bounds = workoutBounds(session, range)
    return correctKind && valid() && matches(bounds) && inside(bounds).size == minutes.size
}

fun miFitnessOf(session: Session, facts: HrFacts): MiWorkout? {
    val row = when (facts) {
        is HrFacts.Filled -> facts.row
        is HrFacts.Waiting -> facts.row
        is HrFacts.None -> facts.row
        else -> return null
    }
    if (session.id != row.sessionId || row.state == HrState.OFF) return null
    return row.miFitness?.takeIf { it.fits(session, HrRange(row.fromMs, row.toMs)) }
}

private fun MiWorkout.extend(previous: MiWorkout): MiWorkout? {
    if (sport != previous.sport || fromMs != previous.fromMs || toMs != previous.toMs || offsetMinutes != previous.offsetMinutes) return null
    if (average != null && previous.average != null && (average != previous.average || maximum != previous.maximum)) return null
    val points = (previous.minutes + minutes).distinct().sortedBy { it.timeMs }
    return copy(minutes = points, average = average ?: previous.average, maximum = maximum ?: previous.maximum).takeIf { it.valid() }
}

internal fun planMiFitness(
    input: List<MiWorkout>, sessions: List<Session>, swimIds: Set<String>, saved: List<SessionHr>,
    zone: ZoneId, now: Long, generation: Long,
): MiPreview {
    val byId = saved.associateBy { it.sessionId }
    val owners = minuteOwners(saved)
    val overlaps = overlappingWorkouts(sessions)
    val candidates = sessions.mapNotNull { session ->
        val range = recoveryRange(session, zone, now) ?: return@mapNotNull null
        val type = when {
            session.itemType == ItemType.PROGRAM -> "gym"
            session.itemType == ItemType.CARDIO && session.exerciseId in swimIds -> "swim"
            else -> return@mapNotNull null
        }
        Triple(session, range, type)
    }
    val options = input.map { data ->
        candidates.filter { (session, range, type) ->
            type == data.sport && data.toMs <= now && data.matches(workoutBounds(session, range)) &&
                (session.timedFrom != null ||
                    (data.fromMs == range.fromMs / 1000 * 1000 && data.toMs == range.toMs / 1000 * 1000))
        }
    }
    val uses = options.flatten().groupingBy { it.first.id }.eachCount()
    val items = input.zip(options) { data, matches ->
        val target = matches.singleOrNull()
        if (target == null) return@zip MiMatch(null, data, if (matches.isEmpty()) MiMatchState.NO_MATCH else MiMatchState.AMBIGUOUS)
        val (session, range) = target
        val points = data.inside(workoutBounds(session, range))
        val kept = data.copy(minutes = points)
        val old = byId[session.id]
        val existing = old?.miFitness
        val proposal = if (existing == null) kept else kept.extend(existing)
        val state = when {
            uses[session.id] != 1 -> MiMatchState.AMBIGUOUS
            old?.state == HrState.OFF -> MiMatchState.REMOVED
            session.timedFrom == null && session.id in overlaps -> MiMatchState.AMBIGUOUS
            session.timedFrom == null && old != null -> MiMatchState.CONFLICT
            old != null && (old.fromMs != range.fromMs || old.toMs != range.toMs) -> MiMatchState.CONFLICT
            points.isEmpty() && (data.average == null || session.timedFrom == null) -> MiMatchState.OUTSIDE
            proposal == null || !proposal.fits(session, range) -> MiMatchState.CONFLICT
            proposal.claimedElsewhere(session.id, owners) -> MiMatchState.CONFLICT
            existing == proposal -> MiMatchState.ALREADY_SAVED
            else -> MiMatchState.READY
        }
        MiMatch(session, proposal ?: kept, state, data.minutes.size - points.size)
    }
    val previous = items.mapNotNull { it.session?.id }.associateWith { byId[it] }
    return MiPreview(items, input, generation, zone, previous)
}

internal fun SessionHr.validateSupplement(session: Session, swimIds: Set<String>): SessionHr {
    val data = miFitness ?: return this
    val range = HrRange(fromMs, toMs)
    return if (state != HrState.OFF && storedHrRange(session) == range &&
        (data.sport != "swim" || session.exerciseId in swimIds) && data.fits(session, range)
    ) this else copy(miFitness = null)
}

internal fun SessionHr.forCurrentSport(isSwim: Boolean): SessionHr =
    if (miFitness?.sport == "swim" && !isSwim) copy(miFitness = null) else this

private fun minuteOwners(rows: List<SessionHr>): Map<Long, Set<String>> {
    val result = mutableMapOf<Long, MutableSet<String>>()
    for (row in rows) {
        if (row.state == HrState.OFF) continue
        for (minute in row.miFitness?.minutes.orEmpty()) {
            result.getOrPut(minute.timeMs) { mutableSetOf() }.add(row.sessionId)
        }
    }
    return result
}

private fun MiWorkout.claimedElsewhere(id: String, owners: Map<Long, Set<String>>): Boolean =
    minutes.any { point -> owners[point.timeMs].orEmpty().any { it != id } }

internal fun withoutConflictingMinutes(incoming: List<SessionHr>, existing: List<SessionHr>): List<SessionHr> {
    if (incoming.none { it.miFitness != null }) return incoming
    val owners = minuteOwners(existing + incoming)
    return incoming.map { row ->
        val data = row.miFitness
        if (data == null || !data.claimedElsewhere(row.sessionId, owners)) row else {
            val kept = data.minutes.filter { owners[it.timeMs] == setOf(row.sessionId) }
            row.copy(miFitness = data.copy(minutes = kept).takeIf { it.valid() })
        }
    }
}
