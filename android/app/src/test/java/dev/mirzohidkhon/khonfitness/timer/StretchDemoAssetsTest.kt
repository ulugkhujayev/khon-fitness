package dev.mirzohidkhon.khonfitness.timer

import dev.mirzohidkhon.khonfitness.data.StretchDemo
import dev.mirzohidkhon.khonfitness.ui.components.Figures
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StretchDemoAssetsTest {
    private val assets = File("src/main/assets")
    private val guides = Json.decodeFromString<Map<String, StretchDemo>>(File(assets, "stretch_demos/guides.json").readText())

    @Test fun `every figure key has a guide`() {
        assertEquals(Figures.keys.toSet(), guides.keys)
    }

    @Test fun `only instructions remain in the guide folder`() {
        assertEquals(setOf("guides.json"), File(assets, "stretch_demos").list()!!.toSet())
        for ((key, guide) in guides) {
            assertTrue(key, guide.steps.isNotEmpty())
            assertTrue(key, guide.steps.all { it.title.isNotBlank() && it.instruction.isNotBlank() })
        }
    }
}
