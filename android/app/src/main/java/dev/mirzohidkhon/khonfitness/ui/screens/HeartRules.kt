package dev.mirzohidkhon.khonfitness.ui.screens

import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.ui.components.ChartPoint
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun shownAvgHr(s: Session, facts: HrFacts): Int? = s.avgHr ?: measuredAvgHr(facts)

fun measuredAvgHr(facts: HrFacts): Int? = (facts as? HrFacts.Filled)?.row?.avgHr

fun shownMaxHr(facts: HrFacts): Int? = (facts as? HrFacts.Filled)?.row?.maxHr

fun shownRoundHr(round: IntervalLog, facts: HrFacts): Int? = round.avgHr ?: roundAverage(facts, round)

fun factsById(sessions: List<Session>, rows: List<SessionHr>, zone: ZoneId): Map<String, HrFacts> {
    val byId = rows.associateBy { it.sessionId }
    return sessions.associate { it.id to hrFacts(it, byId[it.id], zone) }
}

fun rowOf(rows: List<SessionHr>, sessionId: String): SessionHr? = rows.find { it.sessionId == sessionId }

fun avgHrPoints(sessions: List<Session>, facts: Map<String, HrFacts>): List<ChartPoint> =
    sessions.mapNotNull { s -> shownAvgHr(s, facts.getValue(s.id))?.let { ChartPoint(s.date.toDate(), it.toDouble()) } }

fun workHrPoints(sessions: List<Session>, rounds: List<IntervalLog>, facts: Map<String, HrFacts>): List<ChartPoint> =
    sessions.mapNotNull { s ->
        rounds.filter { it.sessionId == s.id }.mapNotNull { shownRoundHr(it, facts.getValue(s.id)) }.takeIf { it.isNotEmpty() }
            ?.let { ChartPoint(s.date.toDate(), it.average()) }
    }

const val AVG_HR_CHART = "Average heart rate"

fun cardioHrCharts(sessions: List<Session>, intervalSessions: List<Session>, rounds: List<IntervalLog>, facts: Map<String, HrFacts>): List<Pair<String, List<ChartPoint>>> =
    listOf(AVG_HR_CHART to avgHrPoints(sessions, facts), "Heart rate in work intervals" to workHrPoints(intervalSessions, rounds, facts))
        .filter { it.second.isNotEmpty() }

private fun avgMax(avg: Int?, max: Int?): String? =
    listOfNotNull(avg?.let { "avg $it" }, max?.let { "max $it" }).joinToString(" · ").ifEmpty { null }

fun hrLine(s: Session, facts: HrFacts): String? = avgMax(shownAvgHr(s, facts), shownMaxHr(facts))?.let { "$it bpm" }

private fun spokenAvgMax(avg: Int?, max: Int?): String? {
    val words = listOfNotNull(avg?.let { "average $it" }, max?.let { "maximum $it" })
    return if (words.isEmpty()) null else words.joinToString(", ") + " beats per minute"
}

fun hrSpoken(s: Session, facts: HrFacts): String? = spokenAvgMax(shownAvgHr(s, facts), shownMaxHr(facts))

private val HrFacts.incompleteRow: SessionHr?
    get() = when (this) {
        is HrFacts.Waiting -> row
        is HrFacts.None -> row
        else -> null
    }

private fun incompleteLabel(session: Session, facts: HrFacts, row: SessionHr): String {
    if (row.sampleCount > 0) return "Partial data"
    val imported = miFitnessOf(session, facts) ?: return "No readings"
    return when (val count = imported.minutes.size) {
        0 -> "Mi Fitness summary"
        1 -> "1 reading"
        else -> "$count readings"
    }
}

private fun incompleteHint(row: SessionHr): String {
    val reason = if (row.sampleCount > 0) {
        "A summary needs at least $COMPLETE_INSTANTS readings from one source spanning at least half the time range."
    } else {
        "No usable readings matched this time range."
    }
    return "$reason Sync your band, then tap Read again."
}

fun hrStateText(s: Session, facts: HrFacts): String = when (facts) {
    is HrFacts.Filled -> avgMax(facts.row.avgHr, facts.row.maxHr) ?: "No data"
    is HrFacts.Waiting -> incompleteLabel(s, facts, facts.row)
    is HrFacts.None -> incompleteLabel(s, facts, facts.row)
    HrFacts.Removed -> "Removed"
    HrFacts.NotRead -> "Not read"
    HrFacts.NoRange -> "No time range"
}

fun hrStateSpoken(s: Session, facts: HrFacts): String =
    if (facts is HrFacts.Filled) spokenAvgMax(facts.row.avgHr, facts.row.maxHr) ?: "No data" else hrStateText(s, facts)

internal fun Session.isGymOrSwim(swimIds: Set<String>): Boolean =
    itemType == ItemType.PROGRAM || (itemType == ItemType.CARDIO && exerciseId in swimIds)

