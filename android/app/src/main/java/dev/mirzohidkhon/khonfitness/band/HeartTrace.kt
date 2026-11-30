package dev.mirzohidkhon.khonfitness.band

import kotlin.math.floor

/** One heart rate value of the current run, placed at the run's elapsed time when it arrived. */
data class HeartPoint(val atSec: Float, val bpm: Int)

/** At most one point for each whole second of run time: a later value in the same second takes the place of the first. */
fun List<HeartPoint>.plusSample(atSec: Float, bpm: Int): List<HeartPoint> {
    val last = lastOrNull()
    return if (last != null && floor(last.atSec) == floor(atSec)) dropLast(1) + HeartPoint(atSec, bpm) else this + HeartPoint(atSec, bpm)
}

object HeartZones {
    /** Lower edges of zones 1 to 4, in parts of max; each edge belongs to the zone above it. */
    val EDGES = listOf(0.6, 0.7, 0.8, 0.9)
    const val GOAL_LOW = 0.85
    const val GOAL_HIGH = 0.95
    /** The chart's heart rate range, in parts of max. */
    const val RANGE_LOW = 0.44
    const val RANGE_HIGH = 1.03
    /** The chart's range in bpm when no max is known. */
    const val PLAIN_LOW = 80.0
    const val PLAIN_HIGH = 190.0
    /** A segment over a longer gap than this is a bridge. */
    const val BRIDGE_SEC = 6f

    /** 0 (cold) to 4 (hot). */
    fun zoneOf(bpm: Double, max: Int): Int = EDGES.count { bpm >= it * max }

    fun percentOf(bpm: Int, max: Int): Int = Math.round(bpm * 100.0 / max).toInt()
}

/** One run's section: from [start] to [end] seconds of run time. */
data class TraceSection(val start: Int, val end: Int)

fun traceSections(seconds: List<Int>): List<TraceSection> {
    var at = 0
    return seconds.map { s -> TraceSection(at, at + s).also { at += s } }
}

/** The section that holds [atSec]: a point on an edge belongs to the section that starts there; past the end, the last. */
fun List<TraceSection>.indexAt(atSec: Float): Int {
    for (i in indices) if (atSec < this[i].end) return i
    return lastIndex
}

/**
 * A run of the curve drawn in one color: consecutive [points] inside one [section] whose segments share a [zone] and
 * a [bridge] flag. [zone] is null when no max heart rate is known.
 */
data class TracePiece(val zone: Int?, val section: Int, val bridge: Boolean, val points: List<HeartPoint>)

/**
 * Splits [points] into pieces: a segment whose ends lie in two sections is not drawn, each segment takes the zone of
 * its two values' mean, and a segment over a gap of more than [HeartZones.BRIDGE_SEC] is a bridge.
 */
fun tracePieces(points: List<HeartPoint>, sections: List<TraceSection>, max: Int?): List<TracePiece> {
    if (sections.isEmpty()) return emptyList()
    val out = mutableListOf<TracePiece>()
    var open: MutableList<HeartPoint>? = null
    var openKey: Triple<Int?, Int, Boolean>? = null
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val s = sections.indexAt(a.atSec)
        if (sections.indexAt(b.atSec) != s) continue
        val z = max?.takeIf { it > 0 }?.let { HeartZones.zoneOf((a.bpm + b.bpm) / 2.0, it) }
        val key = Triple(z, s, b.atSec - a.atSec > HeartZones.BRIDGE_SEC)
        val cur = open
        if (cur != null && key == openKey && cur.last() === a) cur += b
        else {
            open = mutableListOf(a, b)
            openKey = key
            out += TracePiece(z, s, key.third, open)
        }
    }
    return out.map { it.copy(points = it.points.toList()) }
}
