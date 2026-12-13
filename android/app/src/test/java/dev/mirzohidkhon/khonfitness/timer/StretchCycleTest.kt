package dev.mirzohidkhon.khonfitness.timer

import dev.mirzohidkhon.khonfitness.ui.screens.stretchCycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StretchCycleTest {
    private val phase = Phase(PhaseKind.WORK, 20, 0, figure = "wgs", reps = 4)
    private val ready = TimerState("r:run", "Daily", listOf(phase), remaining = 20.0, stretch = true)

    @Test fun preparationDoesNotSpendRepTime() {
        assertNull(ready.stretchCycle())
        val preparing = ready.begin().tick(1.0)
        assertEquals(0f, preparing.stretchCycle())
        val paused = preparing.copy(paused = true).tick(5.0)
        assertEquals(0f, paused.stretchCycle())
        assertEquals(0f, paused.copy(paused = false).tick(2.0).stretchCycle())
    }

    @Test fun repsFollowBothHalvesAndRestartAtTenSeconds() {
        val work = ready.begin().tick(3.0)
        assertEquals(.25f, work.tick(6.25).stretchCycle())
        assertEquals(.5f, work.tick(7.5).copy(paused = true).stretchCycle())
        assertEquals(.75f, work.tick(8.75).stretchCycle())
        assertEquals(0f, work.tick(10.0).stretchCycle())
    }

    @Test fun holdStaysAtThePeak() {
        val hold = ready.copy(phases = listOf(phase.copy(reps = 0))).begin()
        assertEquals(.5f, hold.stretchCycle())
        assertEquals(.5f, hold.tick(12.0).stretchCycle())
    }
}
