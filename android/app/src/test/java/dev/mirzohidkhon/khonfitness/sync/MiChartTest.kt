package dev.mirzohidkhon.khonfitness.sync

import dev.mirzohidkhon.khonfitness.data.*
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MiChartTest {
    private val date = LocalDate.of(2025, 4, 18)
    private val header = listOf(
        MiLabel("Heart rate", 406, 121, 675, 202), MiLabel("04/18/2025", 399, 202, 639, 263),
        MiLabel("Latest", 175, 329, 293, 386), MiLabel("Week", 489, 329, 591, 386),
        MiLabel("M", 828, 329, 865, 386), MiLabel("Daily summary", 204, 1480, 522, 1545),
        MiLabel("118 BPM", 510, 1641, 980, 1738),
    )
    private val axes = listOf("00:00", "06:00", "12:00", "18:00", "24:00").mapIndexed { n, s ->
        val left = 72 + (777 * n / 4)
        MiLabel(s, left, 1345, left + 75, 1386)
    }
    private val chart = MiScreen(9, 1080, 2340, header + axes)
    private val home = MiScreen(6, 1080, 2340, listOf(
        MiLabel("Health", 78, 165, 356, 294), MiLabel("Stats", 240, 354, 840, 1045),
        MiLabel("Workout", 343, 2217, 467, 2261)))
    private val tile = home.copy(labels = home.labels.drop(1) + listOf(
        MiLabel("Heart rate", 612, 527, 1002, 595), MiLabel("Heart tile", 570, 389, 1044, 1049)))
    private val history = MiScreen(10, 1080, 2340, listOf(
        MiLabel("History", 84, 330, 1080, 451), MiLabel("04/19/2025", 87, 463, 315, 520),
        MiLabel("Today", 114, 622, 211, 670), MiLabel("Day", 384, 622, 445, 670),
        MiLabel("Week", 622, 622, 710, 670), MiLabel("Month", 866, 622, 970, 670),
        MiLabel("MON", 36, 721, 118, 770), MiLabel("SUN", 968, 721, 1038, 770),
        MiLabel("Apr", 60, 905, 1080, 1002), MiLabel("18", 659, 1364, 717, 1432)))
    private val from = at(9, 57, date)
    private val to = from + 33 * MIN
    private val workout = Session("work", date.iso(), from, to, ItemType.PROGRAM, timedFrom = from, timedTo = to)
    private val target = miSyncWork(listOf(workout), emptySet(), emptyList(), TEST_ZONE, to + MIN, 0) { 300 }.scans.single()
    private val other = chart.copy(labels = chart.labels.map { if (it.text == "04/18/2025") it.copy(text = "04/19/2025") else it })

    private fun selection(time: String = "10:00", bpm: Int = 122) = chart.copy(labels = chart.labels + listOf(
        MiLabel("$bpm BPM", 324, 666, 529, 566, false), MiLabel(time, 324, 666, 529, 627, false)))

    @Test fun dayChartNeedsAllFiveAxisLabelsAndARealCalendarDate() {
        val plot = requireNotNull(chart.plot())
        assertEquals(date, plot.date)
        assertEquals(427, plot.x(600))
        assertTrue(plot.y in 800..1040)
        for (missing in listOf("Latest", "Heart rate", "Daily summary", "04/18/2025") + axes.map { it.text }) {
            assertNull(missing, chart.copy(labels = chart.labels.filterNot { it.text == missing }).plot())
        }
        assertNull(chart.copy(labels = chart.labels + history.labels).plot())
        assertNull(chart.copy(labels = chart.labels.map { if (it.text == "04/18/2025") it.copy(text = "02/29/2025") else it }).plot())
        assertNull(chart.copy(labels = chart.labels.map { if (it.text == "12:00") it.copy(left = 230) else it }).plot())
    }

    @Test fun onlyAnExactTooltipCountsIncludingTheKnownInvertedBounds() {
        val plot = requireNotNull(chart.plot())
        assertEquals(MiTip(600, 122), selection().selection(plot).tip)
        val latest = chart.copy(labels = chart.labels + listOf(
            MiLabel("122 BPM", 72, 450, 1008, 576), MiLabel("04/18 10:00", 72, 588, 1008, 641)))
        assertNull(latest.selection(plot).tip)
        for (bpm in listOf(29, 231)) assertNull(selection(bpm = bpm).selection(plot).tip)
        assertNull(selection("10:67").selection(plot).tip)
        assertNull(selection("16:43").selection(plot).tip)
        assertNull(selection().copy(labels = selection().labels + MiLabel("111 BPM", 323, 666, 529, 566)).selection(plot).tip)
        assertNull(selection().copy(labels = selection().labels.map { it.copy(visible = false, bottom = it.top + 50) }).selection(plot).tip)
    }

    @Test fun navigationOnlyUsesTheHealthTileDateAndCorrectCalendarCell() {
        assertTrue(home.homeAction()!!.swipe)
        assertEquals(MiTouch(807, 561), tile.homeAction())
        assertNull(tile.copy(labels = tile.labels.filterNot { it.text == "Heart tile" }).homeAction())
        assertEquals(MiTouch(688, 1398), history.calendarAction(date))
        assertEquals(MiTouch(519, 232), other.plot()?.dateTap)
        assertNull(chart.calendarAction(date))
        assertNull(history.homeAction())
    }

    private class Screen(
        var current: MiScreen?, private val unselected: MiScreen? = null, val respond: (MiTouch) -> MiScreen?,
    ) : MiPort {
        val gestures = mutableListOf<MiTouch>()
        var inspect: (() -> Unit)? = null
        override fun screen(): MiScreen? {
            inspect?.invoke()
            return current
        }
        override suspend fun gesture(expected: MiScreen, touch: MiTouch): Boolean {
            if (current != expected) return false
            val clear = unselected != null && current != unselected && touch == gestures.lastOrNull()
            gestures += touch
            current = if (clear) unselected else respond(touch)
            return true
        }
    }

    @Test fun automaticLaunchFindsTheDayAndCommitsOnlyConfirmedSelections() = runBlocking {
        val plot = requireNotNull(chart.plot())
        var page = 0
        val phone = Screen(null, chart) { touch ->
            when (page++) {
                0 -> tile
                1 -> other
                2 -> history
                3 -> chart
                else -> when (touch.x) {
                    plot.x(600) -> selection()
                    plot.x(610) -> selection("10:10")
                    plot.x(615) -> selection("10:58")
                    plot.x(620) -> selection("10:20", 133)
                    else -> chart
                }
            }
        }
        var launches = 0
        var saved: Map<Int, Int>? = null
        val result = MiChartRun(phone) {}.read(target, { launches++; phone.current = home; true }, { true }) {
            saved = it
            it.size
        }
        assertEquals(MiResult(MiSyncStatus.SAVED, 3), result)
        assertEquals(mapOf(600 to 122, 610 to 122, 620 to 133), saved)
        assertEquals(1, launches)
        assertEquals(listOf(home.homeAction(), tile.homeAction(), other.plot()!!.dateTap, history.calendarAction(date)),
            phone.gestures.take(4))
        assertEquals(target.minutes.map { plot.x(it) }.distinct(), phone.gestures.drop(4).map { it.x }.distinct())
        assertEquals(4, phone.gestures.drop(4).zipWithNext().count { it.first == it.second })
    }

    @Test fun interruptionAfterAReadingLeavesNoPartialCommit() = runBlocking {
        val plot = requireNotNull(chart.plot())
        for (unexpected in listOf(null, other, home, chart.copy(window = 91), chart.copy(width = 810))) {
            val phone = Screen(chart) { if (it.x <= plot.x(600)) selection() else unexpected }
            val result = MiChartRun(phone) {}.read(target, null, { true }) { error("Unexpected save") }
            assertEquals(MiSyncStatus.INTERRUPTED, result.status)
            assertTrue(phone.gestures.last().x <= plot.x(600) + 1)
        }
    }

    @Test fun wrongScreenFailedLaunchAndRevokedConsentDoNothing() = runBlocking {
        for (start in listOf(null, history, tile.copy(labels = tile.labels.dropLast(1)), chart.copy(labels = axes))) {
            val phone = Screen(start) { error("Unexpected gesture") }
            val result = MiChartRun(phone) {}.read(target, null, { true }) { error("Unexpected save") }
            assertTrue(result.status in setOf(MiSyncStatus.INTERRUPTED, MiSyncStatus.UNSUPPORTED))
        }
        val phone = Screen(chart) { error("Unexpected gesture") }
        for (allowed in listOf(false, true)) {
            val result = MiChartRun(phone) {}.read(target, { false }, { allowed }) { error("Unexpected save") }
            assertEquals(MiSyncStatus.INTERRUPTED, result.status)
        }
    }

    @Test fun staleAndUnstableLabelsNeverCount() = runBlocking {
        val phone = Screen(selection()) { selection() }
        val stale = MiChartRun(phone) {}.read(target, null, { true }) { error("Unexpected save") }
        assertEquals(MiSyncStatus.NO_READINGS, stale.status)
        val unstable = Screen(chart) { selection() }
        var tick = false
        val result = MiChartRun(unstable) {
            if (unstable.gestures.isNotEmpty()) {
                tick = !tick
                unstable.current = if (tick) selection() else selection(bpm = 137)
            }
        }.read(target, null, { true }) { error("Unexpected save") }
        assertEquals(MiSyncStatus.NO_READINGS, result.status)
    }

    @Test fun waitForTheClockLabelWhenAndroidUpdatesPulseFirst() = runBlocking {
        val plot = requireNotNull(chart.plot())
        val phone = Screen(chart, chart) { touch ->
            if (touch.x == plot.x(610)) selection("10:10").let { it.copy(labels = it.labels.dropLast(1)) } else chart
        }
        var frames = 0
        val result = MiChartRun(phone) {
            if (phone.gestures.lastOrNull()?.x == plot.x(610) && phone.gestures.count { it.x == plot.x(610) } == 1 &&
                ++frames >= 2) phone.current = selection("10:10")
        }.read(target, null, { true }) {
            assertEquals(mapOf(610 to 122), it)
            it.size
        }
        assertEquals(MiResult(MiSyncStatus.SAVED, 1), result)
    }

    @Test fun doNotTouchTheHomeScreenDuringTheAppTransition() = runBlocking {
        var elapsed = 0L
        val phone = Screen(home) {
            assertTrue("The first swipe started before the app was ready", elapsed >= 500)
            null
        }
        val result = MiChartRun(phone) { elapsed += it }.read(target, { true }, { true }) { error("Unexpected save") }
        assertEquals(MiSyncStatus.INTERRUPTED, result.status)
    }

    @Test fun aNewMinuteCannotReuseThePreviousPulseWhileTheSecondLabelArrives() = runBlocking {
        val plot = requireNotNull(chart.plot())
        val x = plot.x(601)
        val old = selection("10:00", 122)
        val pending = selection("10:01", 122)
        val done = selection("10:01", 137)
        var afterTouch = 0L
        var count = 0
        val phone = Screen(old) { move ->
            afterTouch = 0
            if (move.x == x) {
                count++
                when (count) {
                    1 -> pending
                    2 -> chart
                    else -> done
                }
            } else chart
        }
        val result = MiChartRun(phone) { ms ->
            afterTouch += ms
            if (count == 1 && afterTouch >= 250) phone.current = done
        }.read(target.copy(minutes = listOf(601)), null, { true }) {
            assertEquals(mapOf(601 to 137), it)
            it.size
        }
        assertEquals(MiResult(MiSyncStatus.SAVED, 1), result)
        assertEquals(3, count)
    }

    @Test fun aPartialOrAmbiguousSelectionIsNotAnEmptyChart() = runBlocking {
        val plot = requireNotNull(chart.plot())
        val pair = selection()
        val duplicate = pair.labels + MiLabel("133 BPM", 323, 666, 529, 566)
        for (fields in listOf(pair.labels.dropLast(1), chart.labels + pair.labels.last(), duplicate)) {
            val stuck = chart.copy(labels = fields)
            assertNull(stuck.selection(plot).tip)
            assertTrue(stuck.selection(plot).present)
            val phone = Screen(stuck) { selection("10:01") }
            val result = MiChartRun(phone) {}.read(target.copy(minutes = listOf(601)), null, { true }) {
                error("Labels never cleared")
            }
            assertEquals(MiSyncStatus.NO_READINGS, result.status)
            assertEquals(2, phone.gestures.size)
        }
    }

    @Test fun anOldPulseWhichReturnsDuringClearingCancelsTheCapture() = runBlocking {
        val phone = Screen(selection()) { chart }
        var sinceTouch = 0L
        val result = MiChartRun(phone) { ms ->
            if (phone.gestures.isNotEmpty()) {
                sinceTouch += ms
                if (sinceTouch >= 200L) phone.current = selection("10:01")
            }
        }.read(target.copy(minutes = listOf(601)), null, { true }) { error("Late callback") }
        assertEquals(MiSyncStatus.NO_READINGS, result.status)
    }

    private suspend fun checkRead(
        minutes: List<Int>,
        frames: List<List<MiScreen>>,
        expected: Map<Int, Int>,
        interrupted: Boolean = false,
    ) {
        val plot = requireNotNull(chart.plot())
        val byX = minutes.map(plot::x).distinct()
        assertEquals(byX.size, frames.size)
        var gesture = -1
        var index = 0
        var sequence = emptyList<MiScreen>()
        lateinit var phone: Screen
        phone = Screen(chart, chart) { touch ->
            gesture = phone.gestures.size
            sequence = frames[byX.indexOf(touch.x)]
            index = 0
            sequence.first()
        }
        phone.inspect = {
            if (gesture == phone.gestures.size) {
                phone.current = sequence[minOf(index++, sequence.lastIndex)]
            }
        }
        val writes = mutableListOf<Map<Int, Int>>()
        val result = MiChartRun(phone) {}.read(target.copy(minutes = minutes), null, { true }) {
            writes += it.toMap()
            it.size
        }
        val status = when {
            interrupted -> MiSyncStatus.INTERRUPTED
            expected.isEmpty() -> MiSyncStatus.NO_READINGS
            else -> MiSyncStatus.SAVED
        }
        assertEquals(if (expected.isEmpty()) emptyList() else listOf(expected), writes)
        assertEquals(MiResult(status, expected.size), result)
    }

    @Test fun aLateReplacementOnlyDisputesTheMinuteThatChanged() = runBlocking {
        val plot = requireNotNull(chart.plot())
        val changing = plot.x(601)
        var elapsed = 0L
        val phone = Screen(chart, chart) { tap ->
            elapsed = 0
            when (tap.x) {
                plot.x(600) -> selection()
                changing -> selection("10:01", 137)
                else -> selection("10:02", 122)
            }
        }
        val writes = mutableListOf<Map<Int, Int>>()
        val result = MiChartRun(phone) { ms ->
            elapsed += ms
            if (elapsed >= 250 && phone.current == selection("10:01", 137)) phone.current = selection("10:01", 122)
        }.read(target.copy(minutes = listOf(600, 601, 602, 603)), null, { true }) {
            writes += it.toMap()
            it.size
        }
        assertEquals(listOf(mapOf(600 to 122, 602 to 122)), writes)
        assertEquals(MiResult(MiSyncStatus.SAVED, 2), result)
    }

    @Test fun laterTapsCannotReinstateADisputedMinuteOrEraseItsNeighbors() = runBlocking {
        val a = selection("10:01", 137)
        val b = selection("10:01", 122)
        val clock = chart.copy(labels = chart.labels + b.labels.last())
        for (conflict in listOf(listOf(b), listOf(b, clock), listOf(b, a), listOf(a, b, a))) {
            checkRead(
                listOf(600, 601, 603, 605, 607),
                listOf(listOf(selection()), listOf(a), conflict, listOf(a), listOf(selection("10:07"))),
                mapOf(600 to 122, 607 to 122),
            )
        }
    }

    @Test fun aConflictAtTheEndOrBeforeClearingStillCounts() = runBlocking {
        val a = selection("10:01", 137)
        val b = selection("10:01", 122)
        for (late in listOf(listOf(a, a, b), listOf(a, a, a, b))) {
            checkRead(listOf(601), listOf(late), emptyMap())
            checkRead(listOf(601, 603), listOf(late, listOf(selection("10:03"))), mapOf(603 to 122))
        }
    }

    @Test fun aSingleClockWithTwoPulsesCannotWinByLabelOrderOrRepetition() = runBlocking {
        val a = selection("10:01", 137)
        val b = selection("10:01", 122)
        for ((first, second) in listOf(a to b, b to a)) {
            val both = first.copy(labels = first.labels + second.labels.takeLast(2).first())
            checkRead(listOf(601, 603), listOf(listOf(both, second, second), listOf(second)), emptyMap())
            checkRead(listOf(601, 603), listOf(listOf(first), listOf(both)), emptyMap())
        }
    }

    @Test fun partialAndAmbiguousClocksDoNotClaimOrDisputeACompletePair() = runBlocking {
        val a = selection("10:01", 137)
        val b = selection("10:02", 122)
        val pulse = a.copy(labels = a.labels.dropLast(1))
        val clock = chart.copy(labels = chart.labels + a.labels.last())
        val twoClocks = b.copy(labels = b.labels + a.labels.last())
        val twoOfEach = b.copy(labels = b.labels + a.labels.takeLast(2))
        val duplicate = b.copy(labels = b.labels + b.labels.takeLast(2))
        for (missing in listOf(pulse, clock, twoClocks, twoOfEach)) {
            checkRead(listOf(601, 602, 603), listOf(listOf(a), listOf(missing, b, duplicate)), mapOf(601 to 137, 602 to 122))
        }
        checkRead(listOf(601), listOf(listOf(pulse, clock, pulse)), emptyMap())
        checkRead(listOf(601, 602, 603), listOf(listOf(a, b, b), listOf(b)), mapOf(602 to 122))
    }

    @Test fun disputesExpireOnlyWhenTheScanEndsAndWindowLossStillCancelsTheSave() = runBlocking {
        val a = selection("10:01", 137)
        val b = selection("10:01", 122)
        checkRead(listOf(601), listOf(listOf(a, b, b)), emptyMap())
        checkRead(listOf(601, 603), listOf(listOf(a), listOf(a)), mapOf(601 to 137))
        checkRead(listOf(600, 601, 603), listOf(listOf(selection()), listOf(a, b, b), listOf(other)),
            emptyMap(), interrupted = true)
    }

    @Test fun onlyUnanimousPulsesSurviveEveryOrderIncludingTheLastFrame() = runBlocking {
        for (mask in 0..15) {
            val frames = List(4) { bit -> selection("10:01", if (mask and (1 shl bit) == 0) 122 else 137) }
            val expected = when (mask) {
                0 -> mapOf(601 to 122)
                15 -> mapOf(601 to 137)
                else -> emptyMap()
            }
            checkRead(listOf(601), listOf(frames), expected)
        }
    }

    @Test fun independentDisputesKeepAConfirmedMinuteBetweenThem() = runBlocking {
        val a = selection("10:01", 137)
        val b = selection("10:01", 122)
        val c = selection("10:05", 131)
        val d = selection("10:05", 145)
        checkRead(listOf(601, 603, 605, 607),
            listOf(listOf(a, b, b), listOf(selection("10:03")), listOf(c), listOf(d)),
            mapOf(603 to 122))
    }

    @Test fun aThreeHourWorkoutCanFinishAllConfirmationsWithinTheScanTimeout() = runBlocking {
        val wide = chart.copy(width = 1500, labels = header + axes.mapIndexed { i, axis ->
            axis.copy(left = 100 + i * 275, right = 200 + i * 275)
        })
        val plot = requireNotNull(wide.plot())
        val scan = target.copy(minutes = (600 until 780).toList())
        val points = scan.minutes.associateBy(plot::x)
        assertEquals(150, points.size)
        val phone = Screen(wide, wide) { tap ->
            val minute = points.getValue(tap.x)
            val time = "%02d:%02d".format(java.util.Locale.ROOT, minute / 60, minute % 60)
            val labels = selection(time).labels.takeLast(2).map { it.copy(left = tap.x - 80, right = tap.x + 80) }
            wide.copy(labels = wide.labels + labels)
        }
        var elapsed = 0L
        val timed = object : MiPort by phone {
            override suspend fun gesture(expected: MiScreen, touch: MiTouch): Boolean {
                elapsed += 45
                return phone.gesture(expected, touch)
            }
        }
        val result = MiChartRun(timed) { elapsed += it }.read(scan, null, { elapsed < scan.chartTimeoutMs }) {
            assertEquals(points.values.toSet(), it.keys)
            it.size
        }
        assertEquals("Elapsed $elapsed ms, limit ${scan.chartTimeoutMs} ms", MiResult(MiSyncStatus.SAVED, 150), result)
        assertEquals(299, phone.gestures.size)
        assertEquals(111_865L, elapsed)
        assertEquals(130_000L, scan.copy(minutes = (0 until 1440).toList()).chartTimeoutMs)
    }
}
