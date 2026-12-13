package dev.mirzohidkhon.khonfitness.ui.components

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.opengl.GLES30 as GL
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.tan

internal class StretchClip(
    val frames: StretchFrames,
    val glow: ByteArray,
    val shade: ByteArray,
    val light: ByteArray,
)

internal data class StretchDraw(
    val clip: StretchClip,
    val elapsed: Long,
    val orbit: StretchOrbit,
    val mirror: Boolean,
    val highlight: Boolean,
)

internal class StretchRenderer(
    private val assets: AssetManager,
    private val geometry: StretchGeometry,
    private val resize: (Float) -> Unit,
    private val ready: (StretchClip?) -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var draw: StretchDraw? = null
    @Volatile var kit: ByteArray = geometry.atlas
    private var uploadedKit: ByteArray? = null
    private var aspect = 1.0
    private val resolution = StretchResolution()
    private var loaded: StretchClip? = null
    private val projection = FloatArray(16)
    private val camera = FloatArray(16)
    private val view = FloatArray(16)
    private val head = FloatArray(16)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val expression = FloatArray(2)
    private var body = 0
    private var portrait = 0
    private var uv = 0
    private var muscles = 0
    private var colors = 0
    private var faces = 0
    private var ground = 0
    private var normals = 0
    private var pad = 0
    private lateinit var background: Program
    private lateinit var athlete: Program
    private lateinit var mat: Program
    private val arrays = IntArray(StretchGeometry.KEYS + 1)
    private val padArray get() = arrays.last()
    private val portraitArray get() = arrays[StretchGeometry.KEYS - 1]
    private val textures = IntArray(4)
    private var valid = false

    private class Program(private val handle: Int) {
        private val uniforms = mutableMapOf<String, Int>()
        operator fun get(name: String) = uniforms.getOrPut(name) { GL.glGetUniformLocation(handle, name) }
        fun use() = GL.glUseProgram(handle)
    }

    private fun program(name: String): Program {
        fun shader(kind: Int, suffix: String): Int {
            val source = assets.open("stretch_3d/studio/$name.$suffix").bufferedReader().use { it.readText() }
            val shader = GL.glCreateShader(kind)
            GL.glShaderSource(shader, source)
            GL.glCompileShader(shader)
            val status = IntArray(1)
            GL.glGetShaderiv(shader, GL.GL_COMPILE_STATUS, status, 0)
            check(status[0] != 0) { "$name.$suffix ${GL.glGetShaderInfoLog(shader)}" }
            return shader
        }
        val id = GL.glCreateProgram()
        val vert = shader(GL.GL_VERTEX_SHADER, "vert")
        val frag = shader(GL.GL_FRAGMENT_SHADER, "frag")
        GL.glAttachShader(id, vert)
        GL.glAttachShader(id, frag)
        GL.glLinkProgram(id)
        GL.glDeleteShader(vert)
        GL.glDeleteShader(frag)
        val status = IntArray(1)
        GL.glGetProgramiv(id, GL.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { GL.glGetProgramInfoLog(id) }
        return Program(id)
    }

    private fun buffer(values: FloatArray, existing: Int = 0): Int {
        val data = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        data.put(values).rewind()
        return buffer(GL.GL_ARRAY_BUFFER, values.size * 4, data, existing)
    }

    private fun buffer(values: ShortArray, kind: Int = GL.GL_ELEMENT_ARRAY_BUFFER): Int {
        val data = ByteBuffer.allocateDirect(values.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        data.put(values).rewind()
        return buffer(kind, values.size * 2, data, 0)
    }

    private fun buffer(kind: Int, bytes: Int, data: Buffer, existing: Int): Int {
        val handle = if (existing != 0) existing else IntArray(1).also { GL.glGenBuffers(1, it, 0) }[0]
        GL.glBindBuffer(kind, handle)
        GL.glBufferData(kind, bytes, data, GL.GL_STATIC_DRAW)
        return handle
    }

    private fun texture(unit: Int, bytes: ByteArray) {
        val image = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        GL.glActiveTexture(GL.GL_TEXTURE0 + unit)
        GL.glBindTexture(GL.GL_TEXTURE_2D, textures[unit])
        GLUtils.texImage2D(GL.GL_TEXTURE_2D, 0, image, 0)
        image.recycle()
        for (axis in intArrayOf(GL.GL_TEXTURE_WRAP_S, GL.GL_TEXTURE_WRAP_T)) {
            GL.glTexParameteri(GL.GL_TEXTURE_2D, axis, GL.GL_CLAMP_TO_EDGE)
        }
        val filter = if (unit == 0) GL.GL_LINEAR_MIPMAP_LINEAR else GL.GL_LINEAR
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, filter)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR)
        if (unit == 0) GL.glGenerateMipmap(GL.GL_TEXTURE_2D)
    }

    override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
        valid = false
        loaded = null
        body = 0
        try {
            background = program("studio")
            athlete = program("athlete")
            mat = program("mat")
            athlete.use()
            GL.glUniform1i(athlete["surface"], 0)
            GL.glUniform1i(athlete["muscle"], 1)
            GL.glUniform1i(athlete["visibility"], 3)
            mat.use()
            GL.glUniform1i(mat["shade"], 2)
            portrait = buffer(geometry.portrait)
            uv = buffer(geometry.uv)
            muscles = buffer(geometry.muscles)
            colors = buffer(geometry.colors, GL.GL_ARRAY_BUFFER)
            faces = buffer(geometry.indices)
            ground = buffer(geometry.matPositions)
            normals = buffer(geometry.matNormals)
            pad = buffer(geometry.matIndices)
            GL.glGenTextures(textures.size, textures, 0)
            GL.glGenVertexArrays(arrays.size, arrays, 0)
            GL.glBindVertexArray(padArray)
            attribute(0, ground, 3)
            attribute(1, normals, 3)
            GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, pad)
            bindPose(portraitArray, portrait, 0, 0)
            GL.glBindVertexArray(0)
            uploadedKit = null
            check(GL.glGetError() == GL.GL_NO_ERROR)
            valid = true
        } catch (error: Exception) {
            Log.e("StretchRenderer", "Could not prepare the scene", error)
            ready(null)
        }
    }

    override fun onSurfaceChanged(gl: GL10, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        GL.glViewport(0, 0, width, height)
        aspect = width.toDouble() / height
        val h = STRETCH_NEAR_PLANE * tan(Math.toRadians(STRETCH_FOV_DEGREES * .5))
        val x = (h * maxOf(1.0, aspect)).toFloat()
        val y = (h * maxOf(1.0, 1.0 / aspect)).toFloat()
        Matrix.frustumM(projection, 0, -x, x, -y, y, STRETCH_NEAR_PLANE.toFloat(), 24f)
    }

    private fun attribute(id: Int, handle: Int, width: Int, stride: Int = 0, offset: Int = 0) {
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, handle)
        GL.glEnableVertexAttribArray(id)
        GL.glVertexAttribPointer(id, width, GL.GL_FLOAT, false, stride, offset)
    }

    private fun position(program: Program, mirror: Boolean) {
        program.use()
        GL.glUniformMatrix4fv(program["camera"], 1, false, camera, 0)
        GL.glUniform1f(program["side"], if (mirror) -1f else 1f)
    }

    private fun bindPose(array: Int, buffer: Int, frame: Int, step: Int) {
        GL.glBindVertexArray(array)
        val stride = StretchGeometry.STRIDE * 4
        val start = frame * step
        attribute(0, buffer, 3, stride, start)
        attribute(1, buffer, 3, stride, start + step)
        val last = StretchGeometry.KEYS - 1
        attribute(2, buffer, 3, stride, ((frame + last - 1) % last) * step)
        attribute(3, buffer, 3, stride, ((frame + 2) % last) * step)
        attribute(4, buffer, 3, stride, start + 12)
        attribute(5, buffer, 3, stride, start + step + 12)
        attribute(6, buffer, 3, stride, start + 24)
        attribute(7, buffer, 3, stride, start + step + 24)
        attribute(8, uv, 2)
        attribute(9, muscles, 2)
        if (step != 0) {
            attribute(11, portrait, 3, stride)
            attribute(12, portrait, 3, stride, 12)
        }
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, colors)
        GL.glEnableVertexAttribArray(10)
        GL.glVertexAttribPointer(10, 4, GL.GL_UNSIGNED_SHORT, true, 0, 0)
        GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, faces)
    }

    private fun pose(array: Int, model: FloatArray, amount: Float, first: Int, count: Int) {
        GL.glUniformMatrix4fv(athlete["model"], 1, false, model, 0)
        GL.glUniform1f(athlete["expression"], amount)
        GL.glBindVertexArray(array)
        GL.glDrawElements(GL.GL_TRIANGLES, count, GL.GL_UNSIGNED_SHORT, first * 2)
    }

    override fun onDrawFrame(gl: GL10) {
        val sample = draw ?: return
        if (!valid) return
        try {
            render(sample)
        } catch (error: Exception) {
            valid = false
            Log.e("StretchRenderer", "Could not draw the stretch", error)
            ready(null)
        }
    }

    private fun render(sample: StretchDraw) {
        val clip = sample.clip
        val animation = clip.frames
        val outfit = kit
        val changed = uploadedKit !== outfit
        if (changed) {
            texture(0, outfit)
            uploadedKit = outfit
        }
        val switched = loaded !== clip
        if (switched) {
            val allocate = body == 0
            body = buffer(animation.body, body)
            if (allocate) {
                val step = geometry.bodyCount * StretchGeometry.STRIDE * 4
                for (i in 0 until StretchGeometry.KEYS - 1) bindPose(arrays[i], body, i, step)
                GL.glBindVertexArray(0)
            }
            texture(1, clip.glow)
            texture(2, clip.shade)
            texture(3, clip.light)
            loaded = clip
        }
        val orbit = sample.orbit
        val poseTime = animation.stage.timing.pose(sample.elapsed)
        val frame = animation.stage.frame(orbit, sample.mirror, aspect, poseTime)
        val eye = orbit.eye(frame.distance)
        val ex = (frame.x + eye[0]).toFloat()
        val ey = (frame.y + eye[1]).toFloat()
        val ez = (frame.z + eye[2]).toFloat()
        Matrix.setLookAtM(view, 0, ex, ey, ez, frame.x.toFloat(), frame.y.toFloat(), frame.z.toFloat(), 0f, 1f, 0f)
        Matrix.multiplyMM(camera, 0, projection, 0, view, 0)
        val key = poseTime * (StretchGeometry.KEYS - 1)
        val start = key.toInt().coerceIn(0, StretchGeometry.KEYS - 2)
        val fraction = key - start
        animation.stage.expressions(sample.elapsed, poseTime, expression)
        GL.glDisable(GL.GL_DEPTH_TEST)
        GL.glDisable(GL.GL_CULL_FACE)
        GL.glClear(GL.GL_DEPTH_BUFFER_BIT)
        GL.glBindVertexArray(0)
        background.use()
        GL.glUniformMatrix4fv(background["camera"], 1, false, camera, 0)
        GL.glUniform3f(background["eye"], ex, ey, ez)
        GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)
        GL.glEnable(GL.GL_DEPTH_TEST)
        GL.glEnable(GL.GL_CULL_FACE)
        GL.glFrontFace(if (sample.mirror) GL.GL_CW else GL.GL_CCW)
        if (ey > 0) {
            position(mat, sample.mirror)
            GL.glUniform2f(mat["tile"], start.toFloat(), fraction)
            GL.glBindVertexArray(padArray)
            GL.glDrawElements(GL.GL_TRIANGLES, geometry.matIndices.size, GL.GL_UNSIGNED_SHORT, 0)
        }
        position(athlete, sample.mirror)
        GL.glUniform3f(athlete["eye"], ex, ey, ez)
        GL.glUniform1f(athlete["fraction"], fraction)
        GL.glUniform1i(athlete["keyframe"], start)
        val highlights = when {
            !sample.highlight -> 0
            animation.name == "elephant" -> 2
            else -> 1
        }
        GL.glUniform1i(athlete["highlightMode"], highlights)
        animation.transformAt(0, start, fraction, head)
        GL.glUniformMatrix4fv(athlete["skull"], 1, false, head, 0)
        pose(arrays[start], identity, expression[0], 0, geometry.bodyIndexCount)
        for ((i, part) in geometry.portraitParts.withIndex()) {
            if (i > 0) animation.transformAt(i, start, fraction, head)
            pose(portraitArray, head, expression[1], part.start, part.count)
        }
        if (changed || switched) {
            val error = GL.glGetError()
            check(error == GL.GL_NO_ERROR) { "Draw failed $error" }
        }
        if (switched) {
            GL.glFinish()
            ready(clip)
        }
        if (resolution.observe(sample.elapsed)) resize(resolution.scale)
    }
}
