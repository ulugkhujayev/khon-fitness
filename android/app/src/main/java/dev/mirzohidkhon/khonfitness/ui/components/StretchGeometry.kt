package dev.mirzohidkhon.khonfitness.ui.components

import android.opengl.Matrix
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.sqrt

private fun JSONArray.entries() = List(length()) { getJSONObject(it) }

internal data class StretchPortraitPart(val bone: Int, val start: Int, val count: Int)

internal class StretchGeometry(source: ByteBuffer) {
    private val bytes = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    private val json = StretchSkinBounds.readJson(bytes)
    private val binary = 28 + bytes.getInt(12)
    private val views = json.getJSONArray("bufferViews")
    private val accessors = json.getJSONArray("accessors")
    private val nodes = json.getJSONArray("nodes").entries()
    private val mesh = json.getJSONArray("meshes").getJSONObject(0)
    private val primitive = mesh.getJSONArray("primitives").getJSONObject(0)
    private val attrs = primitive.getJSONObject("attributes")
    private val skin = json.getJSONArray("skins").getJSONObject(0)
    private val inverse = floats(skin.getInt("inverseBindMatrices"))
    private val count = inverse.size / 16
    private val parents = IntArray(count) { -1 }
    private val rest = FloatArray(count * 3)
    private val head = nodes.indexOfFirst { it.getString("name") == "Bip01_Head" }
    private val shapes = primitive.getJSONArray("targets").entries().map {
        val sparse = accessors.getJSONObject(it.getInt("POSITION")).getJSONObject("sparse")
        val size = sparse.getInt("count")
        val ids = view(sparse.getJSONObject("indices").getInt("bufferView")).asShortBuffer()
        val values = view(sparse.getJSONObject("values").getInt("bufferView")).asFloatBuffer()
        Shift(IntArray(size) { ids.get(it).toInt() and 0xffff }, FloatArray(size * 3).also { values.get(it) })
    }
    private val positions = floats(attrs.getInt("POSITION"))
    private val normals = floats(attrs.getInt("NORMAL"))
    private val joints = data(attrs.getInt("JOINTS_0")).let { buf ->
        IntArray(buf.remaining()) { (buf.get(it).toInt() and 255) * 16 }
    }
    private val weights = floats(attrs.getInt("WEIGHTS_0"))
    val uv = floats(attrs.getInt("TEXCOORD_0"))
    val muscles = floats(attrs.getInt("TEXCOORD_1"))
    val colors = data(attrs.getInt("COLOR_0")).asShortBuffer().let { buf ->
        ShortArray(buf.remaining()).also { buf.get(it) }
    }
    val indices = data(primitive.getInt("indices")).asShortBuffer().let { buf ->
        ShortArray(buf.remaining()).also { buf.get(it) }
    }
    private val mat = json.getJSONArray("meshes").getJSONObject(1).getJSONArray("primitives").getJSONObject(0)
    val matPositions = floats(mat.getJSONObject("attributes").getInt("POSITION"))
    val matNormals = floats(mat.getJSONObject("attributes").getInt("NORMAL"))
    val matIndices = data(mat.getInt("indices")).asShortBuffer().let { buf ->
        ShortArray(buf.remaining()).also { buf.get(it) }
    }
    val bodyCount = mesh.getJSONObject("extras").getInt("portraitStart")
    val bodyIndexCount = indices.indexOfFirst { (it.toInt() and 0xffff) >= bodyCount }
    val atlas = json.getJSONArray("images").entries().first { it.getString("name") == "kit" }.let { image ->
        val buffer = view(image.getInt("bufferView"))
        ByteArray(buffer.remaining()).also { buffer.get(it) }
    }
    val portrait = FloatArray(positions.size * 3)
    val portraitParts: List<StretchPortraitPart>
    private val welded = IntArray(bodyCount)
    private val animations = json.getJSONArray("animations").entries().associateBy { it.getString("name") }
    val stages = animations.mapValues { StretchStage.from(it.value.getJSONObject("extras"), shapes.size - 2) }

