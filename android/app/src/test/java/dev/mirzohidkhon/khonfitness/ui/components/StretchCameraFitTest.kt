package dev.mirzohidkhon.khonfitness.ui.components

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

class StretchCameraFitTest {
    @Test
    fun allThirtyTwoRimPointsFitAndOneTouchesTheMargin() {
        val fit = StretchCameraFit()
        fit.include(-.3, 0.0, -.4)
        fit.include(.3, 1.6, .4)
        val radius = .5
        val halfHeight = .8

        for (aspect in listOf(.4, .8, 1.0, 2.5)) {
            for (elevation in listOf(-10.0, 0.0, 12.0, 47.0, 80.0)) {
                val fitDistance = fit.distance(elevation, aspect)
                val orbit = StretchOrbit(azimuth = 0.0, elevation = elevation)
                val fill = (0 until 16).maxOf { index ->
                    val angle = Math.toRadians(index * 22.5)
                    listOf(-halfHeight, halfHeight).maxOf { y ->
                        projectedFill(radius * sin(angle), y, radius * cos(angle), fitDistance, orbit, aspect)
                    }
                }
                assertEquals("elevation=$elevation, aspect=$aspect", .92, fill, 1e-9)
            }
        }
    }

    @Test
    fun fullCylinderStaysInsideTheViewAtOtherAzimuthsAndBetweenRimSamples() {
        val fit = StretchCameraFit()
        fit.include(-.4, 0.0, -.7)
        fit.include(.62, 1.65, .35)
        assertArrayEquals(doubleArrayOf(.11, .825, -.175), fit.center, 1e-9)
        val radius = Math.hypot(.51, .525)

        for (aspect in listOf(.4, .8, 1.0, 2.5)) {
            for (elevation in -10..80 step 5) {
                val fitDistance = fit.distance(elevation.toDouble(), aspect)
                for (azimuth in 0 until 360 step 7) {
                    val orbit = StretchOrbit(azimuth.toDouble(), elevation.toDouble())
                    for (angle in 0 until 360 step 17) {
                        val radians = Math.toRadians(angle.toDouble())
                        for (y in listOf(-.825, .825)) {
                            val fill = projectedFill(radius * sin(radians), y, radius * cos(radians), fitDistance, orbit, aspect)
                            assertTrue("fill=$fill, orbit=$orbit, aspect=$aspect", fill in 0.0..1.0)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun pointStaysOnOrBeyondTheNearPlane() {
        val fit = StretchCameraFit()
        fit.include(1.0, 2.0, 3.0)
        assertEquals(STRETCH_NEAR_PLANE, fit.distance(80.0, .8), 1e-9)
    }

    private fun projectedFill(
        x: Double,
        y: Double,
        z: Double,
        distance: Double,
        orbit: StretchOrbit,
        aspect: Double,
    ): Double {
        val yaw = Math.toRadians(orbit.azimuth)
        val pitch = Math.toRadians(orbit.elevation)
        val horizontalDepth = x * sin(yaw) + z * cos(yaw)
        val depth = distance - (y * sin(pitch) + horizontalDepth * cos(pitch))
        val width = abs(x * cos(yaw) - z * sin(yaw))
        val height = abs(y * cos(pitch) - horizontalDepth * sin(pitch))
        val tangent = tan(Math.toRadians(STRETCH_FOV_DEGREES / 2.0))
        return maxOf(width / maxOf(1.0, aspect), height / maxOf(1.0, 1.0 / aspect)) / (depth * tangent)
    }
}
