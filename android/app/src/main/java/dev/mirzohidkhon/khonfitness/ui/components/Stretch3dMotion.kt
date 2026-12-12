package dev.mirzohidkhon.khonfitness.ui.components

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin

internal fun stretchDepth(pose: Float): Float = 1f - abs(2f * pose - 1f)

internal fun elephantGlow(pose: Float): Float {
    val t = (abs(pose - .5f) / .3f).coerceAtMost(1f)
    return t * t * (3f - 2f * t)
}

internal data class StretchOrbit(
    val azimuth: Double = 328.0,
    val elevation: Double = 12.0,
    val distance: Double = 1.0,
) {
    fun turn(horizontal: Double, vertical: Double) = copy(
        azimuth = wrapDegrees(azimuth + horizontal),
        elevation = softElevation(elevation, vertical),
    )

    fun zoom(scale: Double) = copy(distance = (distance / scale).coerceIn(0.6, 2.0))

    fun eye(defaultDistance: Double): DoubleArray {
        val yaw = Math.toRadians(azimuth)
        val pitch = Math.toRadians(elevation)
        val radius = defaultDistance * distance
        return doubleArrayOf(
            radius * cos(pitch) * sin(yaw),
            radius * sin(pitch),
            radius * cos(pitch) * cos(yaw),
        )
    }

    fun resetAt(elapsedNanos: Long, home: StretchOrbit = StretchOrbit()): StretchOrbit {
        if (elapsedNanos >= 300_000_000L) return home
        val fraction = ease(elapsedNanos.coerceAtLeast(0L) / 300_000_000.0)
        val turn = wrapDegrees(home.azimuth - azimuth + 180.0) - 180.0
        return StretchOrbit(
            azimuth = wrapDegrees(azimuth + turn * fraction),
            elevation = elevation + (home.elevation - elevation) * fraction,
            distance = distance + (home.distance - distance) * fraction,
        )
    }
}

internal fun stretchHome(figure: String) = when (figure) {
    "hipflexor" -> StretchOrbit(316.0, 12.0)
    "wgs" -> StretchOrbit(56.0, 14.0)
    "needle" -> StretchOrbit(316.0, 18.0)
    "ninety" -> StretchOrbit(335.0, 32.0)
    "catcow" -> StretchOrbit(79.0, 10.0)
    "fold" -> StretchOrbit(118.0, 12.0)
    "elephant" -> StretchOrbit(126.0, 14.0)
    "plow" -> StretchOrbit(76.0, 10.0)
    "shoulderir" -> StretchOrbit(148.0, 9.0)
    else -> StretchOrbit()
}

private fun StretchOrbit.reflected() = copy(azimuth = wrapDegrees(-azimuth))

private fun wrapDegrees(value: Double) = (value % 360.0 + 360.0) % 360.0

internal const val STRETCH_LOWEST_ELEVATION = -10.0
internal const val STRETCH_HIGHEST_ELEVATION = 89.0
internal const val STRETCH_ELEVATION_SOFTNESS = 10.0

private fun softElevation(from: Double, delta: Double): Double {
    if (delta == 0.0) return from
    val direction = sign(delta)
    val limit = if (delta > 0.0) STRETCH_HIGHEST_ELEVATION else STRETCH_LOWEST_ELEVATION
    val edge = limit - direction * STRETCH_ELEVATION_SOFTNESS
    val free = ((edge - from) * direction).coerceAtLeast(0.0)
    val travel = abs(delta)
    val elevation = if (travel <= free) {
        from + delta
    } else {
        val entry = if (free > 0.0) edge else from
        val gap = ((limit - entry) * direction).coerceAtLeast(0.0)
        limit - direction * gap * exp(-(travel - free) / STRETCH_ELEVATION_SOFTNESS)
    }
    return elevation.coerceIn(STRETCH_LOWEST_ELEVATION, STRETCH_HIGHEST_ELEVATION)
}

private fun ease(fraction: Double) = fraction * fraction * (3.0 - 2.0 * fraction)

internal class StretchPlaybackClock {
    var elapsedNanos = 0L
        private set
    private var lastFrame: Long? = null

    fun advance(frameNanos: Long) {
        lastFrame?.let { elapsedNanos += frameNanos - it }
        lastFrame = frameNanos
    }

    fun suspend() {
        lastFrame = null
    }

    fun seek(nanos: Long) {
        elapsedNanos = nanos.coerceAtLeast(0L)
        suspend()
    }

    fun restart() {
        elapsedNanos = 0L
        suspend()
    }
}

internal fun standInPoseSeconds(elapsedNanos: Long, duration: Float): Float =
    ((elapsedNanos / 1_000_000_000.0) % duration).toFloat()

internal fun stretchMirrorTransform(mirror: Boolean) = floatArrayOf(
    if (mirror) -1f else 1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    0f, 0f, 0f, 1f,
)

internal data class StretchModel<T>(val data: T, val isStandIn: Boolean)

internal fun <T> selectStretchModel(read: (String) -> T?): StretchModel<T>? {
    read("stretch_3d/man.glb")?.let { return StretchModel(it, isStandIn = false) }
    return read("stretch_3d/cesium-man.glb")?.let { StretchModel(it, isStandIn = true) }
}


