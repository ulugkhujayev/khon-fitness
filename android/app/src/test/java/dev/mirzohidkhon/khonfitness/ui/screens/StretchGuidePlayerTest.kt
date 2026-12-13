package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.ui.components.Figures
import dev.mirzohidkhon.khonfitness.ui.components.LocalStretchViewer
import dev.mirzohidkhon.khonfitness.ui.components.StretchDemonstration
import dev.mirzohidkhon.khonfitness.ui.components.StretchViewState
import dev.mirzohidkhon.khonfitness.ui.components.readDemoGuides
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StretchGuidePlayerTest {
    @get:Rule val compose = createComposeRule()
    private var figure by mutableStateOf("wgs")
    private var right by mutableStateOf(true)
    private var cycle by mutableStateOf<Float?>(null)
    private lateinit var view: StretchViewState
    private var viewers = 0
    private var starts = 0

    private fun open() {
        compose.setContent {
            CompositionLocalProvider(LocalStretchViewer provides { state ->
                DisposableEffect(Unit) {
                    viewers++
                    starts++
                    onDispose { viewers-- }
                }
                SideEffect { view = state }
            }) {
                KhonTheme {
                    StretchDemonstration(figure, mirror = right, exerciseCycle = cycle, fallbackCue = "Breathe slowly")
                }
            }
        }
    }

    @Test fun eachSideHasExactlyOneViewer() {
        open()
        for (name in Figures.keys) for (mirror in listOf(false, true)) {
            compose.runOnIdle { figure = name; right = mirror }
            compose.waitForIdle()
            assertEquals(1, viewers)
            assertEquals(name, view.figure)
            assertEquals(mirror, view.mirror)
            assertTrue(view.playing)
            assertNull(view.cycle)
            compose.onNodeWithContentDescription("View in 3D").assertDoesNotExist()
        }
    }

    @Test fun rightStepsThenServiceKeepOneSurface() {
        open()
        val timeline = view.timeline
        for ((label, target) in listOf("Step 2: Lower" to .04f, "Step 1: Set up" to 0f, "Step 3: Rotate" to .5f)) {
            compose.onNodeWithContentDescription(label).performClick().assertIsSelected()
            assertEquals(target, view.cycle)
            assertTrue(view.mirror)
            assertFalse(view.playing)
        }
        compose.onNodeWithContentDescription("Reset camera").performClick()
        compose.waitForIdle()
        assertEquals(1, view.resetSignal)
        for (fraction in listOf(0f, .5f, .75f, 0f)) {
            compose.runOnIdle { cycle = fraction }
            compose.waitForIdle()
            assertFalse(view.playing)
            assertEquals(fraction, view.cycle)
            assertSame(timeline, view.timeline)
            compose.onNodeWithContentDescription("Play demo").assertDoesNotExist()
        }
        assertEquals(1, starts)
        compose.runOnIdle { cycle = null; right = false }
        compose.waitForIdle()
        assertEquals(2, starts)
        assertNotSame(timeline, view.timeline)
        assertTrue(view.playing)
    }

    @Test fun nativeClockChoosesTheCueAndPauseDoesNotSeek() {
        open()
        compose.runOnIdle { view.timeline.follow(.5f) }
        compose.onNodeWithContentDescription("Step 3: Rotate").assertIsSelected()
        compose.onNodeWithText("reach your right hand up", substring = true).assertExists()
        compose.onNodeWithContentDescription("Pause demo").performClick()
        compose.waitForIdle()
        assertFalse(view.playing)
        assertNull(view.cycle)
        assertEquals(.5f, view.timeline.cycle, .001f)
        compose.onNodeWithContentDescription("Play demo").performClick()
        compose.waitForIdle()
        assertTrue(view.playing)
    }

    @Test fun previewAndRepsUseTheSameCueAtTheSamePose() {
        open()
        compose.runOnIdle { view.timeline.follow(.365f) }
        compose.onNodeWithContentDescription("Step 3: Rotate").assertIsSelected()
        compose.runOnIdle { cycle = .365f }
        compose.onNodeWithText("reach your right hand up", substring = true).assertExists()
        compose.runOnIdle { figure = "needle"; cycle = 0f }
        compose.onNodeWithText("Start on hands and knees", substring = true).assertExists()
        compose.runOnIdle { cycle = .5f }
        compose.onNodeWithText("Rest your right shoulder", substring = true).assertExists()
        compose.runOnIdle { cycle = .76f }
        compose.onNodeWithText("Slide your right arm", substring = true).assertExists()
    }

    @Test fun movingGuidesFollowTheAuthoredKneesAndSpine() {
        open()
        for ((key, start, peak) in listOf(
            Triple("elephant", "Step 3: Switch", "Step 2: Bend one knee"),
            Triple("catcow", "Step 2: Round", "Step 3: Arch"),
        )) {
            compose.runOnIdle { figure = key }
            compose.onNodeWithContentDescription(start).assertIsSelected()
            compose.runOnIdle { view.timeline.follow(.5f) }
            compose.onNodeWithContentDescription(peak).assertIsSelected()
        }
    }

    @Test fun missingGuidesHaveTextAndNoViewer() {
        assertTrue(readDemoGuides(ApplicationProvider.getApplicationContext(), "missing.json").isEmpty())
        open()
        for (name in listOf("", "unknown")) {
            compose.runOnIdle { figure = name }
            compose.onNodeWithText("Breathe slowly").assertExists()
            compose.onNodeWithContentDescription("Reset camera").assertDoesNotExist()
            assertEquals(0, viewers)
        }
    }
}
