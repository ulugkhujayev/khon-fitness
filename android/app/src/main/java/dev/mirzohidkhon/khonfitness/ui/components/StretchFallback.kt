package dev.mirzohidkhon.khonfitness.ui.components

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.android.filament.Fence
import com.google.android.filament.SwapChain
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.UiHelper
import dev.mirzohidkhon.khonfitness.ui.theme.K
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer

internal class StretchGlow(val primary: Bitmap, val alternate: Bitmap? = null) {
    fun recycle() {
        primary.recycle()
        alternate?.recycle()
    }

    companion object {
        fun separateLegs(mask: Bitmap): StretchGlow {
            val second = checkNotNull(mask.copy(Bitmap.Config.ARGB_8888, true))
            val split = mask.width * .25f
            val paint = Paint()
            Canvas(mask).drawRect(split, 0f, mask.width.toFloat(), mask.height.toFloat(), paint)
            Canvas(second).drawRect(0f, 0f, split, mask.height.toFloat(), paint)
            return StretchGlow(mask, second)
        }
    }
}

@Composable
internal fun StretchFallback(
    figure: String?,
    mirror: Boolean,
    playing: Boolean,
    modifier: Modifier,
    resetSignal: Int,
    onClipNames: ((List<String>) -> Unit)?,
    timeline: StretchTimeline,
    fabric: ByteArray?,
    highlight: Boolean,
) {
    val assets = LocalContext.current.assets
    val source = remember(assets) { lazy { assets.readStretchSource() } }
    var surface by remember { mutableStateOf<FilamentSurface?>(null) }
    var failed by remember(figure) { mutableStateOf(false) }
    val activeSurface = surface

    LaunchedEffect(activeSurface, figure) {
        if (activeSurface == null) return@LaunchedEffect
        var pendingGlow: StretchGlow? = null
        try {
            val (model, names, clip, skin, stage) = withContext(Dispatchers.IO) {
                val (model, names, stages) = source.value
                val productionModel = model?.takeUnless { it.isStandIn }
                val clip = figure ?: names.firstOrNull()
                val stage = stages[clip]
                val skin = if (productionModel != null && clip != null) {
                    pendingGlow = assets.openIfPresent("stretch_3d/glow/$clip.png") {
                        val options = BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                            inPremultiplied = false
                            inMutable = clip == "elephant"
                        }
                        BitmapFactory.decodeStream(it, null, options)?.let { bitmap ->
                            if (clip == "elephant") StretchGlow.separateLegs(bitmap) else StretchGlow(bitmap)
                        }
                    }
                    if (stage != null) null else runCatching { StretchSkinBounds.read(productionModel.data, clip) }
                        .onFailure { Log.w("Stretch3dView", "Skin bounds unreadable for $clip; using the fallback camera fit", it) }
                        .getOrNull()
                } else null
                StretchViewSource(model, names, clip, skin, stage)
            }
            val glow = pendingGlow
            pendingGlow = null
            failed = !activeSurface.load(clip.orEmpty(), model, glow, skin, stage)
            val label = clip?.let { Figures.name(it).takeUnless { name -> name == "No demonstration" } ?: it }
            activeSurface.contentDescription = if (label == null) "3D view. Drag to turn."
            else "3D view of $label. Drag to turn."
            if (!failed) onClipNames?.invoke(names)
        } catch (_: IOException) {
            activeSurface.load(figure.orEmpty(), null, null)
            failed = true
        } finally {
            pendingGlow?.recycle()
        }
    }
    LaunchedEffect(activeSurface, fabric) {
        if (activeSurface == null || fabric == null) return@LaunchedEffect
        val image = withContext(Dispatchers.IO) {
            BitmapFactory.decodeByteArray(fabric, 0, fabric.size)
        }
        if (image != null) activeSurface.setKit(image)
    }
    DisposableEffect(activeSurface, timeline) {
        timeline.onSeek = activeSurface?.let { it::seek }
        onDispose { timeline.onSeek = null }
    }
    LifecycleResumeEffect(activeSurface) {
        activeSurface?.setForeground(true)
        onPauseOrDispose { activeSurface?.setForeground(false) }
    }
    Box(modifier.background(K.Studio), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { FilamentSurface(it, timeline).also { view -> surface = view } },
            modifier = Modifier.fillMaxSize(),
            update = { it.update(mirror, playing, resetSignal, highlight) },
            onRelease = { it.release() },
        )
        if (failed || activeSurface?.presented != true) {
            Box(
                Modifier.fillMaxSize().background(K.Studio),
                contentAlignment = Alignment.Center,
            ) {
                if (failed) Text("3D view unavailable", color = K.Text)
                else CircularProgressIndicator(color = K.StudioAccent)
            }
        }
    }
}

