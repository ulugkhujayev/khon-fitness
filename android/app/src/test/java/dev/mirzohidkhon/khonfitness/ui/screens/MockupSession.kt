package dev.mirzohidkhon.khonfitness.ui.screens

import dev.mirzohidkhon.khonfitness.band.HeartPoint
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.timer.buildPhases
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/** The demo session of the owner's timer mockup, the same numbers as docs/tasks/lhr05/session.js: a 4x4 bike run, max 181. */
object MockupSession {
    const val MAX = 181
    val phases = buildPhases(600, 240, 180, 4)
    private val ends = phases.runningFold(0) { a, p -> a + p.seconds }.drop(1)
    private val total = ends.last()

    fun sectionIndex(t: Double): Int = ends.indexOfFirst { t < it }.let { if (it < 0) ends.lastIndex else it }

    fun state(now: Double): TimerState {
        val i = sectionIndex(now)
        return TimerState("mock", "Norwegian 4x4", phases, index = i, remaining = ends[i] - now, elapsed = now, runId = "mock")
    }

    private class P(val t: Int, var v: Double)

    /** The heart rate samples, built as session.js builds them. */
    val samples: List<Pair<Int, Double>> by lazy {
        var seed = 20261130L
        fun r(): Double { seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL; return seed / 4294967296.0 }
        val pts = mutableListOf<P>()
        var hr = 94.0
        var noise = 0.0
        var t = 13
        var nextHole = 70 + r() * 20
        val hole = 1744 to 1762
        while (t <= total) {
            val i = sectionIndex(t.toDouble())
            val p = phases[i]
            val into = t - (if (i == 0) 0 else ends[i - 1])
            val (target, tau) = when (p.kind) {
                dev.mirzohidkhon.khonfitness.timer.PhaseKind.WARMUP -> 95 + 37 * minOf(1.0, into / 540.0) to 70.0
                dev.mirzohidkhon.khonfitness.timer.PhaseKind.WORK -> 165 + p.round * 2.4 + (if (into > 150) 1.5 else 0.0) to 42.0
                else -> 118.0 + p.round * 5 to 48.0
            }
            val dt = if (r() < 0.12) 4 + floor(r() * 2).toInt() else 1 + floor(r() * 3).toInt()
            repeat(dt) { hr += (target - hr) / tau }
            noise = noise * 0.82 + (r() - 0.5) * 2.2
            val inForced = t > hole.first && t < hole.second
            if (t >= nextHole && !(t > hole.first - 40 && t < hole.second + 20)) {
                val gap = 2 + floor(r() * 9).toInt()
                repeat(gap) { hr += (target - hr) / tau }
                t += gap
                nextHole = t + 48 + r() * 26
                continue
            }
            if (!inForced) pts += P(t, hr + noise)
            if (t < hole.first && t + dt > hole.first) { t = hole.first; continue }
            t += dt
        }
        for ((ta, va) in listOf(1108 to 162.0, 1744 to 141.0, 2059 to 171.0)) {
            var best = pts[0]
            for (p in pts) if (kotlin.math.abs(p.t - ta) < kotlin.math.abs(best.t - ta)) best = p
            if (best.t != ta) { best = P(ta, best.v); pts += best; pts.sortBy { it.t } }
            val d = va - best.v
            for (p in pts) p.v += d * exp(-(((p.t - ta) / 70.0).let { it * it }))
            best.v = va
        }
        pts.map { it.t to it.v }
    }

    class Frame(val state: TimerState?, val heart: LiveHeart, val trace: List<HeartPoint>)

    private fun frame(now: Int, last: Int? = null, paused: Boolean = false, noBand: Boolean = false): Frame {
        val trace = if (noBand) emptyList() else samples.filter { it.first <= (last ?: now) }.map { HeartPoint(it.first.toFloat(), it.second.roundToInt()) }
        val newest = trace.lastOrNull()
        val heart = when {
            newest == null -> LiveHeart.Off
            now - newest.atSec > 6 -> LiveHeart.Held(newest.bpm)
            else -> LiveHeart.Live(newest.bpm)
        }
        return Frame(state(now.toDouble()).copy(paused = paused), heart, trace)
    }

    val frames: Map<String, Frame> by lazy {
        mapOf(
            "warmup-early" to frame(130),
            "work2" to frame(1108),
            "rest3-hole" to frame(1753, last = 1744),
            "work4-late" to frame(2059),
            "paused" to frame(1108, paused = true),
            "noband" to frame(1108, noBand = true),
        )
    }
}