internal const val STRETCH_TURN_DEGREES_PER_WIDTH = 180.0
internal const val STRETCH_GLIDE_NANOS = 600_000_000L
internal const val STRETCH_GLIDE_MAX_DEGREES_PER_SECOND = 900.0
private const val STRETCH_RELEASE_TO_FRAME_NANOS = 100_000_000L

internal enum class StretchDrag { IDLE, STARTED, TURNED }

internal class StretchOrbitControl(private val slop: Double, private val minGlideSpeed: Double) {
    private var home = StretchOrbit()
    var orbit = home
        private set
    val animating: Boolean get() = glide != null || resetFrom != null

    private var anchorX = 0.0
    private var anchorY = 0.0
    private var lastX = 0.0
    private var lastY = 0.0
    private var touching = false
    private var dragging = false
    private var glide: StretchGlide? = null
    private var glideReleased = 0L
    private var glideStarted: Long? = null
    private var resetFrom: StretchOrbit? = null
    private var resetStarted: Long? = null

    fun select(figure: String, mirror: Boolean, initial: StretchOrbit? = null) {
        cancel()
        glide = null
        resetFrom = null
        home = stretchHome(figure).let { if (mirror) it.reflected() else it }
        orbit = initial ?: home
    }

    fun mirror() {
        glide = null
        home = home.reflected()
        orbit = orbit.reflected()
        resetFrom = resetFrom?.reflected()
    }

    fun press(x: Float, y: Float) {
        glide = null
        anchor(x, y)
    }

    fun drag(x: Float, y: Float, width: Int): StretchDrag {
        if (!touching || width <= 0) return StretchDrag.IDLE
        val started = !dragging && hypot(x - anchorX, y - anchorY) > slop
        if (started) {
            dragging = true
            resetFrom = null
        } else if (dragging) {
            val degreesPerPixel = STRETCH_TURN_DEGREES_PER_WIDTH / width
            orbit = orbit.turn((lastX - x) * degreesPerPixel, (y - lastY) * degreesPerPixel)
        }
        if (!dragging) return StretchDrag.IDLE
        lastX = x.toDouble()
        lastY = y.toDouble()
        return if (started) StretchDrag.STARTED else StretchDrag.TURNED
    }

    fun pinch() {
        glide = null
        resetFrom = null
        touching = false
        dragging = false
    }

    fun remain(x: Float, y: Float) = anchor(x, y)

    fun zoom(scale: Double) {
        resetFrom = null
        orbit = orbit.zoom(scale)
    }

    fun release(xSpeed: Float, ySpeed: Float, width: Int, nanos: Long) {
        val wasDragging = dragging
        cancel()
        if (!wasDragging || width <= 0 || hypot(xSpeed, ySpeed) < minGlideSpeed) return
        val degreesPerPixel = STRETCH_TURN_DEGREES_PER_WIDTH / width
        var azimuthSpeed = -xSpeed * degreesPerPixel
        var elevationSpeed = ySpeed * degreesPerPixel
        val speed = hypot(azimuthSpeed, elevationSpeed)
        if (speed > STRETCH_GLIDE_MAX_DEGREES_PER_SECOND) {
            azimuthSpeed *= STRETCH_GLIDE_MAX_DEGREES_PER_SECOND / speed
            elevationSpeed *= STRETCH_GLIDE_MAX_DEGREES_PER_SECOND / speed
        }
        glide = StretchGlide(orbit, azimuthSpeed, elevationSpeed)
        glideReleased = nanos
        glideStarted = null
    }

    fun cancel() {
        touching = false
        dragging = false
    }

    fun reset() {
        glide = null
        if (orbit == home) return
        resetFrom = orbit
        resetStarted = null
    }

    fun frame(nanos: Long): Boolean {
        glide?.let { active ->
            val start = glideStarted
                ?: (if (nanos - glideReleased in 0..STRETCH_RELEASE_TO_FRAME_NANOS) glideReleased else nanos)
                    .also { glideStarted = it }
            val elapsed = nanos - start
            orbit = active.at(elapsed)
            if (elapsed >= STRETCH_GLIDE_NANOS) glide = null
            return true
        }
        val from = resetFrom ?: return false
        val start = resetStarted ?: nanos.also { resetStarted = it }
        orbit = from.resetAt(nanos - start, home)
        if (orbit == home) resetFrom = null
        return true
    }

    private fun anchor(x: Float, y: Float) {
        anchorX = x.toDouble()
        anchorY = y.toDouble()
        lastX = anchorX
        lastY = anchorY
        touching = true
        dragging = false
    }
}

internal class StretchGlide(
    private val from: StretchOrbit,
    private val azimuthSpeed: Double,
    private val elevationSpeed: Double,
) {
    fun at(elapsedNanos: Long): StretchOrbit {
        val duration = STRETCH_GLIDE_NANOS / 1_000_000_000.0
        val left = 1.0 - (elapsedNanos.coerceIn(0L, STRETCH_GLIDE_NANOS) / STRETCH_GLIDE_NANOS.toDouble())
        val seconds = duration / 3.0 * (1.0 - left * left * left)
        return from.turn(azimuthSpeed * seconds, elevationSpeed * seconds)
    }
}
