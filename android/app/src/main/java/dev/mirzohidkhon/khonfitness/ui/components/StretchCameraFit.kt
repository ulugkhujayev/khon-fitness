package dev.mirzohidkhon.khonfitness.ui.components

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

internal const val STRETCH_FOV_DEGREES = 35.0
internal const val STRETCH_NEAR_PLANE = 0.05
private const val FRAME_FILL = 0.92
private const val RIM_SAMPLES = 16
private val rimAngles = DoubleArray(RIM_SAMPLES) { it * (2.0 * Math.PI / RIM_SAMPLES) }
private val rimX = rimAngles.map(::sin)
private val rimZ = rimAngles.map(::cos)

internal class StretchCameraFit {
    private val low = DoubleArray(3) { Double.POSITIVE_INFINITY }
    private val high = DoubleArray(3) { Double.NEGATIVE_INFINITY }

    val hasPoints: Boolean get() = low[0].isFinite()
    val center: DoubleArray get() = DoubleArray(3) { (low[it] + high[it]) / 2.0 }

    fun include(x: Double, y: Double, z: Double) {
        low[0] = minOf(low[0], x)
        low[1] = minOf(low[1], y)
        low[2] = minOf(low[2], z)
        high[0] = maxOf(high[0], x)
        high[1] = maxOf(high[1], y)
        high[2] = maxOf(high[2], z)
    }

    fun distance(elevation: Double, aspect: Double): Double {
        val radius = hypot(high[0] - low[0], high[2] - low[2]) / 2.0
        val halfHeight = (high[1] - low[1]) / 2.0
        val pitch = Math.toRadians(elevation)
        val sinPitch = sin(pitch)
        val cosPitch = cos(pitch)
        val innerTangent = FRAME_FILL * tan(Math.toRadians(STRETCH_FOV_DEGREES / 2.0))
        val horizontal = innerTangent * maxOf(1.0, aspect)
        val vertical = innerTangent * maxOf(1.0, 1.0 / aspect)
        var distance = radius * abs(cosPitch) + halfHeight * abs(sinPitch) + STRETCH_NEAR_PLANE
        val rimHeights = doubleArrayOf(-halfHeight, halfHeight)
        for (index in 0 until RIM_SAMPLES) {
            val x = radius * rimX[index]
            val z = radius * rimZ[index]
            for (y in rimHeights) {
                val towardEye = y * sinPitch + z * cosPitch
                val viewY = y * cosPitch - z * sinPitch
                distance = maxOf(distance, towardEye + maxOf(abs(x) / horizontal, abs(viewY) / vertical))
            }
        }
        return distance
    }
}