    init {
        require(head in parents.indices && count == skin.getJSONArray("joints").length())
        require(bodyCount in 1..Short.MAX_VALUE)
        require(bodyIndexCount in 3 until indices.size && bodyIndexCount % 3 == 0)
        require((bodyIndexCount until indices.size).all { (indices[it].toInt() and 0xffff) >= bodyCount })
        for (i in parents.indices) {
            require(i == skin.getJSONArray("joints").getInt(i))
            val node = nodes[i]
            val children = node.optJSONArray("children")
            if (children != null) for (k in 0 until children.length()) {
                val child = children.getInt(k)
                if (child < count) {
                    require(child > i)
                    parents[child] = i
                }
            }
            val origin = node.getJSONArray("translation")
            for (k in 0..2) rest[i * 3 + k] = origin.getDouble(k).toFloat()
        }
        fun portraitBone(i: Int) = joints[(indices[i].toInt() and 0xffff) * 4] / 16
        val indexCount = indices.size
        portraitParts = buildList {
            var first = bodyIndexCount
            while (first < indexCount) {
                val bone = portraitBone(first)
                var end = first + 1
                while (end < indexCount && portraitBone(end) == bone) end++
                require((end - first) % 3 == 0)
                add(StretchPortraitPart(bone, first, end - first))
                first = end
            }
        }
        require(portraitParts.map { nodes[it.bone].getString("name") } ==
            listOf("Bip01_Head", "Bip01_REye", "Bip01_LEye"))
        val canonical = HashMap<Long, Int>()
        for (i in 0 until bodyCount) {
            var key = 0L
            for (k in 0..2) key = (key shl 21) or ((positions[i * 3 + k] * 100_000).roundToInt().toLong() and 0x1fffff)
            welded[i] = canonical.getOrPut(key) { i } * STRIDE
        }
        val attachment = mesh.getJSONObject("extras").getJSONArray("neckJoin")
        val pins = List(attachment.length()) { attachment.getInt(it) }
        require(pins.isNotEmpty() && pins.distinct().size == pins.size)
        for (i in pins) {
            require(i in 0 until bodyCount && joints[i * 4] == head * 16 && weights[i * 4] == 1f)
            positions.copyInto(portrait, i * STRIDE, i * 3, i * 3 + 3)
            normals.copyInto(portrait, i * STRIDE + 3, i * 3, i * 3 + 3)
        }
        val blink = FloatArray(positions.size)
        shapes.last().addTo(blink, 1f)
        for (i in bodyCount until positions.size / 3) for (k in 0..2) {
            portrait[i * STRIDE + k] = positions[i * 3 + k]
            portrait[i * STRIDE + 3 + k] = normals[i * 3 + k]
            portrait[i * STRIDE + 6 + k] = blink[i * 3 + k]
        }
    }

