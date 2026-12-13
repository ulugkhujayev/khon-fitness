package dev.mirzohidkhon.khonfitness.ui.components

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class Stretch3dSkinBoundsTest {
    private val identity = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

    private fun binary(): ByteArray {
        val buffer = ByteBuffer.allocate(216).order(ByteOrder.LITTLE_ENDIAN)
        floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f).forEach(buffer::putFloat)
        repeat(8) { buffer.put(0) }
        floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f).forEach(buffer::putFloat)
        identity.forEach(buffer::putFloat)
        buffer.putShort(1).putShort(0)
        floatArrayOf(0f, 2f, 0f).forEach(buffer::putFloat)
        floatArrayOf(.5f, 0f, 0f, 0f, 2f, 0f).forEach(buffer::putFloat)
        floatArrayOf(.5f, 0f, 0f, .5f, 0f, 0f).forEach(buffer::putFloat)
        floatArrayOf(0f, 0f, 0f, 0f, 2f, 0f).forEach(buffer::putFloat)
        return buffer.array()
    }

    private fun model(morph: Int): ByteBuffer {
        val sparse = """"sparse":{"count":1,"indices":{"bufferView":4,"componentType":5123},"values":{"bufferView":5}}"""
        val json = """
            {"asset":{"version":"2.0"},
             "buffers":[{"byteLength":216}],
             "bufferViews":[
               {"buffer":0,"byteOffset":0,"byteLength":24},
               {"buffer":0,"byteOffset":24,"byteLength":8},
               {"buffer":0,"byteOffset":32,"byteLength":32},
               {"buffer":0,"byteOffset":64,"byteLength":64},
               {"buffer":0,"byteOffset":128,"byteLength":2},
               {"buffer":0,"byteOffset":132,"byteLength":12},
               {"buffer":0,"byteOffset":144,"byteLength":24},
               {"buffer":0,"byteOffset":168,"byteLength":24},
               {"buffer":0,"byteOffset":192,"byteLength":24}],
             "accessors":[
               {"bufferView":0,"componentType":5126,"count":2,"type":"VEC3"},
               {"bufferView":1,"componentType":5121,"count":2,"type":"VEC4"},
               {"bufferView":2,"componentType":5126,"count":2,"type":"VEC4"},
               {"bufferView":3,"componentType":5126,"count":1,"type":"MAT4"},
               {"componentType":5126,"count":2,"type":"VEC3",$sparse},
               {"bufferView":6,"componentType":5126,"count":2,"type":"VEC3"},
               {"bufferView":7,"componentType":5126,"count":2,"type":"VEC3",$sparse},
               {"bufferView":8,"componentType":5126,"count":2,"type":"VEC3"}],
             "meshes":[{"weights":[1],"primitives":[{
               "attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2},
               "targets":[{"POSITION":$morph}]}]}],
             "skins":[{"joints":[1],"inverseBindMatrices":3}],
             "nodes":[{"name":"body","mesh":0,"skin":0},{"name":"root"}],
             "animations":[{"name":"clip","channels":[],"samplers":[]}]}
        """.trimIndent().toByteArray()
        val bin = binary()
        val text = json + ByteArray((4 - json.size % 4) % 4) { ' '.code.toByte() }
        val total = 12 + 8 + text.size + 8 + bin.size
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46546c67).putInt(2).putInt(total)
            .putInt(text.size).putInt(0x4e4f534a).put(text)
            .putInt(bin.size).putInt(0x004e4942).put(bin)
            .flip() as ByteBuffer
    }

    private fun fitDistance(morph: Int): Double = runBlocking {
        val bounds = checkNotNull(StretchSkinBounds.read(model(morph), "clip"))
        bounds.measure(listOf(StretchSkinBounds.Pose(0f, identity.copyOf()))).distance(12.0, .8)
    }

    @Test
    fun sparseMorphTargetWithoutABaseViewStartsFromZeros() {
        assertEquals(fitDistance(morph = 7), fitDistance(morph = 4), 0.0)
    }

    @Test
    fun sparseMorphTargetReplacesOnlyItsIndexedElementsOfTheBaseView() {
        assertEquals(fitDistance(morph = 5), fitDistance(morph = 6), 0.0)
        assertNotEquals(fitDistance(morph = 4), fitDistance(morph = 6), 1e-6)
    }

    @Test
    fun realModelHasBoundsForEveryClip() = runBlocking {
        val bytes = File("src/main/assets/stretch_3d/man.glb").readBytes()
        val model = ByteBuffer.wrap(bytes)
        val clips = StretchSkinBounds.clipNames(model)
        assertEquals(9, clips.size)
        for (clip in clips) {
            val bounds = assertNotNullAndGet(clip, StretchSkinBounds.read(model, clip))
            val joints = FloatArray(bounds.jointCount * 16) { identity[it % 16] }
            val distance = bounds.measure(listOf(StretchSkinBounds.Pose(0f, joints))).distance(12.0, .8)
            assertTrue("$clip distance $distance", distance.isFinite() && distance > STRETCH_NEAR_PLANE)
        }
    }

    private fun <T : Any> assertNotNullAndGet(clip: String, value: T?): T {
        assertNotNull(clip, value)
        return value!!
    }
}
