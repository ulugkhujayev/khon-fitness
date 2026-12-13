package dev.mirzohidkhon.khonfitness.ui.components

import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

internal class StretchStage(
    private val bounds: List<IntArray>,
    val timing: StretchTiming,
    val expressionOffset: Int,
    private val eyelids: IntArray,
) {
    init {
        require(eyelids.size == StretchGeometry.KEYS && eyelids.all { it in 0..250 })
        require((bounds.size == 1 || bounds.size >= 3) && bounds.all { boundary ->
            boundary.size >= 12 && boundary.size % 3 == 0 && boundary.all { it in -400..400 }
        })
    }

    fun expressions(nanos: Long, pose: Float, weights: FloatArray) {
        expressionAt(nanos, weights)
        val key = pose.coerceIn(0f, 1f) * eyelids.lastIndex
        val i = key.toInt().coerceAtMost(eyelids.lastIndex - 1)
        val rest = (eyelids[i] + (eyelids[i + 1] - eyelids[i]) * (key - i)) * .001f
        weights[1] += (1f - weights[1]) * rest
    }

    fun frame(orbit: StretchOrbit, mirror: Boolean, aspect: Double, pose: Float): StretchFrame {
        if (bounds.size == 1) return project(bounds.first(), orbit, mirror, aspect)
        val t = pose.coerceIn(0f, 1f) * bounds.lastIndex
        val index = t.toInt()
        val u = (t - index).toDouble()
        fun at(i: Int): StretchFrame {
            return project(bounds[Math.floorMod(i, bounds.lastIndex)], orbit, mirror, aspect)
        }
        val a = at(index - 1)
        val b = at(index)
        val c = at(index + 1)
        val d = at(index + 2)
        val v = 1 - u
        val wa = v * v * v / 6
        val wb = (4 - 6 * u * u + 3 * u * u * u) / 6
        val wc = (4 - 6 * v * v + 3 * v * v * v) / 6
        val wd = u * u * u / 6
        return StretchFrame(
            wa * a.x + wb * b.x + wc * c.x + wd * d.x,
            wa * a.y + wb * b.y + wc * c.y + wd * d.y,
            wa * a.z + wb * b.z + wc * c.z + wd * d.z,
            wa * a.distance + wb * b.distance + wc * c.distance + wd * d.distance,
        )
    }

    private fun project(boundary: IntArray, orbit: StretchOrbit, mirror: Boolean, aspect: Double): StretchFrame {
        val yaw = Math.toRadians(orbit.azimuth)
        val pitch = Math.toRadians(orbit.elevation)
        val sy = sin(yaw)
        val cy = cos(yaw)
        val sp = sin(pitch)
        val cp = cos(pitch)
        val tangent = .91 * tan(Math.toRadians(STRETCH_FOV_DEGREES * .5))
        val horizontal = tangent * maxOf(1.0, aspect)
        val vertical = tangent * maxOf(1.0, 1.0 / aspect)
        var left = Double.POSITIVE_INFINITY
        var bottom = Double.POSITIVE_INFINITY
        var far = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        var top = Double.NEGATIVE_INFINITY
        var near = Double.NEGATIVE_INFINITY
        for (index in boundary.indices step 3) {
            val x = boundary[index] * if (mirror) -.01 else .01
            val y = boundary[index + 1] * .01
            val z = boundary[index + 2] * .01
            val across = x * cy - z * sy
            val ahead = x * sy + z * cy
            val up = y * cp - ahead * sp
            val depth = y * sp + ahead * cp
            left = minOf(left, across - horizontal * depth)
            right = maxOf(right, across + horizontal * depth)
            bottom = minOf(bottom, up - vertical * depth)
            top = maxOf(top, up + vertical * depth)
            far = minOf(far, depth)
            near = maxOf(near, depth)
        }
        val across = (left + right) / 2
        val up = (top + bottom) / 2
        val depth = (near + far) / 2
        val ahead = depth * cp - up * sp
        val distance = maxOf(
            (right - left + .028) / (2 * horizontal),
            (top - bottom + .028) / (2 * vertical),
            near + STRETCH_NEAR_PLANE + .014,
        ) - depth
        return StretchFrame(across * cy + ahead * sy, up * cp + depth * sp, ahead * cy - across * sy, distance)
    }

    companion object {
        fun from(extras: JSONObject, expressionOffset: Int): StretchStage {
            fun numbers(key: String): IntArray {
                val entries = extras.getJSONArray(key)
                return IntArray(entries.length(), entries::getInt)
            }
            val views = extras.getJSONArray("hullCm")
            return StretchStage(
                List(views.length()) { index ->
                    val hull = views.getJSONArray(index)
                    IntArray(hull.length(), hull::getInt)
                },
                StretchTiming(numbers("phasesMs"), numbers("keyTimes")),
                expressionOffset,
                numbers("eyelids"),
            )
        }
    }
}

