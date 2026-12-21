package dev.mirzohidkhon.khonfitness.data

import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class MiFitnessFileTest {
    private val header = "sport,start,end,minute,bpm,average,maximum"
    private val start = "2024-03-02T10:00:30+05:00"
    private val end = "2024-03-02T10:40:30+05:00"
    private val window = "swim,$start,$end,"
    private val record = "${window}10:04,135,,"
    private val day = LocalDate.parse("2024-03-02")
    private val from = at(10, 0, day, 30)
    private val to = at(10, 40, day, 30)
    private val swim = Session("pool", day.iso(), from, to + MIN, ItemType.CARDIO, exerciseId = "water",
        timedFrom = from, timedTo = to)
    private val gym = swim.copy(id = "gym", itemType = ItemType.PROGRAM, exerciseId = null)
    private val sample = MiWorkout("swim", from, to, 300, listOf(MiMinute(at(10, 4, day), 135)))
    private fun read(vararg records: String) =
        readMiFitnessCsv((listOf(header) + records).joinToString("\n").byteInputStream())

    private fun plan(input: List<MiWorkout>, sessions: List<Session>, time: Long = to + DAY_MS): List<MiMatch> =
        planMiFitness(input, sessions, setOf("water"), emptyList(), TEST_ZONE, time, 1).items

    private fun match(workout: MiWorkout = sample, target: Session = swim) = plan(listOf(workout), listOf(target)).single()

    @Test fun parseOnlyClockMinutesAndSummaries() {
        val text = "\uFEFF$header\r\n$record\r\n${window}10:01,30,,\r\n${window}10:39,230,,\r\n$record\r\n${window},,138,188\r\n"
        val parsed = readMiFitnessCsv(text.byteInputStream()).single()
        assertEquals(300, parsed.offsetMinutes)
        assertEquals(from, parsed.fromMs)
        assertEquals(to, parsed.toMs)
        assertEquals(listOf(30, 135, 230), parsed.minutes.map { it.bpm })
        assertEquals(listOf(1, 4, 39).map { at(10, it, day) }, parsed.minutes.map { it.timeMs })
        assertEquals(138, parsed.average)
        assertEquals(188, parsed.maximum)
        assertEquals(read(record, "${window}10:01,88,,"), read("${window}10:01,88,,", record, record))
        assertEquals(sample, read(record).single())
    }

    @Test fun rejectsInvalidFilesAtTheBoundary() {
        val cases = listOf(
            "", "sport,start\n$record", header, "$header\n$record,", "$header\n$record\nincorrect",
            "$header\n" + "$record\n".repeat(1025), "$header\n" + "\n".repeat(128 * 1024),
            "$header\n" + (0..64).joinToString("\n") { n ->
                record.replace("2024-03-02", day.plusDays(n.toLong()).toString())
            },
        )
        cases.forEachIndexed { i, input ->
            assertThrows("case $i", Exception::class.java) { readMiFitnessCsv(input.byteInputStream()) }
        }
        val malformed = "$header\n$record".toByteArray() + byteArrayOf(0xc3.toByte(), 0x28)
        assertThrows(Exception::class.java) { readMiFitnessCsv(ByteArrayInputStream(malformed)) }
    }

    @Test fun rejectsBadTimeValuesAndConflictingRecords() {
        val invalid = listOf(
            record.replace("swim", "run"), record.replace("swim", "Swim"), record.replace("-03-02", "-02-31"),
            record.replace("+05:00", ""), record.replace("+05:00", "-00:00"), record.replace("+05:00", "+23:00"),
            record.replace(end, end.replace("+05:00", "+04:00")), record.replace(end, start),
            record.replace(start, end.replace("40:30", "41:30")), record.replace("10:00:30", "10:00:30.4"),
            record.replace("10:04,", "10:04:01,"), record.replace("10:04,", "24:00,"), record.replace("10:04,", "9:01,"),
            record.replace("10:04,", "10:60,"), record.replace("135", "29"), record.replace("135", "231"),
            record.replace("135", "+90"), record.replace("135", "1.0"), record.replace("135", "1e2"),
            record.dropLast(1), record.replace("135,,", "135,111,188"), "${window},,,", "${window},,149,",
            "${window},,,151", "${window},,151,149", "${window},,90,231", "${window},,29,91",
            "$record\n${window}10:04,136,,", "$record\n" + record.replace("10:40:30", "10:41:30"),
            "${window},,125,180\n${window},,125,181",
            "$record\nswim,2024-03-02T05:00:30Z,2024-03-02T05:40:30Z,05:04,136,,",
            "$record\nswim,2024-03-02T05:01:30Z,2024-03-02T05:40:30Z,05:04,136,,",
        )
        invalid.forEachIndexed { i, input -> assertThrows("case $i", Exception::class.java) { read(input) } }
    }

    @Test fun crossMidnightUsesTheOffsetAndDateInTheFile() {
        val night = "swim,2024-03-01T23:55:32-03:30,2024-03-02T00:12:00-03:30,"
        val parsed = read("${night}00:03,88,,", "${night}23:58,87,,").single()
        assertEquals(-210, parsed.offsetMinutes)
        assertEquals(listOf(at(8, 28, day), at(8, 33, day)), parsed.minutes.map { it.timeMs })
        val session = swim.copy(startedAt = parsed.fromMs, timedFrom = parsed.fromMs, timedTo = parsed.toMs, finishedAt = parsed.toMs)
        assertEquals(MiMatchState.READY, match(parsed, session).state)
    }

    @Test fun requiresBothIntervalsToEncloseEachWholeMinute() {
        val rows = listOf(0, 1, 2, 3, 4).map { MiMinute(at(10, it, day), 120) }
        val workout = sample.copy(toMs = from + 3 * MIN, minutes = rows)
        val session = swim.copy(timedTo = workout.toMs, finishedAt = workout.toMs + MIN)
        val accepted = match(workout, session)
        assertEquals(MiMatchState.READY, accepted.state)
        assertEquals(rows.slice(1..2), accepted.workout.minutes)
        assertEquals(3, accepted.omittedMinutes)
        assertEquals(MiMatchState.OUTSIDE, match(workout.copy(minutes = listOf(rows[0], rows[3])), session).state)
        val shorter = sample.copy(minutes = listOf(MiMinute(at(10, 1, day), 85), MiMinute(at(10, 39, day), 94)))
        assertEquals(MiMatchState.OUTSIDE, match(shorter, swim.copy(timedFrom = from + MIN, timedTo = to - MIN)).state)
        assertEquals(MiMatchState.OUTSIDE, match(shorter.copy(fromMs = from + MIN, toMs = to - MIN)).state)
    }

    @Test fun checksEachClockAgainstTheActualWorkoutAndRequiresStrongOverlap() {
        fun assertMatch(expected: Boolean, data: MiWorkout, session: Session) {
            assertEquals(if (expected) MiMatchState.READY else MiMatchState.NO_MATCH, match(data, session).state)
        }
        val summary = MiWorkout("gym", from, to + 30 * MIN, 300, average = 124, maximum = 165)
        val strength = gym.copy(timedTo = summary.toMs, finishedAt = summary.toMs)
        for (sign in listOf(-1, 1)) {
            for (delta in listOf(60_000L, 61_000L)) {
                assertMatch(delta == MIN, sample.copy(fromMs = from + sign * delta), swim)
                assertMatch(delta == MIN, sample.copy(toMs = to + sign * delta), swim)
                assertMatch(delta == MIN, summary.copy(fromMs = from + sign * delta), strength)
            }
            for (delta in listOf(300_000L, 301_000L)) {
                assertMatch(delta == 5 * MIN, summary.copy(toMs = summary.toMs + sign * delta), strength)
            }
        }
        assertMatch(false, sample.copy(toMs = to + 2 * MIN), swim)
        assertMatch(false, summary.copy(toMs = from + 15 * MIN), gym.copy(timedTo = from + 10 * MIN))
        assertMatch(true, summary.copy(toMs = from + 50 * MIN), gym.copy(timedTo = from + 45 * MIN, finishedAt = from + 45 * MIN))
        assertMatch(false, summary.copy(toMs = from + 50 * MIN), gym.copy(timedTo = from + 45 * MIN - 1000, finishedAt = from + 45 * MIN))
    }

    @Test fun neverAssignsOneSourceToTwoSessionsOrTwoSourcesToOneSession() {
        val missing = listOf(gym, swim.copy(exerciseId = "other"), swim.copy(finishedAt = null), swim.copy(timedTo = null),
            swim.copy(date = day.minusDays(2).iso()), swim.copy(timedFrom = from + DAY_MS))
        missing.forEach { assertEquals(MiMatchState.NO_MATCH, match(sample, it).state) }
        assertEquals(MiMatchState.NO_MATCH, plan(listOf(sample), listOf(swim), to - 1).single().state)
        val ambiguous = plan(listOf(sample), listOf(swim, swim.copy(id = "pool2"))).single()
        assertNull(ambiguous.session)
        assertEquals(MiMatchState.AMBIGUOUS, ambiguous.state)
        val two = plan(listOf(sample, sample.copy(fromMs = sample.fromMs + 1000)), listOf(swim))
        assertEquals(listOf(MiMatchState.AMBIGUOUS, MiMatchState.AMBIGUOUS), two.map { it.state })
    }

    @Test fun restoreKeepsUtcFilesWhenTheSessionStartsOnAnotherLocalDay() {
        val local = at(2, 30, day)
        val session = swim.copy(startedAt = local, timedFrom = local, timedTo = local + 40 * MIN, finishedAt = local + 40 * MIN)
        val data = read("swim,2024-03-01T21:30:00Z,2024-03-01T22:10:00Z,21:49,98,,").single()
        val item = match(data, session)
        assertEquals(MiMatchState.READY, item.state)
        val range = hrWindow(session, TEST_ZONE)!!
        assertNull(hrWindow(session, ZoneOffset.UTC))
        val row = SessionHr(session.id, range.fromMs, range.toMs, HrState.NONE, fetchedAt = to, miFitness = item.workout)
        assertEquals(row, row.validateSupplement(session, setOf("water")))
    }
}
