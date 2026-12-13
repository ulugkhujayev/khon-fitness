package dev.mirzohidkhon.khonfitness.ui.components

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Colors
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Material
import com.google.android.filament.Renderer
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.TextureHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import kotlin.math.abs

private const val GLOW_STRENGTH = 1.55f
private val AMBER_EMISSIVE = Colors.toLinear(Colors.RgbType.SRGB, 1f, 159f / 255f, 10f / 255f)

internal class Stretch3dScene {
    val engine = run {
        Gltfio.init()
        Engine.create()
    }
    private val entities = engine.entityManager
    val renderer = engine.createRenderer().apply {
        clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = doubleArrayOf(.012, .012, .013, 1.0)
        }
    }
    private val ambient = IndirectLight.Builder()
        .irradiance(2, floatArrayOf(.78f, .83f, .91f, .16f, .17f, .18f, 0f, 0f, 0f, 0f, 0f, 0f))
        .intensity(.88f)
        .build(engine)
    private val scene = engine.createScene().apply { indirectLight = ambient }
    private val colorGrading = ColorGrading.Builder()
        .toneMapper(ToneMapper.ACESLegacy())
        .contrast(1.09f)
        .build(engine)
    private val cameraEntity = entities.create()
    private val camera = engine.createCamera(cameraEntity).apply { setExposure(1f, 1.2f, 102f) }
    val view = engine.createView().apply {
        this.scene = this@Stretch3dScene.scene
        this.camera = this@Stretch3dScene.camera
        antiAliasing = View.AntiAliasing.FXAA
        dithering = View.Dithering.NONE
        setColorGrading(this@Stretch3dScene.colorGrading)
        setShadowType(View.ShadowType.VSM)
        setAmbientOcclusionOptions(View.AmbientOcclusionOptions().apply {
            enabled = false
            aoType = View.AmbientOcclusionOptions.AmbientOcclusionType.GTAO
            radius = .19f
            intensity = .75f
        })
    }
    private val materials = UbershaderProvider(engine)
    private val assets = AssetLoader(engine, materials, entities)
    private val resources = ResourceLoader(engine, true)
    private val lights = intArrayOf(
        keyLight(),
        softLight(.95f, 2.5f, 2.1f, 2.6f, .72f, .87f, 1f),
        softLight(3.0f, .9f, 2.8f, -2.6f, .56f, .90f, 1f),
        softLight(1.1f, -2.7f, 1.4f, -2.2f, 1f, .65f, .42f),
    )

    private val uploadHandler = Handler(Looper.getMainLooper())
    private var model: FilamentAsset? = null
    private var glowImage: StretchGlow? = null
    private var glowTexture: Texture? = null
    private var alternateTexture: Texture? = null
    private var alternating = false
    private var illuminated = 0
    private var activeTexture: Texture? = null
    private var intensity = -1f
    private val sampler = TextureSampler(TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE)
    var highlight = true
        set(value) {
            field = value
            lastTime = -1L
        }
    private var fabricTexture: Texture? = null
    private var animationIndex = -1
    private var duration = 0f
    private var lastTime = -1L
    private var stage: StretchStage? = null
    private val expression = FloatArray(2)
    private var athlete = 0
    val timing get() = stage?.timing ?: StretchTiming.fallback
    private var target = DoubleArray(3)
    private var aspect = 1.0
    private var cameraFit: StretchCameraFit? = null
    private var awaitingCameraFit = false

    var loading = false
        private set
    val animated: Boolean get() = !loading && animationIndex >= 0

    fun load(
        figure: String,
        source: ByteBuffer,
        glow: StretchGlow?,
        fitCamera: Boolean,
        nextStage: StretchStage?,
    ): Boolean {
        val current = model
        val texture = glowTexture
        if (current != null && !loading && texture != null && glow != null &&
            stage != null && nextStage != null && selectAnimation(current, figure)
        ) {
            uploadGlow(glow)
            stage = nextStage
            lastTime = -1L
            return true
        }
        unload()
        stage = nextStage
        glowImage = glow
        val asset = assets.createAsset(source)
        if (asset == null) {
            unload()
            return false
        }
        model = asset
        if (!resources.asyncBeginLoad(asset)) {
            unload()
            return false
        }
        loading = true
        if (!selectAnimation(asset, figure)) {
            unload()
            return false
        }
        awaitingCameraFit = fitCamera
        asset.releaseSourceData()
        return true
    }

    private fun selectAnimation(asset: FilamentAsset, figure: String): Boolean {
        val animator = asset.instance.animator
        animationIndex = (0 until animator.animationCount).firstOrNull { animator.getAnimationName(it) == figure } ?: -1
        duration = if (animationIndex >= 0) animator.getAnimationDuration(animationIndex) else 0f
        return duration > 0f
    }

    fun sampleJoints(jointCount: Int): List<StretchSkinBounds.Pose> {
        val instance = checkNotNull(model).instance
        if (instance.skinCount != 1 || instance.getJointCountAt(0) != jointCount) return emptyList()
        val transforms = engine.transformManager
        val joints = instance.getJointsAt(0).map(transforms::getInstance)
        val animator = instance.animator
        val matrix = FloatArray(16)
        return List(StretchGeometry.KEYS) { frame ->
            val time = frame * duration / (StretchGeometry.KEYS - 1)
            animator.applyAnimation(animationIndex, time)
            val sample = FloatArray(jointCount * 16)
            joints.forEachIndexed { index, joint ->
                transforms.getWorldTransform(joint, matrix)
                matrix.copyInto(sample, index * 16)
            }
            StretchSkinBounds.Pose(time, sample)
        }
    }

    fun frameModel(fit: StretchCameraFit?) {
        cameraFit = fit?.takeIf { it.hasPoints }
        awaitingCameraFit = false
    }

    fun finishLoad(): Boolean {
        if (!loading) return false
        resources.asyncUpdateLoad()
        assets.gc()
        if (resources.asyncGetLoadProgress() < 1f || awaitingCameraFit) return false

        val asset = checkNotNull(model)
        val transforms = engine.transformManager
        val mat = asset.getFirstEntityByName("mat")
        val renderables = engine.renderableManager
        val fallbackFit = StretchCameraFit()
        val lower = DoubleArray(3)
        val upper = DoubleArray(3)
        val matrix = FloatArray(16)
        glowImage?.let(::uploadGlow)
        glowImage = null
        for (entity in asset.renderableEntities) {
            val component = renderables.getInstance(entity)
            var node = entity
            while (node != 0 && node != mat) {
                node = transforms.getParent(transforms.getInstance(node))
            }
            val isMat = mat != 0 && node == mat
            renderables.setCastShadows(component, !isMat)
            renderables.setReceiveShadows(component, isMat)
            if (isMat) {
                for (primitive in 0 until renderables.getPrimitiveCount(component)) {
                    renderables.getMaterialInstanceAt(component, primitive)
                        .setParameter("baseColorFactor", .024f, .022f, .022f, 1f)
                }
                continue
            }
            renderables.setCulling(component, false)
            val offset = stage?.expressionOffset ?: -1
            if (offset >= 0 && renderables.getMorphTargetCount(component) == offset + 2) athlete = component
            for (primitive in 0 until renderables.getPrimitiveCount(component)) {
                val material = renderables.getMaterialInstanceAt(component, primitive)
                if (material.material.blendingMode == Material.BlendingMode.MASKED) {
                    material.setDoubleSided(true)
                    material.setCullingMode(Material.CullingMode.NONE)
                }
                if (glowTexture != null) illuminated = component
            }
            if (cameraFit != null) continue

            val bounds = renderables.getAxisAlignedBoundingBox(component, null)
            val center = bounds.center
            val halfExtent = bounds.halfExtent
            transforms.getWorldTransform(transforms.getInstance(entity), matrix)
            for (axis in 0..2) {
                val middle = matrix[axis + 12] + matrix[axis] * center[0] +
                    matrix[axis + 4] * center[1] + matrix[axis + 8] * center[2]
                val half = abs(matrix[axis]) * halfExtent[0] +
                    abs(matrix[axis + 4]) * halfExtent[1] + abs(matrix[axis + 8]) * halfExtent[2]
                lower[axis] = (middle - half).toDouble()
                upper[axis] = (middle + half).toDouble()
            }
            fallbackFit.include(lower[0], lower[1], lower[2])
            fallbackFit.include(upper[0], upper[1], upper[2])
        }
        fabricTexture?.let(::dress)
        cameraFit = cameraFit ?: fallbackFit.takeIf { it.hasPoints }
        target = cameraFit?.center ?: DoubleArray(3)
        loading = false
        scene.addEntities(asset.renderableEntities)
        return true
    }

    fun setKit(image: Bitmap) {
        val texture = fabricTexture ?: textureFor(image).also { fabricTexture = it }
        TextureHelper.setBitmap(engine, texture, 0, image, uploadHandler, image::recycle)
        if (animated) dress(texture)
    }

    private fun dress(texture: Texture) {
        if (athlete == 0) return
        val renderables = engine.renderableManager
        for (primitive in 0 until renderables.getPrimitiveCount(athlete)) {
            val material = renderables.getMaterialInstanceAt(athlete, primitive)
            material.setParameter("baseColorMap", texture, sampler)
        }
    }

    fun unload() {
        if (loading) resources.asyncCancelLoad()
        loading = false
        glowImage?.recycle()
        glowImage = null
        model?.let {
            scene.removeEntities(it.renderableEntities)
            assets.destroyAsset(it)
            assets.gc()
        }
        model = null
        glowTexture?.let(engine::destroyTexture)
        glowTexture = null
        alternateTexture?.let(engine::destroyTexture)
        alternateTexture = null
        activeTexture = null
        illuminated = 0
        intensity = -1f
        animationIndex = -1
        awaitingCameraFit = false
        cameraFit = null
        stage = null
        athlete = 0
        lastTime = -1L
    }

    fun animate(elapsedNanos: Long): Boolean {
        if (!animated || elapsedNanos == lastTime) return false
        val time = timing.pose(elapsedNanos).coerceAtMost(duration)
        val animator = checkNotNull(model).instance.animator
        animator.applyAnimation(animationIndex, time)
        applyGlow(stretchDepth(time))
        if (athlete != 0) {
            val current = checkNotNull(stage)
            current.expressions(elapsedNanos, time, expression)
            engine.renderableManager.setMorphWeights(athlete, expression, current.expressionOffset)
        }
        animator.updateBoneMatrices()
        lastTime = elapsedNanos
        return true
    }

    fun placeCamera(orbit: StretchOrbit, mirror: Boolean) {
        val frame = stage?.frame(orbit, mirror, aspect, timing.pose(maxOf(lastTime, 0L))) ?: StretchFrame(
            if (mirror) -target[0] else target[0], target[1], target[2],
            cameraFit?.distance(orbit.elevation, aspect) ?: 3.0,
        )
        val eye = orbit.eye(frame.distance)
        camera.lookAt(
            frame.x + eye[0], frame.y + eye[1], frame.z + eye[2],
            frame.x, frame.y, frame.z, 0.0, 1.0, 0.0,
        )
    }

    fun mirror(enabled: Boolean) {
        if (loading) return
        val asset = model ?: return
        val transforms = engine.transformManager
        // Filament flips front faces for negative world transforms in both the color and shadow passes.
        transforms.setTransform(transforms.getInstance(asset.root), stretchMirrorTransform(enabled))
    }

    fun resize(width: Int, height: Int) {
        aspect = width.toDouble() / height
        val fov = if (aspect < 1.0) Camera.Fov.HORIZONTAL else Camera.Fov.VERTICAL
        camera.setProjection(STRETCH_FOV_DEGREES, aspect, STRETCH_NEAR_PLANE, 24.0, fov)
        view.viewport = Viewport(0, 0, width, height)
    }

    fun destroy() {
        unload()
        fabricTexture?.let(engine::destroyTexture)
        fabricTexture = null
        resources.destroy()
        assets.destroy()
        materials.destroyMaterials()
        materials.destroy()
        engine.destroyView(view)
        engine.destroyColorGrading(colorGrading)
        engine.destroyScene(scene)
        engine.destroyIndirectLight(ambient)
        engine.destroyRenderer(renderer)
        engine.destroyCameraComponent(cameraEntity)
        entities.destroy(cameraEntity)
        for (light in lights) {
            engine.destroyEntity(light)
            entities.destroy(light)
        }
        engine.destroy()
    }

    private fun keyLight(): Int {
        val entity = entities.create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .direction(2.2f, -3.1f, -2.4f)
            .color(1f, .86f, .77f)
            .intensity(2.0f)
            .castShadows(true)
            .shadowOptions(LightManager.ShadowOptions().apply {
                mapSize = 512
                normalBias = .0018f
                constantBias = .00064f
                blurWidth = 6f
            })
            .build(engine, entity)
        scene.addEntity(entity)
        return entity
    }

    private fun softLight(power: Float, x: Float, y: Float, z: Float, r: Float, g: Float, b: Float): Int {
        val entity = entities.create()
        LightManager.Builder(LightManager.Type.POINT)
            .position(x, y, z)
            .color(r, g, b)
            .intensityCandela(power * (x * x + (y - .85f) * (y - .85f) + z * z))
            .falloff(9f)
            .build(engine, entity)
        scene.addEntity(entity)
        return entity
    }

    private fun textureFor(image: Bitmap): Texture = Texture.Builder()
        .width(image.width)
        .height(image.height)
        .levels(1)
        .format(Texture.InternalFormat.SRGB8_A8)
        .build(engine)

    private fun uploadGlow(images: StretchGlow) {
        fun upload(image: Bitmap, existing: Texture?): Texture {
            val texture = existing ?: textureFor(image)
            TextureHelper.setBitmap(engine, texture, 0, image, uploadHandler, image::recycle)
            return texture
        }
        glowTexture = upload(images.primary, glowTexture)
        alternating = images.alternate != null
        images.alternate?.let { alternateTexture = upload(it, alternateTexture) }
    }

    private fun applyGlow(pose: Float) {
        if (illuminated == 0) return
        val texture = (if (alternating && pose > .5f) alternateTexture else glowTexture) ?: return
        val strength = when {
            !highlight -> 0f
            alternating -> GLOW_STRENGTH * elephantGlow(pose)
            else -> GLOW_STRENGTH
        }
        if (activeTexture === texture && intensity == strength) return
        val manager = engine.renderableManager
        for (i in 0 until manager.getPrimitiveCount(illuminated)) {
            val material = manager.getMaterialInstanceAt(illuminated, i)
            if (activeTexture !== texture) material.setParameter("emissiveMap", texture, sampler)
            material.setParameter(
                "emissiveFactor",
                AMBER_EMISSIVE[0] * strength,
                AMBER_EMISSIVE[1] * strength,
                AMBER_EMISSIVE[2] * strength,
            )
        }
        activeTexture = texture
        intensity = strength
    }
}
