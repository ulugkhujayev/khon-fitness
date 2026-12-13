package dev.mirzohidkhon.khonfitness.ui.components

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class Stretch3dMotionTest {
    @Test
    fun alternateLegsFadeAtTheChangeOfSupport() {
        assertEquals(0f, stretchDepth(0f), 0f)
        assertEquals(1f, stretchDepth(.5f), 0f)
        assertEquals(0f, stretchDepth(1f), 0f)
        assertEquals(0f, elephantGlow(stretchDepth(.25f)), 0f)
        assertEquals(0f, elephantGlow(stretchDepth(.75f)), 0f)
        assertEquals(1f, elephantGlow(0f), 0f)
        assertEquals(0f, elephantGlow(.5f), 0f)
        for (step in 1..50) {
            val pose = step / 100f
            assertEquals(elephantGlow(pose), elephantGlow(1f - pose), .00001f)
            assertTrue(elephantGlow(pose) <= elephantGlow(pose - .01f))
        }
    }

    @Test
    fun orbitWrapsInBothDirectionsAndLimitsElevation() {
        val home = StretchOrbit()
        assertEquals(home, home.turn(720.0, 0.0))
        assertEquals(355.0, home.turn(-333.0, 0.0).azimuth, 0.0)
        assertEquals(5.0, home.turn(37.0, 0.0).azimuth, 0.0)
        assertEquals(-10.0, home.turn(0.0, -100.0).elevation, 0.01)
        assertEquals(89.0, home.turn(0.0, 1_000.0).elevation, 1e-9)
        assertTrue(home.turn(0.0, 100.0).elevation in 88.0..89.0)
    }

    @Test
    fun pinchChangesDistanceWithinLimits() {
        val home = StretchOrbit()
        assertEquals(0.8, home.zoom(1.25).distance, 0.0001)
        assertEquals(0.6, home.zoom(8.0).distance, 0.0)
        assertEquals(2.0, home.zoom(0.1).distance, 0.0)
        val eye = home.zoom(1.25).eye(3.0)
        assertEquals(2.4, sqrt(eye.sumOf { it * it }), 0.0001)
    }

    @Test
    fun resetUsesTheShortTurnAndFinishesAtThreeHundredMilliseconds() {
        val start = StretchOrbit(20.0, 80.0, 2.0)
        assertEquals(start, start.resetAt(0))
        assertEquals(StretchOrbit(354.0, 46.0, 1.5), start.resetAt(150_000_000))
        assertEquals(StretchOrbit(), start.resetAt(300_000_000))
        assertEquals(StretchOrbit(), start.resetAt(400_000_000))
    }

    @Test
    fun poseUsesTheAuthoredPaceInBothDirections() {
        val samples = mapOf(
            0L to 0f, 800L to .25f, 2000L to .5f, 3200L to .75f,
            4000L to 0f, 4800L to .25f, 6000L to .5f, 7200L to .75f,
        )
        val timing = pacedCycle()
        samples.forEach { (millis, pose) ->
            assertEquals("at ${millis}ms", pose, timing.pose(millis * 1_000_000), .0001f)
        }
    }

    private fun pacedCycle() = StretchTiming(
        intArrayOf(0, 2000, 0, 2000),
        IntArray(61) { i ->
            when {
                i <= 15 -> 2000 * i / 15
                i <= 45 -> 2000 + 6000 * (i - 15) / 30
                else -> 8000 + 2000 * (i - 45) / 15
            }
        },
    )

    @Test
    fun movementSpeedIsContinuousWhenTheKeySpacingChanges() {
        val timing = pacedCycle()
        for (key in listOf(800_000_000L, 3_200_000_000L)) {
            val here = timing.pose(key)
            val before = here - timing.pose(key - 250_000)
            val after = timing.pose(key + 250_000) - here
            assertEquals(1f, before / after, .01f)
        }
    }

    @Test
    fun clockKeepsThePoseAcrossPauseSeekAndResume() {
        val clock = StretchPlaybackClock()
        val timing = StretchTiming(intArrayOf(0, 3200, 0, 3200), IntArray(61) { it * 10_000 / 60 })
        clock.advance(1_000_000_000)
        clock.advance(2_600_000_000)
        val pausedAt = clock.elapsedNanos
        assertEquals(.25f, timing.pose(pausedAt), .0001f)
        clock.suspend()
        clock.advance(12_600_000_000)
        assertEquals(pausedAt, clock.elapsedNanos)
        clock.advance(13_000_000_000)
        assertEquals(.3125f, timing.pose(clock.elapsedNanos), .0001f)
        clock.seek(3_200_000_000)
        clock.advance(19_000_000_000)
        assertEquals(.5f, timing.pose(clock.elapsedNanos), .0001f)
        clock.restart()
        clock.advance(20_000_000_000)
        assertEquals(0L, clock.elapsedNanos)
    }

    @Test
    fun slowerScreensCanSkipSliderRepaintsWithoutSkippingPosesOrSeeks() {
        val timeline = StretchTimeline()
        val control = StretchOrbitControl(20.0, 150.0)
        val timing = pacedCycle()
        timeline.select("fold", false, timing, control)
        timeline.clock.advance(0)
        timeline.clock.advance(33_000_000)
        timeline.frame(control.orbit, false, limitProgress = true)
        assertEquals(0f, timeline.progress, 0f)
        assertTrue(timing.pose(timeline.clock.elapsedNanos) > 0f)
        timeline.clock.advance(66_000_000)
        timeline.frame(control.orbit, false, limitProgress = true)
        assertEquals(.0165f, timeline.progress, .00001f)
        timeline.clock.advance(85_000_000)
        timeline.frame(control.orbit, false)
        assertEquals(.02125f, timeline.progress, .00001f)
        timeline.seek(.999f)
        assertEquals(.999f, timeline.progress, .00001f)
        timeline.clock.advance(100_000_000)
        timeline.clock.advance(110_000_000)
        timeline.frame(control.orbit, false, limitProgress = true)
        assertEquals(.0015f, timeline.progress, .00001f)
    }

    @Test
    fun rotationRestoresElapsedTimeAndCameraOnlyForTheSameStretch() {
        val control = StretchOrbitControl(20.0, 150.0)
        val timeline = StretchTimeline()
        val timing = StretchTiming.fallback
        timeline.select("needle", true, timing, control)
        timeline.seek(.31f)
        val view = control.orbit.turn(35.0, 24.0).zoom(1.24)
        timeline.frame(view, true)
        val saved = with(StretchTimeline.Saver) { SaverScope { true }.save(timeline) }
        val restored = checkNotNull(StretchTimeline.Saver.restore(checkNotNull(saved)))
        restored.select("needle", true, timing, control)
        assertEquals(view, control.orbit)
        assertEquals(timeline.clock.elapsedNanos, restored.clock.elapsedNanos)
        assertEquals(.31f, restored.progress, .0001f)
        restored.clock.advance(8_000_000_000)
        assertEquals(timeline.clock.elapsedNanos, restored.clock.elapsedNanos)
        restored.select("plow", false, timing, control)
        assertEquals(0L, restored.clock.elapsedNanos)
        assertEquals(stretchHome("plow"), control.orbit)
        restored.select("needle", false, timing, control)
        assertEquals(0f, restored.progress, 0f)
        assertEquals(stretchHome("needle"), control.orbit)
    }

    @Test
    fun breathingAndBlinksUseThePlaybackClock() {
        val pose = FloatArray(2)
        expressionAt(0, pose)
        assertArrayEquals(floatArrayOf(0f, 0f), pose, 0f)
        expressionAt(2_148_000_000, pose)
        assertTrue(pose[0] > .99f && pose[1] > .99f)
        expressionAt(2_280_000_000, pose)
        assertEquals(0f, pose[1], 0f)
        var largest = 0f
        for (i in 0..2400) {
            val previous = pose[1]
            expressionAt(i * 5_000_000L, pose)
            largest = maxOf(largest, kotlin.math.abs(pose[1] - previous))
            assertTrue(pose.all { it in 0f..1f })
        }
        assertTrue(largest < .1f)
    }

    @Test
    fun stillFramesUseMoreDetailWithoutIncreasingThePlaybackLoad() {
        assertEquals(1.5f, stretchRenderScale(1080, 1508, .8f, still = true), 0f)
        assertEquals(1.5f, stretchRenderScale(1508, 1080, 1f, still = true), 0f)
        assertEquals(1.2f, stretchRenderScale(1080, 1920, .8f, still = true), 0f)
        assertEquals(1f, stretchRenderScale(1440, 2600, .67f, still = true), 0f)
        assertEquals(.8f, stretchRenderScale(1080, 1508, .8f, still = false), 0f)
        assertEquals(1f, stretchRenderScale(720, 1200, .67f, still = false), 0f)
        assertEquals(1f, stretchRenderScale(640, 480, .67f, still = false), 0f)
    }

    @Test
    fun resolutionRespondsToSustainedSlowFramesOnly() {
        val cadence = StretchResolution()
        repeat(180) { step -> assertFalse(cadence.observe(step * 16_666_667L)) }
        assertEquals(1f, cadence.scale, 0f)
        repeat(13) { assertFalse(cadence.observe(90_000_000L)) }
        repeat(20) { step -> assertFalse(cadence.observe(step * 50_000_000L)) }
        repeat(20) { step -> assertFalse(cadence.observe(3_000_000_000 + step * 50_000_000L)) }
        repeat(20) { step -> assertFalse(cadence.observe(4_000_000_000 + step * 50_000_000L)) }
        assertTrue(cadence.observe(5_000_000_000))
        assertEquals(.67f, cadence.scale, 0f)
        assertFalse(cadence.observe(5_050_000_000))
    }

    @Test
    fun standInLoopsAtItsOwnDuration() {
        assertEquals(0.9f, standInPoseSeconds(900_000_000, 2f), 0.0001f)
        assertEquals(0f, standInPoseSeconds(2_000_000_000, 2f), 0.0001f)
        assertEquals(0.25f, standInPoseSeconds(4_250_000_000, 2f), 0.0001f)
    }

    @Test
    fun mirrorChangesOnlyTheXDiagonal() {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        assertArrayEquals(identity, stretchMirrorTransform(false), 0f)
        identity[0] = -1f
        assertArrayEquals(identity, stretchMirrorTransform(true), 0f)
    }

    @Test
    fun modelSelectionPrefersTheRealModel() {
        val paths = mutableListOf<String>()
        val model = checkNotNull(selectStretchModel { path -> paths.add(path); "real" })
        assertFalse(model.isStandIn)
        assertEquals("real", model.data)
        assertEquals(listOf("stretch_3d/man.glb"), paths)
    }

    @Test
    fun modelSelectionFallsBackOnlyWhenTheRealModelIsAbsent() {
        val model = checkNotNull(selectStretchModel { path ->
            "fallback".takeIf { path == "stretch_3d/cesium-man.glb" }
        })
        assertTrue(model.isStandIn)
        assertEquals("fallback", model.data)
        assertNull(selectStretchModel<String> { null })
    }
}
