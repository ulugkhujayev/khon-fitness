package dev.mirzohidkhon.khonfitness.sync

import dev.mirzohidkhon.khonfitness.data.MiScan
import kotlinx.coroutines.delay

internal interface MiPort {
    fun screen(): MiScreen?
    suspend fun gesture(expected: MiScreen, touch: MiTouch): Boolean
}

internal class MiChartRun(private val port: MiPort, private val pause: suspend (Long) -> Unit = { delay(it) }) {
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
        fun fresh(): MiScreen? = if (!allowed()) null else port.screen()?.takeIf {
            it.window == frame.window && it.width == frame.width && it.height == frame.height && it.plot() == plot
        }

        pause(400)
        val values = mutableMapOf<Int, Int>()
        var previousTap: MiTouch? = null
        for (x in scan.minutes.map(plot::x).distinct()) {
            val tap = MiTouch(x, plot.y)
            var before = fresh() ?: return interrupted
            // The two labels change independently. Require both to disappear before a new selection.
            if (before.hasSelection(plot)) {
                var cleared = false
                for (attempt in 1..2) {
                    if (!allowed() || !port.gesture(before, previousTap ?: tap)) return interrupted
                    pause(150)
                    val first = fresh() ?: return interrupted
                    pause(90)
                    before = fresh() ?: return interrupted
                    if (!before.hasSelection(plot)) {
                        if (first.hasSelection(plot)) {
                            pause(90)
                            before = fresh() ?: return interrupted
                            if (before.hasSelection(plot)) return interrupted
                        }
                        cleared = true
                        break
                    }
                }
                if (!cleared) return if (values.isEmpty()) MiResult(MiSyncStatus.NO_READINGS) else interrupted
            }
            if (!allowed() || !port.gesture(before, tap)) return interrupted
            previousTap = tap
            pause(165)
            val first = fresh() ?: return interrupted
            pause(150)
            val second = fresh() ?: return interrupted
            val tip = second.tip(plot) ?: continue
            if (tip != first.tip(plot)) {
                pause(100)
                val last = fresh() ?: return interrupted
                if (last.tip(plot) != tip) continue
            }
            if (tip.minute !in scan.minutes || !plot.near(tip.minute, x)) continue
            if (values.getOrPut(tip.minute) { tip.bpm } != tip.bpm) return interrupted
        }
        if (fresh() == null) return interrupted
        if (values.isEmpty()) return MiResult(MiSyncStatus.NO_READINGS)
        val count = save(values)
        return if (count > 0) MiResult(MiSyncStatus.SAVED, count) else interrupted
    }
}
