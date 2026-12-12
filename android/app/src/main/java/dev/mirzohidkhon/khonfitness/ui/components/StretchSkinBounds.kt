package dev.mirzohidkhon.khonfitness.ui.components

import android.opengl.Matrix
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class StretchSkinBounds private constructor(
    private val inverseBind: FloatArray,
    private val meshes: List<SkinnedMesh>,
) {
    val jointCount: Int get() = inverseBind.size / 16

    data class Pose(val time: Float, val jointTransforms: FloatArray)

    suspend fun measure(poses: List<Pose>): StretchCameraFit {
        val fit = StretchCameraFit()
        val bones = FloatArray(inverseBind.size)
        for ((time, joints) in poses) {
            currentCoroutineContext().ensureActive()
            for (offset in inverseBind.indices step 16) {
                Matrix.multiplyMM(bones, offset, joints, offset, inverseBind, offset)
            }
            for (mesh in meshes) mesh.include(time, bones, fit)
        }
        return fit
    }

    private class SkinnedMesh(
        val positions: Accessor,
        val jointIndices: Accessor,
        val jointWeights: Accessor,
        val morphs: List<Accessor?>,
        val morphWeights: MorphWeights,
    ) {
        fun include(time: Float, bones: FloatArray, fit: StretchCameraFit) {
            val weights = morphWeights.at(time)
            for (vertex in 0 until positions.count) {
                var x = positions.float(vertex, 0)
                var y = positions.float(vertex, 1)
                var z = positions.float(vertex, 2)
                morphs.forEachIndexed { target, delta ->
                    if (delta != null) {
                        x += delta.float(vertex, 0) * weights[target]
                        y += delta.float(vertex, 1) * weights[target]
                        z += delta.float(vertex, 2) * weights[target]
                    }
                }
                var worldX = 0f
                var worldY = 0f
                var worldZ = 0f
                var totalWeight = 0f
                for (slot in 0 until 4) {
                    val weight = jointWeights.float(vertex, slot)
                    if (weight == 0f) continue
                    val j = jointIndices.unsigned(vertex, slot) * 16
                    worldX += weight * (bones[j] * x + bones[j + 4] * y + bones[j + 8] * z + bones[j + 12])
                    worldY += weight * (bones[j + 1] * x + bones[j + 5] * y + bones[j + 9] * z + bones[j + 13])
                    worldZ += weight * (bones[j + 2] * x + bones[j + 6] * y + bones[j + 10] * z + bones[j + 14])
                    totalWeight += weight
                }
                if (totalWeight > 0f) {
                    fit.include(
                        (worldX / totalWeight).toDouble(),
                        (worldY / totalWeight).toDouble(),
                        (worldZ / totalWeight).toDouble(),
                    )
                }
            }
        }
    }

    private class MorphWeights(
        val rest: FloatArray,
        val times: FloatArray?,
        val values: Accessor?,
        val stepped: Boolean,
    ) {
        fun at(time: Float): FloatArray {
            if (times == null || values == null) return rest
            val key = times.binarySearch(time)
            val next = (if (key >= 0) key else -key - 1).coerceIn(0, times.lastIndex)
            val previous = if (key >= 0 || time >= times.last()) next else (next - 1).coerceAtLeast(0)
            val fraction = if (stepped || next == previous) 0f
            else (time - times[previous]) / (times[next] - times[previous])
            return FloatArray(rest.size) { index ->
                val start = values.float(previous * rest.size + index, 0)
                val end = values.float(next * rest.size + index, 0)
                start + (end - start) * fraction
            }
        }
    }

    private class Accessor(
        private val bytes: ByteBuffer,
        private val byteOffset: Int,
        private val byteStride: Int,
        private val componentType: Int,
        private val normalized: Boolean,
        val count: Int,
    ) {
        private val size = componentSize(componentType)
        private fun offset(item: Int, component: Int) = byteOffset + item * byteStride + component * size

        fun unsigned(item: Int, component: Int): Int {
            val offset = offset(item, component)
            return when (componentType) {
                5121 -> bytes.get(offset).toInt() and 0xff
                5123 -> bytes.getShort(offset).toInt() and 0xffff
                else -> error("Expected an unsigned byte or short")
            }
        }

        fun float(item: Int, component: Int): Float {
            if (componentType == 5126) return bytes.getFloat(offset(item, component))
            val value = unsigned(item, component).toFloat()
            if (!normalized) return value
            return value / if (componentType == 5121) 255f else 65535f
        }
    }

    companion object {
        fun read(source: ByteBuffer, figure: String): StretchSkinBounds? {
            val bytes = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val gltf = readJson(bytes)
            val binaryOffset = bytes.position() + 8
            val skins = gltf.optJSONArray("skins") ?: return null
            if (skins.length() != 1) return null
            val skin = skins.getJSONObject(0)
            val accessors = gltf.getJSONArray("accessors")
            val bufferViews = gltf.getJSONArray("bufferViews")
            fun start(reference: JSONObject) =
                binaryOffset + bufferViews.getJSONObject(reference.getInt("bufferView")).optInt("byteOffset") +
                    reference.optInt("byteOffset")
            fun accessor(index: Int, components: Int): Accessor {
                val info = accessors.getJSONObject(index)
                val componentType = info.getInt("componentType")
                val normalized = info.optBoolean("normalized")
                val count = info.getInt("count")
                val elementSize = components * componentSize(componentType)
                val stride = if (info.has("bufferView")) {
                    bufferViews.getJSONObject(info.getInt("bufferView")).optInt("byteStride", elementSize)
                } else elementSize
                val sparse = info.optJSONObject("sparse")
                if (sparse == null && info.has("bufferView")) {
                    return Accessor(bytes, start(info), stride, componentType, normalized, count)
                }
                val dense = ByteBuffer.allocate(count * elementSize).order(ByteOrder.LITTLE_ENDIAN)
                if (info.has("bufferView")) {
                    val base = start(info)
                    for (item in 0 until count) {
                        for (byte in 0 until elementSize) {
                            dense.put(item * elementSize + byte, bytes.get(base + item * stride + byte))
                        }
                    }
                }
                if (sparse != null) {
                    val indices = sparse.getJSONObject("indices")
                    val indexStart = start(indices)
                    val indexType = indices.getInt("componentType")
                    val valueStart = start(sparse.getJSONObject("values"))
                    for (entry in 0 until sparse.getInt("count")) {
                        val item = when (indexType) {
                            5121 -> bytes.get(indexStart + entry).toInt() and 0xff
                            5123 -> bytes.getShort(indexStart + entry * 2).toInt() and 0xffff
                            5125 -> bytes.getInt(indexStart + entry * 4)
                            else -> error("Unsupported sparse index type")
                        }
                        check(item in 0 until count)
                        for (byte in 0 until elementSize) {
                            dense.put(item * elementSize + byte, bytes.get(valueStart + entry * elementSize + byte))
                        }
                    }
                }
                return Accessor(dense, 0, elementSize, componentType, normalized, count)
            }
            val joints = skin.getJSONArray("joints").length()
            val inverse = if (skin.has("inverseBindMatrices")) {
                accessor(skin.getInt("inverseBindMatrices"), 16).let { input ->
                    FloatArray(joints * 16) { input.float(it / 16, it % 16) }
                }
            } else {
                FloatArray(joints * 16) { if (it % 16 % 5 == 0) 1f else 0f }
            }
            val animation = gltf.getJSONArray("animations").objects().firstOrNull { it.optString("name") == figure }
                ?: return null
            val weightChannels = animation.getJSONArray("channels").objects()
                .filter { it.getJSONObject("target").optString("path") == "weights" }
                .associateBy { it.getJSONObject("target").getInt("node") }
            val meshes = gltf.getJSONArray("meshes")
            val parts = mutableListOf<SkinnedMesh>()
            val nodes = gltf.getJSONArray("nodes")
            for (nodeIndex in 0 until nodes.length()) {
                val node = nodes.getJSONObject(nodeIndex)
                if (!node.has("skin") || node.optString("name") == "mat") continue
                val mesh = meshes.getJSONObject(node.getInt("mesh"))
                val sampler = weightChannels[nodeIndex]?.let { channel ->
                    animation.getJSONArray("samplers").getJSONObject(channel.getInt("sampler"))
                }
                val interpolation = sampler?.optString("interpolation", "LINEAR")
                check(interpolation == null || interpolation == "LINEAR" || interpolation == "STEP")
                val times = sampler?.let { accessor(it.getInt("input"), 1) }
                    ?.let { input -> FloatArray(input.count) { input.float(it, 0) } }
                val values = sampler?.let { accessor(it.getInt("output"), 1) }
                for (primitive in mesh.getJSONArray("primitives").objects()) {
                    val attributes = primitive.getJSONObject("attributes")
                    val morphs = primitive.optJSONArray("targets")?.objects().orEmpty().map {
                        if (it.has("POSITION")) accessor(it.getInt("POSITION"), 3) else null
                    }
                    val rest = node.optJSONArray("weights") ?: mesh.optJSONArray("weights")
                    parts += SkinnedMesh(
                        accessor(attributes.getInt("POSITION"), 3),
                        accessor(attributes.getInt("JOINTS_0"), 4),
                        accessor(attributes.getInt("WEIGHTS_0"), 4),
                        morphs,
                        MorphWeights(
                            FloatArray(morphs.size) { rest?.optDouble(it, 0.0)?.toFloat() ?: 0f },
                            times,
                            values,
                            interpolation == "STEP",
                        ),
                    )
                }
            }
            return StretchSkinBounds(inverse, parts)
        }

        fun stages(source: ByteBuffer): Map<String, StretchStage> {
            val json = readJson(source.duplicate().order(ByteOrder.LITTLE_ENDIAN))
            val targets = json.optJSONArray("meshes")?.optJSONObject(0)
                ?.optJSONObject("extras")?.optJSONArray("targetNames")
            val offset = if (targets == null) -1 else (targets.length() - 2).takeIf {
                it >= 0 && targets.optString(it) == "inhale" && targets.optString(it + 1) == "blink"
            } ?: -1
            return json.getJSONArray("animations").objects().mapNotNull { animation ->
                val extras = animation.optJSONObject("extras") ?: return@mapNotNull null
                animation.getString("name") to StretchStage.from(extras, offset)
            }.toMap()
        }

        fun clipNames(source: ByteBuffer): List<String> =
            readJson(source.duplicate().order(ByteOrder.LITTLE_ENDIAN))
                .optJSONArray("animations")?.objects().orEmpty()
                .mapNotNull { it.optString("name").takeIf(String::isNotBlank) }

        fun readJson(bytes: ByteBuffer): JSONObject {
            check(bytes.getInt(0) == 0x46546c67 && bytes.getInt(4) == 2)
            val json = ByteArray(bytes.getInt(12))
            bytes.position(20)
            bytes.get(json)
            return JSONObject(json.toString(Charsets.UTF_8))
        }

        private fun JSONArray.objects() = List(length(), ::getJSONObject)

        private fun componentSize(type: Int) = when (type) {
            5121 -> 1
            5123 -> 2
            5126 -> 4
            else -> error("Unsupported component type")
        }
    }
}
