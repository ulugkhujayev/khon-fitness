package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiFitnessNotesTest {
    @get:Rule val compose = createComposeRule()

    private var state by mutableStateOf<TimerState?>(null)
    private var batteryOk by mutableStateOf(true)
    private var holds by mutableStateOf(true)
    private var taps = 0
    private var shown = false

    private fun timer(st: TimerState?) {
        state = st
        if (shown) { compose.waitForIdle(); return }
        shown = true
        compose.setContent {
            KhonTheme {
                TimerContent(state, LiveHeart.Searching, emptyList(), MockupSession.MAX, batteryOk, onStop = {}, onBattery = {}, onPrimary = {},
                    miFitnessHolds = holds, onMiFitness = { taps++ })
            }
        }
        compose.waitForIdle()
    }

    private val density get() = compose.density.density
    private fun dp(r: Rect) = Rect(r.left / density, r.top / density, r.right / density, r.bottom / density)
    private fun spoken(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
    private fun all(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { if (spoken(n) != null) out += n; n.children.forEach(::walk) }
        walk(compose.onRoot().fetchSemanticsNode())
        return out
    }
    private fun miButtons() = compose.onAllNodesWithContentDescription(MI_FITNESS_NOTE).fetchSemanticsNodes()

    @Test fun `the button shows while Mi Fitness holds the band, is 48 dp, taps through, and moves nothing`() {
        holds = false
        timer(MockupSession.frames.getValue("work2").state)
        assertTrue(miButtons().isEmpty())
        val without = all().map { spoken(it) to dp(it.boundsInRoot) }
        holds = true
        compose.waitForIdle()
        val b = dp(miButtons().single().boundsInRoot)
        assertEquals(48f, b.width, 0.5f)
        assertEquals(48f, b.height, 0.5f)
        assertEquals(72f, b.left, 0.5f)
        compose.onNodeWithContentDescription(MI_FITNESS_NOTE).performClick()
        assertEquals(1, taps)
        assertEquals(without, all().filter { spoken(it) != MI_FITNESS_NOTE }.map { spoken(it) to dp(it.boundsInRoot) })
    }

    @Test fun `before Start it shows too, so the owner can act before the run`() {
        timer(MockupSession.state(0.0).copy(awaitingStart = true))
        assertEquals(1, miButtons().size)
    }

    @Test fun `next to the battery button it moves right and does not overlap`() {
        batteryOk = false
        timer(MockupSession.frames.getValue("work2").state)
        val battery = dp(compose.onNodeWithContentDescription(BATTERY_NOTE).fetchSemanticsNode().boundsInRoot)
        val mi = dp(miButtons().single().boundsInRoot)
        assertEquals(128f, mi.left, 0.5f)
        assertFalse(battery.overlaps(mi))
    }

    @Test fun `no state and a done run show no Mi Fitness button`() {
        for (st in listOf(null, MockupSession.state(0.0).copy(index = 8))) {
            timer(st)
            assertTrue(miButtons().isEmpty())
        }
    }

    private var miState by mutableStateOf(MiFitness.OFF_BAND)
    private var wanted by mutableStateOf(true)

    private fun note(state: MiFitness, wanted: Boolean) {
        miState = state
        this.wanted = wanted
        if (shown) { compose.waitForIdle(); return }
        shown = true
        compose.setContent { KhonTheme { MiFitnessBackNote(access = MiFitnessAccess(miState, this.wanted) { taps++ }) } }
        compose.waitForIdle()
    }

    @Test fun `the cardio note shows only when the band link is wanted and Mi Fitness is off the band`() {
        note(MiFitness.OFF_BAND, wanted = true)
        compose.onNodeWithText(MI_FITNESS_BACK_TITLE).performClick()
        assertEquals(1, taps)
        compose.onNodeWithText(MI_FITNESS_BACK_FOOTER).fetchSemanticsNode()
    }

    @Test fun `the cardio note hides when Mi Fitness holds the band, is absent, or no band link is wanted`() {
        for ((state, wanted) in listOf(MiFitness.HOLDS_BAND to true, MiFitness.ABSENT to true, MiFitness.OFF_BAND to false)) {
            note(state, wanted)
            assertTrue("$state $wanted", compose.onAllNodesWithText(MI_FITNESS_BACK_TITLE).fetchSemanticsNodes().isEmpty())
        }
    }
}
