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

    @Test fun rotationCueStartsAsTheHandRisesAndLastsUntilItComesDown() {
        val guide = guides.getValue("wgs")
        for (cycle in listOf(.22f, .365f, .5f, .635f, .78f)) {
            assertEquals("Rotate", guide.steps[guide.stepAt(cycle)].title)
        }
    }

    @Test fun plowLiftShowsRaisedFeetBeforeTheHipsRollOver() {
        val plow = guides.getValue("plow")
        val lift = plow.steps[1].cycle
        assertTrue("Lift at $lift", lift in .15f..0.22f)
        assertEquals(1, plow.stepAt(lift))
        assertTrue(plow.steps[2].cycle in .28f..0.36f)
    }

    @Test fun repeatedHoldsAndPreviewsFollowEverySelectedPoseInBothDirections() {
        for ((key, guide) in guides) {
            for (i in guide.steps.indices) {
                val marker = guide.steps[i].cycle
                for (cycle in listOf(marker, 1f - marker)) {
                    assertEquals("$key at $cycle", i, guide.stepAt(cycle))
                }
            }
        }
    }

    @Test fun `every figure key has a guide`() {
        assertEquals(Figures.keys.toSet(), guides.keys)
    }

    @Test fun `only instructions remain in the guide folder`() {
        assertEquals(setOf("guides.json"), File(assets, "stretch_demos").list()!!.toSet())
        for ((key, guide) in guides) {
            assertTrue(key, guide.steps.isNotEmpty())
            assertEquals(key, 0f, guide.steps.minOf { it.cueFrom }, 0f)
            assertTrue(key, guide.steps.all { it.cycle in 0f..0.5f && it.cueFrom in 0f..it.cycle })
            assertTrue(key, guide.steps.all { it.title.isNotBlank() && it.instruction.isNotBlank() })
        }
    }
}