fun hrDataSessions(
    sessions: List<Session>, today: LocalDate, swimIds: Set<String> = emptySet(), hasImport: (Session) -> Boolean = { false },
): List<Session> {
    val from = today.minusDays(30).iso()
    val to = today.iso()
    return sessions.filter { it.finished && it.date <= to && (it.date >= from || it.isGymOrSwim(swimIds) || hasImport(it)) }
        .sortedWith(compareByDescending<Session> { it.date }.thenByDescending { it.startedAt })
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

fun clockTime(ms: Long, zone: ZoneId): String = Instant.ofEpochMilli(ms).atZone(zone).format(CLOCK)

fun clockRange(from: Long, to: Long, zone: ZoneId): String = "${clockTime(from, zone)} to ${clockTime(to, zone)}"

fun gapText(sec: Int): String = when {
    sec < 60 -> "$sec s"
    sec % 60 == 0 -> "${sec / 60} min"
    else -> "${sec / 60} min ${sec % 60} s"
}

fun hrFactRows(s: Session, facts: HrFacts, rounds: List<IntervalLog>, zone: ZoneId, appLabel: (String) -> String): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    hrWindow(s, zone)?.let { rows += "Time range" to clockRange(it.fromMs, it.toMs, zone) }
    val row = (facts as? HrFacts.Filled)?.row ?: facts.incompleteRow
    if (facts !is HrFacts.Filled && (row?.sampleCount != 0 || miFitnessOf(s, facts) == null)) {
        rows += "Heart rate" to hrStateText(s, facts)
    }
    if (row != null) {
        if (row.rawCount > 0) rows += "Readings" to "${row.rawCount} read · ${row.sampleCount} used"
        row.firstMs?.let { rows += "First reading" to clockTime(it, zone) }
        row.lastMs?.let { rows += "Last reading" to clockTime(it, zone) }
        row.maxGapSec?.takeIf { row.sampleCount >= 2 }?.let { rows += "Longest gap" to gapText(it) }
    }
    rounds.sortedBy { it.index }.forEachIndexed { i, r -> roundAverage(facts, r)?.let { rows += "Round ${i + 1}" to "$it bpm" } }
    if (row != null) {
        row.origin?.let { rows += "Source" to appLabel(it) }
        val others = row.origins.split(",").filter { it.isNotBlank() && it != row.origin }
        if (others.isNotEmpty()) rows += "Also seen" to others.joinToString(", ") { appLabel(it) }
    }
    measuredAvgHr(facts)?.let { rows += "Average" to "$it bpm" }
    shownMaxHr(facts)?.let { rows += "Maximum" to "$it bpm" }
    return rows
}

private val BUCKET_TIME = DateTimeFormatter.ofPattern("HH:mm:ss")

data class EarlierReading(val timeMs: Long, val bpm: Int, val source: String) {
    fun timeIn(zone: ZoneId): String = Instant.ofEpochMilli(timeMs).atZone(zone).format(BUCKET_TIME)
}

private fun earlierReadings(facts: HrFacts, appLabel: (String) -> String): List<EarlierReading> {
    val row = (facts as? HrFacts.Filled)?.row ?: facts.incompleteRow ?: return emptyList()
    return row.earlier.orEmpty().flatMap { recording ->
        val source = recording.origin?.takeIf { it.isNotBlank() }?.let(appLabel) ?: "Unknown source"
        parseSamples(recording.samples).orEmpty().map { sample ->
            EarlierReading(row.fromMs + sample.offsetSec * 1000L, sample.bpm, source)
        }
    }.sortedBy { it.timeMs }
}

data class HrSheet(
    val facts: List<Pair<String, String>>,
    val reread: Boolean,
    val remove: Boolean,
    val useRange: HrRange?,
    val miFitness: MiWorkout?,
    val earlier: List<EarlierReading>,
    val line: String?,
)

fun hrSheet(
    s: Session, row: SessionHr?, rounds: List<IntervalLog>, zone: ZoneId, failed: Boolean, bandFailed: Boolean = false,
    appLabel: (String) -> String,
): HrSheet {
    val facts = hrFacts(s, row, zone)
    val bounds = confirmableBounds(s, zone)
    val imported = miFitnessOf(s, facts)
    return HrSheet(
        facts = hrFactRows(s, facts, rounds, zone, appLabel) + listOfNotNull(bounds?.let { "Workout" to clockRange(it.fromMs, it.toMs, zone) }),
        reread = facts != HrFacts.NoRange,
        remove = row != null && row.state != HrState.OFF,
        useRange = bounds,
        miFitness = imported,
        earlier = earlierReadings(facts, appLabel),
        line = when {
            bandFailed -> "Khon could not read its stored band heart rate"
            failed -> "Health Connect did not answer"
            imported != null -> null
            else -> facts.incompleteRow?.let(::incompleteHint)
        },
    )
}
