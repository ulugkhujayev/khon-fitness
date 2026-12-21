package dev.mirzohidkhon.khonfitness.sync

import dev.mirzohidkhon.khonfitness.data.MiScan
import kotlinx.coroutines.delay

private const val CONFIRMATION_MS = 100L

internal val MiScan.chartTimeoutMs: Long
    get() = 110_000L + (minutes.size * CONFIRMATION_MS).coerceAtMost(20_000L)

internal interface MiPort {
    fun screen(): MiScreen?
    suspend fun gesture(expected: MiScreen, touch: MiTouch): Boolean
}

internal class MiChartRun(private val port: MiPort, private val pause: suspend (Long) -> Unit = { delay(it) }) {
    private data class Frame(val screen: MiScreen, val selection: MiSelection)

    private val interrupted = MiResult(MiSyncStatus.INTERRUPTED)
    private val unsupported = MiResult(MiSyncStatus.UNSUPPORTED)

    suspend fun read(
        scan: MiScan, open: (() -> Boolean)?, allowed: () -> Boolean, save: suspend (Map<Int, Int>) -> Int,
    ): MiResult {
        if (!allowed() || open != null && !open()) return interrupted

        suspend fun awaitScreen(
            launching: Boolean = false, accepted: (MiScreen) -> Boolean,
        ): MiScreen? {
            var inMi = !launching
            repeat(if (launching) 35 else 15) {
                if (!allowed()) return null
                val frame = port.screen()
                if (frame == null && inMi) return null
                if (frame != null) {
                    inMi = true
                    if (accepted(frame)) return frame
                }
                pause(180)
            }
            return null
        }

        suspend fun touch(frame: MiScreen, move: MiTouch): Boolean {
            if (!allowed() || !port.gesture(frame, move)) return false
            pause(if (move.swipe) 550 else 400)
            return true
        }

        var frame = awaitScreen(open != null) { it.homeAction() != null || it.plot() != null }
            ?: return if (allowed() && port.screen() != null) unsupported else interrupted
        if (open != null) {
            pause(550)
            if (!allowed()) return interrupted
            frame = port.screen()?.takeIf { it.window == frame.window } ?: return interrupted
        }
        if (frame.plot() == null) {
            var move = frame.homeAction() ?: return unsupported
            if (move.swipe) {
                if (!touch(frame, move)) return interrupted
                frame = awaitScreen { it.homeAction()?.swipe == false } ?: return interrupted
                move = frame.homeAction() ?: return unsupported
            }
            if (move.swipe || !touch(frame, move)) return interrupted
            frame = awaitScreen { it.plot() != null } ?: return interrupted
        }
        if (frame.plot()?.date != scan.day) {
            val date = frame.plot()?.dateTap ?: return unsupported
            if (!touch(frame, date)) return interrupted
            for (attempt in 0..4) {
                val picker = awaitScreen { it.calendarAction(scan.day) != null } ?: return interrupted
                val move = picker.calendarAction(scan.day) ?: return unsupported
                if (!touch(picker, move)) return interrupted
                if (!move.swipe) break
                if (attempt == 4) return unsupported
            }
            frame = awaitScreen { it.plot()?.date == scan.day } ?: return interrupted
        }
        val plot = frame.plot()?.takeIf { it.date == scan.day } ?: return unsupported
        val observed = mutableMapOf<Int, Int>()
        val disputed = mutableSetOf<Int>()
        val confirmed = mutableMapOf<Int, Int>()
        var previousTap: MiTouch? = null

        fun fresh(): Frame? {
            if (!allowed()) return null
            val screen = port.screen() ?: return null
            if (screen.window != frame.window || screen.width != frame.width || screen.height != frame.height ||
                screen.plot() != plot) return null
            val selection = screen.selection(plot)
            if (previousTap != null) {
                for ((minute, bpm) in selection.readings) {
                    if (observed.getOrPut(minute) { bpm } != bpm) disputed += minute
                }
            }
            return Frame(screen, selection)
        }

        pause(400)
        for (x in scan.minutes.map(plot::x).distinct()) {
            val tap = MiTouch(x, plot.y)
            var before = fresh() ?: return interrupted
            // The two labels change independently. Require both to disappear before a new selection.
            if (before.selection.present) {
                var cleared = false
                for (attempt in 1..2) {
                    if (!allowed() || !port.gesture(before.screen, previousTap ?: tap)) return interrupted
                    pause(150)
                    val first = fresh() ?: return interrupted
                    pause(90)
                    before = fresh() ?: return interrupted
                    if (!before.selection.present) {
                        if (first.selection.present) {
                            pause(90)
                            before = fresh() ?: return interrupted
                            if (before.selection.present) return interrupted
                        }
                        cleared = true
                        break
                    }
                }
                if (!cleared) {
                    return if (confirmed.keys.all { it in disputed }) MiResult(MiSyncStatus.NO_READINGS) else interrupted
                }
            }
            if (!allowed() || !port.gesture(before.screen, tap)) return interrupted
            previousTap = tap
            pause(165)
            fresh() ?: return interrupted
            pause(150)
            val second = fresh() ?: return interrupted
            pause(CONFIRMATION_MS)
            val last = fresh() ?: return interrupted
            val tip = last.selection.tip ?: continue
            if (tip != second.selection.tip || tip.minute !in scan.minutes || !plot.near(tip.minute, x)) continue
            confirmed[tip.minute] = tip.bpm
        }
        if (fresh() == null) return interrupted
        val values = confirmed - disputed
        if (values.isEmpty()) return MiResult(MiSyncStatus.NO_READINGS)
        val count = save(values)
        return if (count > 0) MiResult(MiSyncStatus.SAVED, count) else interrupted
    }
}
