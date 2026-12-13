package dev.mirzohidkhon.khonfitness.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StretchGeometryTest {
    private val root = File("src/main/assets/stretch_3d")
    private val avatar by lazy { StretchGeometry(ByteBuffer.wrap(File(root, "man.glb").readBytes())) }

    @Test
    fun aLateLoadOrRendererChangeKeepsTheTimerPosition() {
        val timeline = StretchTimeline()
        val camera = StretchOrbitControl(20.0, 150.0)
        val timing = avatar.stages.getValue("wgs").timing
        for (seconds in listOf(7.5, 8.25, 10.0)) {
            val cycle = (seconds * 4 / 20 % 1).toFloat()
            timeline.follow(cycle)
            repeat(2) {
                timeline.select("wgs", true, timing, camera)
                assertEquals(cycle, timeline.cycle, .00001f)
                val pose = timing.pose(timeline.clock.elapsedNanos)
                when (seconds) {
                    7.5 -> assertEquals(.5f, pose, .00001f)
                    8.25 -> assertTrue(pose > .5f)
                    10.0 -> assertEquals(0f, pose, .00001f)
                }
            }
        }
    }

    @Test
    fun halfOfEachRepetitionReachesTheAuthoredHoldOnBothSides() {
        for ((name, stage) in avatar.stages) {
            val timeline = StretchTimeline()
            val camera = StretchOrbitControl(20.0, 150.0)
            for (mirror in listOf(false, true)) {
                timeline.select(name, mirror, stage.timing, camera)
                timeline.follow(.5f)
                assertEquals(.5f, timeline.cycle, .00001f)
                assertEquals(name, .5f, stage.timing.pose(timeline.clock.elapsedNanos), .00001f)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fallbackKeepsOppositeSidesOfTheElephantMask() {
        val image = Bitmap.createBitmap(16, 4, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.WHITE)
        val masks = StretchGlow.separateLegs(image)
        val other = checkNotNull(masks.alternate)
        try {
            for (x in 0 until image.width) {
                assertEquals(if (x < 4) Color.WHITE else Color.BLACK, masks.primary.getPixel(x, 1))
                assertEquals(if (x < 4) Color.BLACK else Color.WHITE, other.getPixel(x, 1))
            }
        } finally {
            masks.recycle()
        }
        assertTrue(image.isRecycled && other.isRecycled)
    }

    @Test
    fun allNineAnimationsHaveTheirOwnMotionAndPlayTwiceWithoutJumping() = runBlocking {
        assertEquals(Figures.keys.toSet(), avatar.stages.keys)
        val signatures = mutableSetOf<Int>()
        for ((name, stage) in avatar.stages) {
            val frames = avatar.bake(name)
            assertTrue(name, frames.body.all { it.isFinite() })
            assertTrue(name, frames.transforms.all { part -> part.all { it.isFinite() } })
            assertTrue(name, signatures.add(frames.body.contentHashCode()))
            for (type in listOf("glow", "shade", "light")) {
                assertTrue(name, File(root, "$type/$name.png").length() > 100)
            }
            val span = avatar.bodyCount * StretchGeometry.STRIDE
            val end = (StretchGeometry.KEYS - 1) * span
            var separation = 0f
            for (i in 0 until span step StretchGeometry.STRIDE) {
                for (k in i..i + 2) {
                    assertEquals("$name open loop", frames.body[k], frames.body[end + k], .00001f)
                    separation = maxOf(separation, abs(frames.body[end / 4 + k] - frames.body[3 * end / 4 + k]))
                }
            }
            assertTrue("$name release retraces the entry", separation > .015f)
            val timing = stage.timing
            var last = 0f
            var previousTime = 0f
            var peaks = 0
            var resets = 0
            for (step in 0..2000) {
                val time = timing.pose(timing.periodNanos * step / 1000)
                if (step % 1000 == 0) assertEquals(name, 0f, time, 0f)
                else assertTrue("Stopped at $name $step", time > previousTime)
                val current = stretchDepth(time)
                assertTrue("$name at $step", current in 0f..1f && abs(current - last) < .01f)
                if (current >= .99 && last < .99) peaks++
                if (current <= .01 && last > .01) resets++
                previousTime = time
                last = current
            }
            assertEquals(name, 2, peaks)
            assertEquals(name, 2, resets)
            assertEquals(name, 0f, last, 0f)
        }
    }

    @Test
    fun bothEyesTurnWithTheReachAndTheEyelidsStillClose() = runBlocking {
        val frames = avatar.bake("wgs")
        assertEquals(3, frames.transforms.size)
        val expression = FloatArray(2)
        for (i in 1..2) {
            val head = frames.transforms[0]
            val eye = frames.transforms[i]
            val lateral = (0 until StretchGeometry.KEYS).map { key ->
                val start = key * 16
                (0..2).sumOf { k -> (eye[start + 8 + k] * head[start + k]).toDouble() }
            }
            assertTrue(lateral.max() - lateral.min() > .1)
            assertEquals(lateral.first(), lateral.last(), 1e-6)
        }
        frames.stage.expressions(0L, .5f, expression)
        assertTrue(expression[1] in .01f..0.21f)
        frames.stage.expressions(2_148_000_000L, .5f, expression)
        assertEquals(1f, expression[1], 1e-6f)
    }

    @Test
    fun neckFollowsTheHeadOnBothSidesOfEachTextureSeam() = runBlocking {
        val row = StretchGeometry.STRIDE
        val p = avatar.portrait
        val pins = (0 until avatar.bodyCount).filter { p[it * row + 1] != 0f }
        assertEquals(26, pins.size)
        val border = pins.map { i ->
            (avatar.bodyCount until p.size / row).single { j ->
                (0..5).all { k -> abs(p[i * row + k] - p[j * row + k]) < 1e-6f }
            }
        }
        assertEquals(24, border.distinct().size)
        for (i in border) {
            for (k in 6..8) assertEquals(0f, p[i * row + k], 0f)
            assertTrue(avatar.muscles[i * 2 + 1] > .998f)
        }
        for (clip in avatar.stages.keys) {
            val frames = avatar.bake(clip)
            for (frame in 0 until StretchGeometry.KEYS) {
                for (pin in pins) {
                    val source = pin * row
                    val body = (frame * avatar.bodyCount + pin) * row
                    for (k in 0..2) {
                        val h = frame * 16 + k
                        val m = frames.transforms.first()
                        val expected = m[h] * p[source] + m[h + 4] * p[source + 1] +
                            m[h + 8] * p[source + 2] + m[h + 12]
                        assertEquals("$clip at $frame", expected, frames.body[body + k], 1e-6f)
                        assertEquals(0f, frames.body[body + 6 + k], 0f)
                    }
                }
            }
        }
    }

    @Test
    fun faceAndEyesMoveContinuouslyAcrossEveryKeyAndTheLoopBoundary() = runBlocking {
        val start = FloatArray(16)
        val before = FloatArray(16)
        val after = FloatArray(16)
        for (name in avatar.stages.keys) {
            val frames = avatar.bake(name)
            val last = StretchGeometry.KEYS - 1
            for (part in frames.transforms.indices) for (key in 0..last) {
                frames.transformAt(part, key % last, 0f, start)
                frames.transformAt(part, (key + last - 1) % last, .998f, before)
                frames.transformAt(part, key % last, .002f, after)
                for (i in start.indices) {
                    assertEquals(frames.transforms[part][key * 16 + i], start[i], 1e-6f)
                    assertEquals("$name key $key", start[i] - before[i], after[i] - start[i], .000004f)
                }
            }
        }
    }

    @Test
    fun cameraContainsTheMovingBodyAndTheNewHeadOnBothSides() = runBlocking {
        val partAt = IntArray(avatar.portrait.size / StretchGeometry.STRIDE)
        for ((part, span) in avatar.portraitParts.withIndex()) {
            for (index in span.start until span.start + span.count) {
                partAt[avatar.indices[index].toInt() and 0xffff] = part
            }
        }
        for (key in avatar.stages.keys) {
            val frames = avatar.bake(key)
            val home = stretchHome(key)
            val samples = listOf(
                home to .58, home to .85, StretchOrbit(13.0, 12.0) to 1.0,
                StretchOrbit(180.0, 6.0) to 1.8, StretchOrbit(275.0, 64.0) to .5,
            )
            val points = FloatArray(avatar.portrait.size / StretchGeometry.STRIDE * 3)
            var largest = 0.0
            for (frame in 0 until StretchGeometry.KEYS) {
                val offset = frame * avatar.bodyCount * StretchGeometry.STRIDE
                for (i in 0 until avatar.bodyCount) {
                    val index = offset + i * StretchGeometry.STRIDE
                    for (k in 0..2) points[i * 3 + k] = frames.body[index + k] + frames.body[index + 6 + k]
                }
                for (i in avatar.bodyCount until points.size / 3) {
                    val m = frames.transforms[partAt[i]]
                    val j = i * StretchGeometry.STRIDE
                    val p = avatar.portrait
                    for (k in 0..2) {
                        val b = frame * 16 + k
                        points[i * 3 + k] = m[b] * p[j] + m[b + 4] * p[j + 1] + m[b + 8] * p[j + 2] + m[b + 12]
                    }
                }
                var contact = Float.POSITIVE_INFINITY
                for (i in 1 until points.size step 3) contact = minOf(contact, points[i])
                assertTrue("$key frame $frame floor $contact", contact in 0f..0.003f)
                for ((pose, aspect) in samples) {
                    val fill = projected(points, frames.stage, pose, frame, aspect, false)
                    val other = projected(points, frames.stage, pose.copy(azimuth = -pose.azimuth), frame, aspect, true)
                    assertEquals("$key mirrored frame $frame", fill, other, 1e-6)
                    assertTrue("$key frame $frame projected fill $fill", fill in .15..0.965)
                    largest = maxOf(largest, fill)
                }
            }
            assertTrue("$key never fills the frame", largest > .74)
        }
    }

    @Test
    fun returningToTheSameStretchRestoresEveryJointAndTheSameCamera() = runBlocking {
        val first = avatar.bake("needle")
        avatar.bake("plow")
        avatar.bake("shoulderir")
        val last = avatar.bake("needle")
        assertTrue(first.body.contentEquals(last.body))
        assertTrue(first.transforms.contentDeepEquals(last.transforms))
        assertEquals(first.stage.frame(stretchHome("needle"), true, .7, 1f),
            last.stage.frame(stretchHome("needle"), true, .7, 1f))
    }

    private fun projected(
        points: FloatArray,
        stage: StretchStage,
        orbit: StretchOrbit,
        key: Int,
        aspect: Double,
        mirror: Boolean,
    ): Double {
        val frame = stage.frame(orbit, mirror, aspect, key.toFloat() / (StretchGeometry.KEYS - 1))
        val yaw = Math.toRadians(orbit.azimuth)
        val pitch = Math.toRadians(orbit.elevation)
        val x = cos(yaw)
        val z = sin(yaw)
        val v = sin(pitch)
        val u = cos(pitch)
        val tangent = tan(Math.toRadians(STRETCH_FOV_DEGREES / 2))
        val horizontal = tangent * maxOf(1.0, aspect)
        val vertical = tangent * maxOf(1.0, 1.0 / aspect)
        var fill = 0.0
        for (i in points.indices step 3) {
            val dx = (if (mirror) -points[i] else points[i]) - frame.x
            val dy = points[i + 1] - frame.y
            val dz = points[i + 2] - frame.z
            val depth = dx * z + dz * x
            val distance = frame.distance - (depth * u + dy * v)
            if (distance < STRETCH_NEAR_PLANE) return Double.POSITIVE_INFINITY
            val screenX = abs(dx * x - dz * z) / (horizontal * distance)
            val screenY = abs(dy * u - depth * v) / (vertical * distance)
            fill = maxOf(fill, screenX, screenY)
        }
        return fill
    }
}
