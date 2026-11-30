package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.timer.buildPhases
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The band's heart rate line on the interval timer: text, color, spoken text, and a countdown that stays put. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimerHeartLineTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val work = TimerState("t1", "Bike intervals", buildPhases(0, 240, 180, 4), index = 2, remaining = 152.0, elapsed = 508.0)
    private var heart by mutableStateOf<LiveHeart>(LiveHeart.Off)
    private lateinit var view: android.view.View

    private fun show(h: LiveHeart, max: Int?, batteryOk: Boolean = true) {
        heart = h
        compose.setContent {
            view = LocalView.current
            KhonTheme { TimerContent(work, null, heart, max, batteryOk, onStop = {}, onBattery = {}, onPrimary = {}) }
        }
        compose.waitForIdle()
    }

    private fun line() = compose.onNodeWithTag(HEART_LINE_TAG)
    private fun spoken() = line().fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single()
    private fun countdown(): Rect = compose.onNodeWithText("2:32").fetchSemanticsNode().boundsInRoot

    /** The brightest pixel of the line, 0 to 255: white text reaches 255, text at 75 percent white does not. */
    private fun brightest(): Int {
        val bmp = compose.nodeImage(view, line())
        var top = 0
        for (x in 0 until bmp.width) for (y in 0 until bmp.height) {
            val p = bmp.getPixel(x, y)
            top = maxOf(top, minOf(android.graphics.Color.red(p), android.graphics.Color.green(p), android.graphics.Color.blue(p)))
        }
        return top
    }

    @Test fun `off shows no line`() {
        show(LiveHeart.Off, 181)
        line().assertDoesNotExist()
        assertTrue(compose.onAllNodes(hasText("bpm", substring = true)).fetchSemanticsNodes().isEmpty())
        assertNull(heartLine(LiveHeart.Off, 181))
    }

    @Test fun `searching is a muted dash`() {
        val l = heartLine(LiveHeart.Searching, 181)!!
        assertEquals("– bpm", l.text)
        assertTrue(l.muted)
        show(LiveHeart.Searching, 181)
        assertEquals("Heart rate, no signal", spoken())
        assertTrue("brightest ${brightest()}", brightest() < 230)
    }

    @Test fun `live shows bpm and percent of max with a white number`() {
        val l = heartLine(LiveHeart.Live(142), 181)!!
        assertEquals("142 bpm · 78%", l.text)
        assertFalse(l.muted)
        show(LiveHeart.Live(142), 181)
        assertEquals("Heart rate 142 beats per minute, 78 percent of max", spoken())
        assertTrue("brightest ${brightest()}", brightest() >= 250)
    }

    @Test fun `live without a max shows no percent`() {
        val l = heartLine(LiveHeart.Live(142), null)!!
        assertEquals("142 bpm", l.text)
        assertFalse(l.text.contains('%'))
        show(LiveHeart.Live(142), null)
        assertEquals("Heart rate 142 beats per minute", spoken())
    }

    @Test fun `held is the live text in muted white`() {
        val l = heartLine(LiveHeart.Held(142), 181)!!
        assertEquals("142 bpm · 78%", l.text)
        assertTrue(l.muted)
        show(LiveHeart.Held(142), 181)
        assertTrue("brightest ${brightest()}", brightest() < 230)
    }

    @Test fun `the line is not a live region`() {
        show(LiveHeart.Searching, 181)
        assertNull(line().fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        heart = LiveHeart.Live(142)
        compose.waitForIdle()
        assertNull(line().fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun `searching, live and held keep the countdown in place`() {
        show(LiveHeart.Searching, 181)
        val searching = countdown()
        val height = line().fetchSemanticsNode().boundsInRoot.height
        for (h in listOf(LiveHeart.Live(142), LiveHeart.Held(142), LiveHeart.Live(99), LiveHeart.Searching)) {
            heart = h
            compose.waitForIdle()
            assertEquals("$h", searching, countdown())
            assertEquals("$h", height, line().fetchSemanticsNode().boundsInRoot.height)
        }
    }

    @Test @Config(fontScale = 1.3f) fun `large text with the battery note keeps pause on screen and the line whole`() {
        show(LiveHeart.Live(188), 190, batteryOk = false)
        val root = compose.onRoot().fetchSemanticsNode().size
        val pause = compose.onNodeWithText("Pause").fetchSemanticsNode().boundsInRoot
        assertTrue("pause $pause in $root", pause.top >= 0f && pause.bottom <= root.height)
        compose.onNodeWithText("Battery settings").assertExists()
        assertEquals("188 bpm · 99%", heartLine(LiveHeart.Live(188), 190)!!.text)
        val l = line().fetchSemanticsNode().boundsInRoot
        val side = 16 * view.resources.displayMetrics.density
        // A clipped single line fills the whole width it gets; a whole one is narrower.
        assertTrue("line $l in $root", l.left > side && l.right < root.width - side)
        val c = countdown()
        assertTrue("countdown $c", c.left >= 0f && c.right <= root.width)
    }
}