internal data class StretchFrame(val x: Double, val y: Double, val z: Double, val distance: Double)

internal class StretchTiming(phasesMs: IntArray, private val keys: IntArray) {
    val periodNanos = phasesMs.sum() * 1_000_000L
    init {
        require(phasesMs.size == 4 && phasesMs.all { it in 0..30_000 } && phasesMs[1] > 0 && phasesMs[3] > 0)
        require(keys.size == StretchGeometry.KEYS && keys.first() == 0 && keys.last() == 10_000)
        require((1..keys.lastIndex).all { keys[it - 1] < keys[it] })
    }

    private val peak = keys[keys.lastIndex / 2] / 10_000f

    fun progressAtCycle(cycle: Float): Float =
        if (cycle <= .5f) cycle * 2 * peak else peak + (cycle * 2 - 1) * (1 - peak)

    fun cycleAtProgress(progress: Float): Float =
        if (progress <= peak) .5f * progress / peak else .5f + .5f * (progress - peak) / (1 - peak)

    fun progress(nanos: Long): Float = (nanos % periodNanos).toFloat() / periodNanos

    fun pose(nanos: Long): Float {
        val scale = 10_000.0 * (nanos % periodNanos) / periodNanos
        val i = keys.indexOfFirst { it >= scale }.coerceAtLeast(1)
        val duration = keys[i] - keys[i - 1]
        val u = (scale - keys[i - 1]) / duration
        val seam = keys[1] + keys.last() - keys[keys.lastIndex - 1]
        val start = 2.0 * duration / (if (i == 1) seam else keys[i] - keys[i - 2])
        val end = 2.0 * duration / (if (i == keys.lastIndex) seam else keys[i + 1] - keys[i - 1])
        val curve = u * u * (3 - 2 * u) + u * (1 - u) * ((1 - u) * start - u * end)
        return ((i - 1 + curve) / keys.lastIndex).toFloat()
    }

    companion object {
        val fallback = StretchTiming(
            intArrayOf(400, 2550, 1440, 2390),
            IntArray(StretchGeometry.KEYS) { it * 10_000 / (StretchGeometry.KEYS - 1) },
        )
    }
}

internal fun expressionAt(nanos: Long, weights: FloatArray) {
    val seconds = nanos / 1_000_000_000.0
    weights[0] = (.5 - .5 * cos(2 * PI * seconds / 4.2)).toFloat()
    val t = seconds % 11.8
    val blink = t - when {
        t < 4.0 -> 2.07
        t < 8.0 -> 5.64
        else -> 10.53
    }
    val closure = when {
        blink in 0.0..0.078 -> blink / .078
        blink in .078..0.207 -> (.207 - blink) / .129
        else -> 0.0
    }
    weights[1] = (closure * closure * (3 - 2 * closure)).toFloat()
}

internal fun stretchRenderScale(width: Int, height: Int, movingScale: Float, still: Boolean): Float =
    if (still) minOf(1.5f, 2304f / maxOf(width, height)).coerceAtLeast(1f)
    else maxOf(movingScale, 720f / minOf(width, height)).coerceAtMost(1f)

internal class StretchResolution {
    private var firstNanos = 0L
    private var previousNanos = -1L
    private var samples = 0
    var scale = 1f
        private set

    fun observe(time: Long): Boolean {
        if (scale < 1f) return false
        if (previousNanos < 0L || time <= previousNanos || time - previousNanos > 350_000_000L) {
            firstNanos = time
            samples = 0
        } else {
            samples++
        }
        previousNanos = time
        val elapsed = time - firstNanos
        if (elapsed < 2_000_000_000L) return false
        val rate = samples * 1_000_000_000.0 / elapsed
        firstNanos = time
        samples = 0
        scale = when {
            rate < 26 -> .67f
            rate < 35 -> .80f
            else -> 1f
        }
        return scale < 1f
    }
}
