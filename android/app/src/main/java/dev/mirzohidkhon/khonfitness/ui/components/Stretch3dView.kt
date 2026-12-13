package dev.mirzohidkhon.khonfitness.ui.components

import android.content.Context
import android.content.res.AssetManager
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mirzohidkhon.khonfitness.ui.theme.K
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.lang.ref.WeakReference
import java.nio.ByteBuffer

@Composable
fun Stretch3dView(figure: String, mirror: Boolean, playing: Boolean, modifier: Modifier = Modifier) {
    Stretch3dView(figure, mirror, playing, modifier, resetSignal = 0)
}

internal class StretchTimeline {
    val clock = StretchPlaybackClock()
    var progress by mutableFloatStateOf(0f)
        private set
    var onSeek: ((Float) -> Unit)? = null
    private var clip = ""
    private var mirror = false
    private var orbit = StretchOrbit()
    private var timing = StretchTiming.fallback
    private var target: Float? = null
    val cycle: Float get() = timing.cycleAtProgress(progress)

    fun follow(cycle: Float?): Boolean {
        if (target == cycle) return false
        target = cycle
        if (cycle != null) seek(timing.progressAtCycle(cycle))
        return true
    }

    fun select(name: String, side: Boolean, timing: StretchTiming, control: StretchOrbitControl) {
        val resume = clip == name
        control.select(name, side, orbit.takeIf { resume && mirror == side })
        if (resume) clock.suspend() else clock.restart()
        clip = name
        this.timing = timing
        target?.let { seek(timing.progressAtCycle(it)) }
        frame(control.orbit, side)
    }

    fun frame(view: StretchOrbit, side: Boolean, limitProgress: Boolean = false) {
        orbit = view
        mirror = side
        val next = timing.progress(clock.elapsedNanos)
        if (!limitProgress || next < progress || next - progress >= .01f) progress = next
    }

    fun seek(fraction: Float) {
        val period = timing.periodNanos
        clock.seek((period * fraction.toDouble()).toLong().coerceIn(0, period - 1))
        progress = fraction
    }

    companion object {
        val Saver = listSaver<StretchTimeline, Any>(
            save = {
                listOf(it.clip, it.mirror, it.clock.elapsedNanos, it.orbit.azimuth, it.orbit.elevation, it.orbit.distance)
            },
            restore = {
                StretchTimeline().apply {
                    clip = it[0] as String
                    mirror = it[1] as Boolean
                    clock.seek(it[2] as Long)
                    orbit = StretchOrbit(it[3] as Double, it[4] as Double, it[5] as Double)
                }
            },
        )
    }
}

