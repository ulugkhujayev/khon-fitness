package dev.mirzohidkhon.khonfitness.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class StretchOrbitControlTest {
    private val width = 1080
    private val frameNanos = 8_333_333L

    private fun control() = StretchOrbitControl(slop = 20.0, minGlideSpeed = 150.0)

    private fun StretchOrbitControl.startDrag(x: Float = 500f, y: Float = 500f) {
        press(x, y)
        assertEquals(StretchDrag.STARTED, drag(x + 30f, y, width))
    }

    private fun signedTurn(from: Double, to: Double) = ((to - from) % 360.0 + 540.0) % 360.0 - 180.0

    private fun screenX(orbit: StretchOrbit, mirror: Boolean, point: DoubleArray): Double {
        val target = doubleArrayOf(if (mirror) -0.1 else 0.1, 0.9, 0.0)
        val offset = orbit.eye(3.0)
        val eye = DoubleArray(3) { target[it] + offset[it] }
        val forward = DoubleArray(3) { target[it] - eye[it] }.normalized()
        val right = doubleArrayOf(-forward[2], 0.0, forward[0]).normalized()
        val toPoint = DoubleArray(3) { point[it] - eye[it] }
        return toPoint.dot(right) / toPoint.dot(forward)
    }

    private fun screenY(orbit: StretchOrbit, point: DoubleArray): Double {
        val target = doubleArrayOf(0.1, 0.9, 0.0)
        val offset = orbit.eye(3.0)
        val eye = DoubleArray(3) { target[it] + offset[it] }
        val forward = DoubleArray(3) { target[it] - eye[it] }.normalized()
        val right = doubleArrayOf(-forward[2], 0.0, forward[0]).normalized()
        val up = doubleArrayOf(
            right[1] * forward[2] - right[2] * forward[1],
            right[2] * forward[0] - right[0] * forward[2],
            right[0] * forward[1] - right[1] * forward[0],
        )
        val toPoint = DoubleArray(3) { point[it] - eye[it] }
        return -toPoint.dot(up) / toPoint.dot(forward)
    }

    private fun DoubleArray.dot(other: DoubleArray) = indices.sumOf { this[it] * other[it] }
    private fun DoubleArray.normalized(): DoubleArray {
        val length = sqrt(dot(this))
        return DoubleArray(size) { this[it] / length }
    }

    private fun frontPoint(orbit: StretchOrbit, mirror: Boolean): DoubleArray {
        val yaw = Math.toRadians(orbit.azimuth)
        val x = if (mirror) -0.1 else 0.1
        return doubleArrayOf(x + 0.3 * kotlin.math.sin(yaw), 0.9, 0.3 * kotlin.math.cos(yaw))
    }

    @Test
    fun dragDownRaisesTheCameraAndDragUpLowersIt() {
        val down = control().apply { startDrag(); drag(530f, 560f, width) }
        assertTrue(down.orbit.elevation > StretchOrbit().elevation)
        val up = control().apply { startDrag(); drag(530f, 440f, width) }
        assertTrue(up.orbit.elevation < StretchOrbit().elevation)
        val front = frontPoint(StretchOrbit(), mirror = false)
        assertTrue(screenY(down.orbit, front) > screenY(StretchOrbit(), front))
    }

    @Test
    fun surfaceUnderTheFingerFollowsADragToTheRightWithMirrorOffAndOn() {
        for (mirror in listOf(false, true)) {
            val control = control().apply { startDrag() }
            val before = control.orbit
            val point = frontPoint(before, mirror)
            control.drag(560f, 500f, width)
            assertTrue("mirror=$mirror", screenX(control.orbit, mirror, point) > screenX(before, mirror, point))
        }
    }

    @Test
    fun oneViewWidthTurnsHalfARoundWithTheSameRateOnBothAxes() {
        val control = control().apply { startDrag() }
        val before = control.orbit
        control.drag(530f + width, 500f, width)
        assertEquals(180.0, abs(signedTurn(before.azimuth, control.orbit.azimuth)), 1e-9)
        val vertical = control().apply { startDrag() }
        vertical.drag(530f, 554f, width)
        assertEquals(StretchOrbit().elevation + 9.0, vertical.orbit.elevation, 1e-9)
    }

    @Test
    fun firstMovePastTheSlopTurnsNoMoreThanThatMove() {
        val control = control()
        control.press(0f, 0f)
        assertEquals(StretchDrag.IDLE, control.drag(5f, 0f, width))
        assertEquals(StretchOrbit(), control.orbit)
        assertEquals(StretchDrag.STARTED, control.drag(30f, 0f, width))
        val turned = abs(signedTurn(StretchOrbit().azimuth, control.orbit.azimuth))
        assertTrue("turned $turned", turned <= 25.0 * 180.0 / width + 1e-9)
        assertEquals(StretchDrag.TURNED, control.drag(40f, 0f, width))
    }

    @Test
    fun dragStartIsReportedOnceSoTheViewClaimsTheGestureOnce() {
        val control = control()
        control.press(0f, 0f)
        val results = listOf(10f, 25f, 40f, 60f).map { control.drag(it, 0f, width) }
        assertEquals(listOf(StretchDrag.IDLE, StretchDrag.STARTED, StretchDrag.TURNED, StretchDrag.TURNED), results)
    }

    @Test
    fun releaseAtSpeedGlidesTheSameWayAndRestsWithinSevenTenthsOfASecond() {
        val control = control().apply { startDrag(); drag(600f, 500f, width) }
        val released = control.orbit
        val start = 1_000_000_000L
        control.release(2_000f, 0f, width, start)
        assertTrue(control.animating)
        var previous = 0.0
        var time = start + frameNanos
        while (time <= start + 700_000_000L) {
            control.frame(time)
            val turned = signedTurn(released.azimuth, control.orbit.azimuth)
            assertTrue("reversed at ${time - start}", turned <= previous + 1e-9)
            previous = turned
            time += frameNanos
        }
        assertTrue(previous < -10.0)
        assertFalse(control.animating)
        val rest = control.orbit
        assertFalse(control.frame(time + frameNanos))
        assertEquals(rest, control.orbit)
    }

    @Test
    fun releaseWithoutSpeedDoesNotGlide() {
        val control = control().apply { startDrag(); drag(600f, 500f, width) }
        val released = control.orbit
        control.release(0f, 0f, width, 1_000_000_000L)
        assertFalse(control.animating)
        assertFalse(control.frame(1_008_000_000L))
        assertEquals(released, control.orbit)
    }

    @Test
    fun tapWithoutDragDoesNotGlide() {
        val control = control()
        control.press(10f, 10f)
        control.release(3_000f, 3_000f, width, 1_000_000_000L)
        assertFalse(control.animating)
    }

    @Test
    fun touchDuringAGlideStopsItInThatFrame() {
        val control = control().apply { startDrag(); drag(600f, 500f, width) }
        val start = 1_000_000_000L
        control.release(3_000f, 0f, width, start)
        control.frame(start + 200_000_000L)
        val held = control.orbit
        control.press(300f, 300f)
        assertFalse(control.animating)
        assertFalse(control.frame(start + 208_000_000L))
        assertEquals(held, control.orbit)
    }

    @Test
    fun glideStartsAtTheFirstFrameWhenTheReleaseTimeIsFromAnotherClock() {
        val control = control().apply { startDrag(); drag(600f, 500f, width) }
        val released = control.orbit
        control.release(3_000f, 0f, width, 50_000_000_000L)
        control.frame(1_000_000_000L)
        assertEquals(released, control.orbit)
        control.frame(1_100_000_000L)
        assertTrue(signedTurn(released.azimuth, control.orbit.azimuth) < 0.0)
    }

    @Test
    fun elevationStaysInsideItsLimitsAndSlowsNearThem() {
        val down = control().apply { startDrag(); drag(530f, 50_000f, width) }
        assertTrue(down.orbit.elevation <= 89.0)
        assertTrue(down.orbit.elevation > 88.0)
        val up = control().apply { startDrag(); drag(530f, -50_000f, width) }
        assertTrue(up.orbit.elevation >= -10.0)
        assertTrue(up.orbit.elevation < -9.0)
        fun step(elevation: Double, degrees: Double) =
            StretchOrbit(elevation = elevation).turn(0.0, degrees).elevation - elevation
        assertEquals(1.0, step(50.0, 1.0), 1e-9)
        assertTrue(step(82.0, 1.0) < 1.0)
        assertTrue(step(87.0, 1.0) < step(82.0, 1.0))
        assertTrue(step(-8.0, -1.0) > step(-4.0, -1.0))
        assertEquals(-1.0, step(88.5, -1.0), 1e-9)
        assertEquals(StretchOrbit(elevation = 89.0), StretchOrbit(elevation = 89.0).turn(0.0, 30.0))
    }

    @Test
    fun glideIntoTheTopLimitRestsWithoutAReversal() {
        val control = control().apply { startDrag(); drag(530f, 900f, width) }
        val start = 1_000_000_000L
        control.release(0f, 9_000f, width, start)
        var previous = control.orbit.elevation
        var time = start
        while (time <= start + 700_000_000L) {
            control.frame(time)
            val elevation = control.orbit.elevation
            assertTrue("reversed at ${time - start}", elevation >= previous - 1e-12)
            assertTrue(elevation <= 89.0)
            previous = elevation
            time += frameNanos
        }
        assertFalse(control.animating)
    }

    @Test
    fun noTurnDuringAPinchAndNoJumpWhenOneFingerLifts() {
        val control = control().apply { startDrag(100f, 100f) }
        control.pinch()
        val pinched = control.orbit
        assertEquals(StretchDrag.IDLE, control.drag(400f, 400f, width))
        control.zoom(1.25)
        assertEquals(pinched.azimuth, control.orbit.azimuth, 0.0)
        assertEquals(pinched.elevation, control.orbit.elevation, 0.0)
        control.remain(900f, 900f)
        control.drag(905f, 902f, width)
        assertEquals(pinched.azimuth, control.orbit.azimuth, 0.0)
        assertEquals(pinched.elevation, control.orbit.elevation, 0.0)
        assertEquals(StretchDrag.STARTED, control.drag(930f, 900f, width))
        val moved = abs(signedTurn(pinched.azimuth, control.orbit.azimuth))
        assertTrue("moved $moved", moved <= 25.0 * 180.0 / width + 1e-9)
    }

    @Test
    fun dragDuringAResetTakesOverAtOnce() {
        val control = control().apply { startDrag(); drag(800f, 500f, width) }
        control.release(0f, 0f, width, 0L)
        control.reset()
        control.frame(1_000_000_000L)
        control.frame(1_100_000_000L)
        val midway = control.orbit
        assertTrue(control.animating)
        control.press(500f, 500f)
        assertEquals(StretchDrag.STARTED, control.drag(530f, 500f, width))
        assertFalse(control.animating)
        assertEquals(midway, control.orbit)
        assertFalse(control.frame(1_108_000_000L))
    }

    @Test
    fun resetStillEasesHomeInThreeTenthsOfASecond() {
        val control = control().apply { startDrag(); drag(800f, 600f, width) }
        control.release(0f, 0f, width, 0L)
        control.reset()
        control.frame(1_000_000_000L)
        control.frame(1_150_000_000L)
        assertTrue(control.orbit != StretchOrbit())
        control.frame(1_300_000_000L)
        assertEquals(StretchOrbit(), control.orbit)
        assertFalse(control.animating)
        assertFalse(control.frame(1_308_000_000L))
    }

    @Test
    fun pinchTakesOverBeforeTheNextResetFrame() {
        val control = control()
        control.zoom(1.3)
        control.reset()
        control.frame(0)
        control.pinch()
        assertFalse(control.frame(180_000_000))
        assertEquals(1.0 / 1.3, control.orbit.distance, 1e-8)
    }

    @Test
    fun eachStretchResetsToItsOwnViewOnEitherSide() {
        val views = mapOf(
            "hipflexor" to (316.0 to 12.0), "wgs" to (56.0 to 14.0),
            "needle" to (316.0 to 18.0), "ninety" to (335.0 to 32.0),
            "catcow" to (79.0 to 10.0), "fold" to (118.0 to 12.0),
            "elephant" to (126.0 to 14.0), "plow" to (76.0 to 10.0),
            "shoulderir" to (148.0 to 9.0), "unknown" to (328.0 to 12.0),
        )
        val control = control()
        for ((clip, angles) in views) {
            for (mirror in listOf(false, true)) {
                control.select(clip, mirror)
                val (yaw, pitch) = angles
                val expected = StretchOrbit(if (mirror) 360.0 - yaw else yaw, pitch)
                assertEquals(clip, expected, control.orbit)
                control.zoom(1.5)
                control.reset()
                control.frame(0)
                control.frame(150_000_000)
                control.mirror()
                control.frame(300_000_000)
                assertEquals(expected.copy(azimuth = 360.0 - expected.azimuth), control.orbit)
                assertFalse(control.animating)
            }
        }
    }

    @Test
    fun aNewClipStopsBothGlideAndReset() {
        val control = control()
        control.select("plow", false)
        control.startDrag()
        control.drag(800f, 600f, width)
        control.release(750f, 0f, width, 0)
        assertTrue(control.animating)
        control.select("needle", true)
        assertFalse(control.frame(70_000_000))
        assertEquals(StretchOrbit(44.0, 18.0), control.orbit)
        control.zoom(1.5)
        control.reset()
        control.frame(0)
        control.select("plow", false)
        assertFalse(control.frame(170_000_000))
        assertEquals(StretchOrbit(76.0, 10.0), control.orbit)
        control.startDrag()
        assertEquals(StretchDrag.TURNED, control.drag(700f, 500f, width))
    }
}