    private fun view(index: Int): ByteBuffer {
        val entry = views.getJSONObject(index)
        val offset = binary + entry.optInt("byteOffset")
        return bytes.duplicate().apply {
            position(offset)
            limit(offset + entry.getInt("byteLength"))
        }.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun data(index: Int): ByteBuffer {
        val accessor = accessors.getJSONObject(index)
        require(accessor.optInt("byteOffset") == 0)
        return view(accessor.getInt("bufferView"))
    }

    private fun floats(index: Int): FloatArray {
        val values = data(index).asFloatBuffer()
        return FloatArray(values.remaining()).also { values.get(it) }
    }

    private class Shift(val indices: IntArray, val offsets: FloatArray) {
        fun addTo(points: FloatArray, weight: Float) {
            if (weight == 0f) return
            for (i in indices.indices) {
                val index = indices[i] * 3
                points[index] += weight * offsets[i * 3]
                points[index + 1] += weight * offsets[i * 3 + 1]
                points[index + 2] += weight * offsets[i * 3 + 2]
            }
        }
    }

    suspend fun bake(name: String): StretchFrames {
        val animation = animations.getValue(name)
        val samplers = animation.getJSONArray("samplers")
        val rotations = arrayOfNulls<FloatArray>(count)
        val translations = arrayOfNulls<FloatArray>(count)
        lateinit var strengths: FloatArray
        for (channel in animation.getJSONArray("channels").entries()) {
            val target = channel.getJSONObject("target")
            val node = target.getInt("node")
            val sampler = samplers.getJSONObject(channel.getInt("sampler"))
            val values = floats(sampler.getInt("output"))
            when (target.getString("path")) {
                "translation" -> translations[node] = values
                "rotation" -> rotations[node] = values
                "weights" -> strengths = values
            }
        }
        val frames = StretchFrames(name, stages.getValue(name), bodyCount, portraitParts.size)
        val position = FloatArray(bodyCount * 3)
        val breath = FloatArray(bodyCount * 3)
        shapes[shapes.size - 2].addTo(breath, 1f)
        val world = FloatArray(inverse.size)
        val bones = FloatArray(inverse.size)
        val local = FloatArray(16)
        for (frame in 0 until KEYS) {
            currentCoroutineContext().ensureActive()
            for (bone in parents.indices) {
                val rotation = rotations[bone]
                if (rotation == null) Matrix.setIdentityM(local, 0) else rotationMatrix(local, rotation, frame * 4)
                val shift = translations[bone]
                for (k in 0..2) local[12 + k] = shift?.get(frame * 3 + k) ?: rest[bone * 3 + k]
                val parent = parents[bone]
                if (parent < 0) local.copyInto(world, bone * 16)
                else Matrix.multiplyMM(world, bone * 16, world, parent * 16, local, 0)
                Matrix.multiplyMM(bones, bone * 16, world, bone * 16, inverse, bone * 16)
            }
            for ((index, part) in portraitParts.withIndex()) {
                val offset = part.bone * 16
                bones.copyInto(frames.transforms[index], frame * 16, offset, offset + 16)
            }
            positions.copyInto(position, endIndex = position.size)
            for (i in 0 until shapes.size - 2) shapes[i].addTo(position, strengths[frame * shapes.size + i])
            deform(bones, position, breath, frames.body, frame * bodyCount * STRIDE)
        }
        return frames
    }

    private fun deform(bones: FloatArray, p: FloatArray, breath: FloatArray, out: FloatArray, start: Int) {
        for (i in 0 until bodyCount) {
            val row = i * 3
            val dst = start + i * STRIDE
            val x = p[row]
            val y = p[row + 1]
            val z = p[row + 2]
            for (slot in 0 until 4) {
                val weight = weights[i * 4 + slot]
                if (weight == 0f) continue
                val bone = joints[i * 4 + slot]
                for (k in 0..2) {
                    val a = weight * bones[bone + k]
                    val b = weight * bones[bone + 4 + k]
                    val c = weight * bones[bone + 8 + k]
                    out[dst + k] += a * x + b * y + c * z + weight * bones[bone + 12 + k]
                    out[dst + 6 + k] += a * breath[row] + b * breath[row + 1] + c * breath[row + 2]
                }
            }
        }
        for (i in 0 until bodyIndexCount step 3) {
            val a = start + welded[indices[i].toInt()]
            val b = start + welded[indices[i + 1].toInt()]
            val c = start + welded[indices[i + 2].toInt()]
            val x = out[b] - out[a]
            val y = out[b + 1] - out[a + 1]
            val z = out[b + 2] - out[a + 2]
            val dx = out[c] - out[a]
            val dy = out[c + 1] - out[a + 1]
            val dz = out[c + 2] - out[a + 2]
            val nx = y * dz - z * dy
            val ny = z * dx - x * dz
            val nz = x * dy - y * dx
            for (k in 0..2) {
                val dst = start + welded[indices[i + k].toInt()]
                out[dst + 3] += nx
                out[dst + 4] += ny
                out[dst + 5] += nz
            }
        }
        for (i in 0 until bodyCount) {
            val src = start + welded[i] + 3
            val dst = start + i * STRIDE + 3
            val x = out[src]
            val y = out[src + 1]
            val z = out[src + 2]
            val scale = 1f / sqrt(x * x + y * y + z * z).coerceAtLeast(1e-12f)
            out[dst] = x * scale
            out[dst + 1] = y * scale
            out[dst + 2] = z * scale
        }
    }

    private fun rotationMatrix(m: FloatArray, q: FloatArray, i: Int) {
        val x = q[i]
        val y = q[i + 1]
        val z = q[i + 2]
        val w = q[i + 3]
        Matrix.setIdentityM(m, 0)
        m[0] = 1f - 2f * (y * y + z * z)
        m[1] = 2f * (x * y + z * w)
        m[2] = 2f * (x * z - y * w)
        m[4] = 2f * (x * y - z * w)
        m[5] = 1f - 2f * (x * x + z * z)
        m[6] = 2f * (y * z + x * w)
        m[8] = 2f * (x * z + y * w)
        m[9] = 2f * (y * z - x * w)
        m[10] = 1f - 2f * (x * x + y * y)
    }

    companion object {
        const val STRIDE = 9
        const val KEYS = 61
    }
}

internal class StretchFrames(val name: String, val stage: StretchStage, count: Int, parts: Int) {
    val body = FloatArray(StretchGeometry.KEYS * count * StretchGeometry.STRIDE)
    val transforms = Array(parts) { FloatArray(StretchGeometry.KEYS * 16) }

    fun transformAt(part: Int, frame: Int, fraction: Float, transform: FloatArray) {
        val matrices = transforms[part]
        val u = fraction
        val v = 1 - u
        val blend = u * u * (3 - 2 * u)
        val left = v * v * u * .5f
        val right = u * u * v * .5f
        val last = StretchGeometry.KEYS - 1
        val previous = (frame + last - 1) % last * 16
        val following = (frame + 2) % last * 16
        for (i in 0 until 16) {
            val start = frame * 16 + i
            val end = start + 16
            val approach = left * (matrices[end] - matrices[previous + i])
            val depart = right * (matrices[following + i] - matrices[start])
            transform[i] = matrices[start] * (1 - blend) + matrices[end] * blend + approach - depart
        }
    }
}
