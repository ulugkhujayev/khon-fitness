package dev.mirzohidkhon.khonfitness.timer

import dev.mirzohidkhon.khonfitness.data.DemoStep
import dev.mirzohidkhon.khonfitness.data.StepNode
import dev.mirzohidkhon.khonfitness.data.StretchDemo
import dev.mirzohidkhon.khonfitness.data.stepNodes
import dev.mirzohidkhon.khonfitness.data.forDemoSide
import org.junit.Assert.*
import org.junit.Test

class StretchDemoTest {
    private val guide = StretchDemo("Test", listOf(
        DemoStep("Set up", "Left leg", 0f, 0f),
        DemoStep("Move", "Move left", .25f, .1f),
        DemoStep("Hold", "Hold", .5f, .4f),
    ))

    @Test fun `the preview follows the native clock in both directions`() {
        assertEquals(listOf(0, 1, 2, 1, 0), listOf(0f, .25f, .5f, .75f, 1f).map { guide.stepAt(it) })
    }

    @Test fun `a selected step fills the line up to its node`() {
        assertEquals(listOf(0f, 0.5f, 1f), (0..2).map(guide::stepFill))
    }
    @Test fun `a one-step guide has no line to fill`() {
        val one = guide.copy(steps = guide.steps.take(1))
        assertEquals(0f, one.stepFill(0), 0f)
    }
    @Test fun `a cue starts at its boundary on the way in and reverses on the way out`() {
        assertEquals(listOf(0, 1, 1, 2, 2, 1, 0),
            listOf(.09f, .1f, .39f, .4f, .5f, .61f, .91f).map(guide::stepAt))
    }

    @Test fun `right side reverses instructions without damaging other words`() {
        assertEquals("Right hand under your left arm. Stay upright.",
            "Left hand under your right arm. Stay upright.".forDemoSide(true))
        assertEquals("Left hand", "Left hand".forDemoSide(false))
    }
    @Test fun `timeline nodes before the shown step are done, the shown one stands out, later ones wait`() {
        assertEquals(listOf(StepNode.SHOWN, StepNode.LATER, StepNode.LATER), stepNodes(3, 0))
        assertEquals(listOf(StepNode.DONE, StepNode.SHOWN, StepNode.LATER), stepNodes(3, 1))
        assertEquals(listOf(StepNode.DONE, StepNode.DONE, StepNode.SHOWN), stepNodes(3, 2))
    }
}