@Composable
internal fun Stretch3dView(
    figure: String?,
    mirror: Boolean,
    playing: Boolean,
    modifier: Modifier,
    resetSignal: Int,
    onClipNames: ((List<String>) -> Unit)? = null,
    timeline: StretchTimeline = rememberSaveable(saver = StretchTimeline.Saver) { StretchTimeline() },
    kit: String = "lagoon",
    highlight: Boolean = true,
    cycle: Float? = null,
) {
    val assets = LocalContext.current.assets
    var geometry by remember { mutableStateOf<StretchGeometry?>(null) }
    var surface by remember { mutableStateOf<Stretch3dSurface?>(null) }
    var failed by remember(figure) { mutableStateOf(false) }
    val active = surface
    val athlete = geometry
    var fabric by remember { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(kit, athlete) {
        if (athlete == null) return@LaunchedEffect
        fabric = if (kit == "lagoon") athlete.atlas else withContext(Dispatchers.IO) {
            try {
                assets.readStretch("kits/$kit.png")
            } catch (_: IOException) {
                athlete.atlas
            }
        }
    }
    if (failed && athlete == null) {
        Box(modifier.background(K.Studio), contentAlignment = Alignment.Center) {
            Text("3D view unavailable", color = K.Text)
        }
        return
    }
    if (failed || active?.failed == true) {
        StretchFallback(figure, mirror, playing, modifier, resetSignal, onClipNames, timeline, fabric, highlight, cycle)
        return
    }
    LaunchedEffect(assets) {
        try {
            val avatar = withContext(Dispatchers.IO) {
                StretchAthlete.read(assets)
            }
            geometry = avatar
            onClipNames?.invoke(avatar.stages.keys.toList())
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            failed = true
            Log.e("Stretch3dView", "Could not load the athlete", error)
        }
    }
    LaunchedEffect(active, figure, athlete) {
        if (active == null || athlete == null) return@LaunchedEffect
        val name = figure ?: athlete.stages.keys.first()
        try {
            active.select(name, athlete.stages.getValue(name).timing)
            val clip = withContext(Dispatchers.Default) {
                val frames = athlete.bake(name)
                StretchClip(
                    frames,
                    assets.readStretch("glow/$name.png"),
                    assets.readStretch("shade/$name.png"),
                    assets.readStretch("light/$name.png"),
                )
            }
            active.load(clip)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.e("Stretch3dView", "Could not load $name", error)
            failed = true
        }
    }
    LaunchedEffect(active, fabric) {
        if (active != null) fabric?.let(active::setKit)
    }
    DisposableEffect(active, timeline) {
        timeline.onSeek = active?.let { it::seek }
        onDispose { timeline.onSeek = null }
    }
    LifecycleResumeEffect(active) {
        active?.foreground(true)
        onPauseOrDispose { active?.foreground(false) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (athlete != null) {
            AndroidView(
                factory = { Stretch3dSurface(it, athlete, timeline).also { view -> surface = view } },
                modifier = Modifier.fillMaxSize(),
                update = { it.update(mirror, playing, resetSignal, highlight, cycle) },
                onRelease = { it.release() },
            )
        }
        if (active?.presented != true) {
            Box(
                Modifier.fillMaxSize().background(K.Studio),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = K.StudioAccent)
            }
        }
    }
}

private object StretchAthlete {
    private var model = WeakReference<StretchGeometry>(null)

    @Synchronized
    fun read(assets: AssetManager): StretchGeometry =
        model.get() ?: StretchGeometry(ByteBuffer.wrap(assets.readStretch("man.glb"))).also { model = WeakReference(it) }
}

private fun AssetManager.readStretch(name: String) = open("stretch_3d/$name").use { it.readBytes() }

private class Stretch3dSurface(
    context: Context,
    geometry: StretchGeometry,
    private val timeline: StretchTimeline,
) : GLSurfaceView(context) {
    private var movingScale = 1f
    private val scene = StretchRenderer(context.assets, geometry, { scale ->
        post {
            movingScale = scale
            resizeSurface()
        }
    }) { loaded ->
        post {
            if (!released && loaded == null) failed = true
            else if (!released && loaded === clip) {
                presented = true
                playingReady = true
                scheduleFrame()
            }
        }
    }
    private val sharpen = Runnable {
        if (active && !playing && !scheduled && clip != null) resizeSurface(still = true)
    }
    private val choreographer = Choreographer.getInstance()
    private val frame = Choreographer.FrameCallback(::drawFrame)
    private val clock = timeline.clock
    private var clip: StretchClip? = null
    private var playingReady = false
    var presented by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var active = false
    private var playing = false
    private var mirror = false
    private var highlight = true
    private var released = false
    private var scheduled = false
    private var dirty = true

    private var lastResetSignal = 0
    private val gestures = StretchTouch(this, ::invalidateScene, ::scheduleFrame, ::reset)
    private val control = gestures.control

    init {
        contentDescription = "3D view. Drag to turn."
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 0, 24, 0)
        preserveEGLContextOnPause = true
        setRenderer(scene)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = gestures.onTouchEvent(event)

    fun select(name: String, timing: StretchTiming) {
        if (released) return
        cancelFrame()
        gestures.endTouch()
        scene.draw = null
        clip = null
        presented = false
        playingReady = false
        timeline.select(name, mirror, timing, control)
        contentDescription = "3D view of ${Figures.name(name)}. Drag to turn."
    }

    fun load(next: StretchClip) {
        if (released) return
        clip = next
        invalidateScene()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resizeSurface()
    }

    private fun resizeSurface(still: Boolean = false) {
        if (released || width == 0 || height == 0) return
        val scale = stretchRenderScale(width, height, movingScale, still)
        if (scale != 1f) holder.setFixedSize((width * scale).toInt(), (height * scale).toInt())
        else holder.setSizeFromLayout()
    }

    fun setKit(kit: ByteArray) {
        if (!released) {
            scene.kit = kit
            invalidateScene()
        }
    }

    fun seek(fraction: Float) {
        timeline.seek(fraction)
        invalidateScene()
    }

    fun update(mirror: Boolean, playing: Boolean, resetSignal: Int, highlight: Boolean, cycle: Float?) {
        if (timeline.follow(cycle)) invalidateScene()
        if (this.highlight != highlight) {
            this.highlight = highlight
            invalidateScene()
        }
        if (this.mirror != mirror) {
            this.mirror = mirror
            control.mirror()
            invalidateScene()
        }
        if (this.playing != playing) {
            this.playing = playing
            removeCallbacks(sharpen)
            resizeSurface()
            clock.suspend()
            invalidateScene()
        }
        if (lastResetSignal != resetSignal) {
            lastResetSignal = resetSignal
            reset()
        }
    }

    fun foreground(value: Boolean) {
        if (released || active == value) return
        active = value
        clock.suspend()
        if (value) {
            onResume()
            invalidateScene()
        } else {
            cancelFrame()
            onPause()
        }
    }

    fun release() {
        released = true
        cancelFrame()
        gestures.endTouch()
        scene.draw = null
        clip = null
    }

    private fun reset() {
        control.reset()
        scheduleFrame()
    }

    private fun invalidateScene() {
        dirty = true
        scheduleFrame()
    }

    private fun scheduleFrame() {
        if (!released && active && clip != null && !scheduled && !failed &&
            (dirty || playing && playingReady || control.animating)
        ) {
            scheduled = true
            choreographer.postFrameCallback(frame)
        }
    }

    private fun cancelFrame() {
        removeCallbacks(sharpen)
        if (scheduled) choreographer.removeFrameCallback(frame)
        scheduled = false
    }

    private fun drawFrame(frameNanos: Long) {
        scheduled = false
        val current = clip ?: return
        if (!active || released) return
        if (playing && playingReady) {
            clock.advance(frameNanos)
            dirty = true
        }
        if (control.frame(frameNanos)) dirty = true
        if (dirty) {
            if (!playing) {
                removeCallbacks(sharpen)
                resizeSurface()
                if (!control.animating) postDelayed(sharpen, 180L)
            }
            timeline.frame(control.orbit, mirror, limitProgress = playing && movingScale < 1f)
            scene.draw = StretchDraw(current, clock.elapsedNanos, control.orbit, mirror, highlight)
            requestRender()
            dirty = false
        }
        scheduleFrame()
    }
}