private data class StretchViewSource(
    val model: StretchModel<ByteBuffer>?,
    val names: List<String>,
    val clip: String?,
    val skin: StretchSkinBounds?,
    val stage: StretchStage?,
)

private data class StretchSource(
    val model: StretchModel<ByteBuffer>?,
    val names: List<String>,
    val stages: Map<String, StretchStage>,
)

private fun AssetManager.readStretchSource(): StretchSource {
    val model = selectStretchModel { path ->
        openIfPresent(path) { stream ->
            val bytes = ByteArray(stream.available())
            DataInputStream(stream).readFully(bytes)
            ByteBuffer.wrap(bytes)
        }
    }
    val data = model?.takeUnless { it.isStandIn }?.data
        ?: return StretchSource(model, emptyList(), emptyMap())
    val stages = runCatching { StretchSkinBounds.stages(data) }
        .onFailure { Log.w("Stretch3dView", "Reading animation bounds", it) }
        .getOrDefault(emptyMap())
    return StretchSource(model, runCatching { StretchSkinBounds.clipNames(data) }.getOrDefault(emptyList()), stages)
}

private inline fun <T> AssetManager.openIfPresent(path: String, read: (java.io.InputStream) -> T): T? {
    val stream = try {
        open(path)
    } catch (_: FileNotFoundException) {
        return null
    }
    return stream.use(read)
}

private class FilamentSurface(
    context: Context,
    private val timeline: StretchTimeline,
) : SurfaceView(context), UiHelper.RendererCallback {
    private val scene = Stretch3dScene()
    private val displayHelper = DisplayHelper(context)
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val choreographer = Choreographer.getInstance()
    private val frame = Choreographer.FrameCallback(::drawFrame)
    private val clock = timeline.clock

    private var swapChain: SwapChain? = null
    private var foreground = false
    private var playing = false
    private var mirror = false
    private var released = false
    private var scheduled = false
    private var dirty = true
    var presented by mutableStateOf(false)
        private set
    private var firstFrame: Fence? = null
    private var firstModelFrame = false
    private var lastResetSignal = 0
    private val gestures = StretchTouch(this, ::invalidateScene, ::scheduleFrame, ::reset)
    private val control = gestures.control

    init {
        contentDescription = "3D view. Drag to turn."
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        uiHelper.renderCallback = this
        uiHelper.attachTo(this)
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = gestures.onTouchEvent(event)

    suspend fun load(
        figure: String,
        model: StretchModel<ByteBuffer>?,
        glow: StretchGlow?,
        skin: StretchSkinBounds? = null,
        stage: StretchStage? = null,
    ): Boolean {
        if (released) {
            glow?.recycle()
            return false
        }
        gestures.endTouch()
        timeline.select(figure, mirror, stage?.timing ?: StretchTiming.fallback, control)
        firstModelFrame = true
        val loaded = if (model == null) {
            glow?.recycle()
            scene.unload()
            false
        } else {
            scene.load(figure, model, glow, fitCamera = skin != null, nextStage = stage)
        }
        if (loaded && skin != null) {
            val poses = scene.sampleJoints(skin.jointCount)
            val fit = withContext(Dispatchers.Default) { skin.measure(poses) }
            if (released) return false
            scene.frameModel(fit)
        }
        invalidateScene()
        return loaded
    }

    fun setKit(image: Bitmap) {
        if (released) {
            image.recycle()
            return
        }
        scene.setKit(image)
        invalidateScene()
    }

    fun seek(fraction: Float) {
        if (!scene.animated || released) return
        timeline.seek(fraction)
        invalidateScene()
    }

    fun update(mirror: Boolean, playing: Boolean, resetSignal: Int, highlight: Boolean) {
        if (scene.highlight != highlight) {
            scene.highlight = highlight
            invalidateScene()
        }
        if (this.mirror != mirror) {
            this.mirror = mirror
            control.mirror()
            scene.mirror(mirror)
            invalidateScene()
        }
        if (this.playing != playing) {
            this.playing = playing
            clock.suspend()
            scheduleFrame()
        }
        if (lastResetSignal != resetSignal) {
            lastResetSignal = resetSignal
            reset()
        }
    }

    fun setForeground(value: Boolean) {
        if (released || foreground == value) return
        foreground = value
        clock.suspend()
        if (value) invalidateScene() else cancelFrame()
    }

    override fun onNativeWindowChanged(surface: Surface) {
        clearFirstFrame()
        swapChain?.let(scene.engine::destroySwapChain)
        presented = false
        swapChain = scene.engine.createSwapChain(surface)
        display?.let { displayHelper.attach(scene.renderer, it) }
        invalidateScene()
    }

    private fun clearFirstFrame() {
        firstFrame?.let(scene.engine::destroyFence)
        firstFrame = null
    }

    override fun onDetachedFromSurface() {
        clearFirstFrame()
        cancelFrame()
        clock.suspend()
        displayHelper.detach()
        swapChain?.let {
            scene.engine.destroySwapChain(it)
            scene.engine.flushAndWait()
        }
        swapChain = null
    }

    override fun onResized(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            scene.resize(width, height)
            invalidateScene()
        }
    }

    fun release() {
        released = true
        cancelFrame()
        gestures.endTouch()
        uiHelper.detach()
        uiHelper.renderCallback = null
        scene.destroy()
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
        val moving = playing && scene.animated
        if (!released && foreground && swapChain != null && !scheduled &&
            (dirty || scene.loading || firstFrame != null || moving || control.animating)
        ) {
            scheduled = true
            choreographer.postFrameCallback(frame)
        }
    }

    private fun cancelFrame() {
        if (scheduled) choreographer.removeFrameCallback(frame)
        scheduled = false
    }

    private fun drawFrame(frameNanos: Long) {
        scheduled = false
        val chain = swapChain ?: return
        if (!foreground || released) return
        if (scene.finishLoad()) {
            scene.mirror(mirror)
            firstModelFrame = true
            dirty = true
        }
        firstFrame?.let {
            if (it.wait(Fence.Mode.DONT_FLUSH, 0L) != Fence.FenceStatus.TIMEOUT_EXPIRED) {
                clearFirstFrame()
                presented = true
            }
        }
        if (playing && scene.animated && presented) clock.advance(frameNanos)
        if (scene.animate(clock.elapsedNanos)) {
            dirty = true
        }
        if (control.frame(frameNanos)) dirty = true
        if (!scene.animated) dirty = false
        if (dirty && scene.renderer.beginFrame(chain, frameNanos)) {
            timeline.frame(control.orbit, mirror)
            scene.placeCamera(control.orbit, mirror)
            scene.renderer.render(scene.view)
            scene.renderer.endFrame()
            if (!presented && firstFrame == null) {
                firstFrame = scene.engine.createFence()
                scene.engine.flush()
            }
            dirty = firstModelFrame
            firstModelFrame = false
        }
        scheduleFrame()
    }
}
