package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.mirzohidkhon.khonfitness.band.HeartPoint
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.timer.TimerService
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.timer.buildPhases
import dev.mirzohidkhon.khonfitness.ui.components.HEART_GRAPH
import dev.mirzohidkhon.khonfitness.ui.components.SectionLayout
import dev.mirzohidkhon.khonfitness.ui.components.showsNumber
import dev.mirzohidkhon.khonfitness.ui.theme.K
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
import kotlin.math.hypot

/** The interval timer as design A ("horizon"): layout, states, labels, and sizes that the system font scale never changes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimerHorizonTest {
    @get:Rule val compose = createComposeRule()

    private var state by mutableStateOf<TimerState?>(null)
    private var heart by mutableStateOf<LiveHeart>(LiveHeart.Off)
    private var trace by mutableStateOf<List<HeartPoint>>(emptyList())
    private var max by mutableStateOf<Int?>(MockupSession.MAX)
    private var batteryOk by mutableStateOf(true)
    private var fontScale by mutableStateOf<Float?>(null)
    private val primaries = mutableListOf<TimerState>()
    private var batteryTaps = 0

    private fun show(f: MockupSession.Frame) = show(f.state, f.heart, f.trace)

    private var shown = false

    private fun show(st: TimerState?, h: LiveHeart, t: List<HeartPoint>) {
        state = st; heart = h; trace = t
        if (shown) { compose.waitForIdle(); return }
        shown = true
        compose.setContent {
            KhonTheme {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale ?: d.fontScale)) {
                    TimerContent(state, heart, trace, max, batteryOk, onStop = {}, onBattery = { batteryTaps++ }, onPrimary = { primaries += it })
                }
            }
        }
        compose.waitForIdle()
    }

    private val frames = MockupSession.frames
    private val density get() = compose.density.density
    private fun dp(r: Rect) = Rect(r.left / density, r.top / density, r.right / density, r.bottom / density)
    private fun countdown() = compose.onNodeWithTag(COUNTDOWN_TAG, useUnmergedTree = true).fetchSemanticsNode()
    private fun bpm() = compose.onNodeWithTag(BPM_TAG, useUnmergedTree = true).fetchSemanticsNode()
    private fun bpmShown() = compose.onAllNodesWithTag(BPM_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun named(label: String) = compose.onNodeWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNode()
    private fun spoken(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    private fun all(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { out += n; n.children.forEach(::walk) }
        walk(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return out
    }

    private fun countdownText() = countdown().config[SemanticsProperties.Text].joinToString { it.text }
    private fun texts() = all().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    @Test fun `H9 nor4x4 at 360 dp is eight sections as wide as their seconds with 3 dp gaps, filling the width`() {
        val seconds = MockupSession.phases.map { it.seconds }
        assertEquals(listOf(600, 240, 180, 240, 180, 240, 180, 240), seconds)
        assertSections(seconds, expectNumbers = true)
        assertSections(buildPhases(0, 240, 180, 4).map { it.seconds }, expectNumbers = true)
        assertSections(buildPhases(600, 240, 180, 1).map { it.seconds }, expectNumbers = true)
        val twelve = buildPhases(600, 240, 180, 12)
        assertEquals(24, twelve.size)
        assertSections(twelve.map { it.seconds }, expectNumbers = false)
    }

    private fun assertSections(seconds: List<Int>, expectNumbers: Boolean) {
        val l = SectionLayout(seconds, 360f, 3f)
        assertEquals(seconds.size, l.count)
        val perSecond = l.width(0) / seconds[0]
        for (i in seconds.indices) {
            assertEquals("width $i", perSecond * seconds[i], l.width(i), 0.001f)
            if (i > 0) assertEquals("gap before $i", 3f, l.left(i) - (l.left(i - 1) + l.width(i - 1)), 0.001f)
        }
        assertEquals(0f, l.left(0), 0f)
        assertEquals(360f, l.left(seconds.lastIndex) + l.width(seconds.lastIndex), 0.001f)
        assertEquals(seconds.toString(), expectNumbers, (seconds.indices).all { l.showsNumber(it) })
    }

    @Test fun `the mockup data is the data of session js`() {
        val s = MockupSession.samples
        assertEquals(819, s.size)
        assertEquals(275, s[100].first)
        assertEquals(107.469388, s[100].second, 1e-5)
        assertEquals(2100 to 174.231249, s.last().first to Math.round(s.last().second * 1e6) / 1e6)
    }

    @Test fun `H11 live, held, searching and off show the bpm as the design says, and the no-band layout only without points`() {
        val w = frames.getValue("work2")
        show(w.state, LiveHeart.Live(162), w.trace)
        assertEquals("Heart rate 162 beats per minute, 90 percent of max", spoken(bpm()))
        assertTrue("bpm width ${bpm().size}", bpm().size.width > 0)
        assertEquals(K.Zone3, bpmColor(LiveHeart.Live(162), 181, dim = false))
        assertEquals(136f, dp(countdown().boundsInRoot).height, 0.5f)

        heart = LiveHeart.Held(141); compose.waitForIdle()
        assertEquals("Heart rate 141 beats per minute, 78 percent of max", spoken(bpm()))
        assertEquals(K.TimerInk.copy(alpha = 0.4f), bpmColor(LiveHeart.Held(141), 181, dim = false))

        heart = LiveHeart.Searching; compose.waitForIdle()
        assertEquals("Heart rate, no signal", spoken(bpm()))
        assertEquals("no number while searching", 0, bpm().size.width)

        heart = LiveHeart.Off; compose.waitForIdle()
        assertFalse(bpmShown())
        assertEquals("the graph look while points remain", 136f, dp(countdown().boundsInRoot).height, 0.5f)

        trace = emptyList(); compose.waitForIdle()
        assertFalse(bpmShown())
        assertEquals("the no-band look", 156f, dp(countdown().boundsInRoot).height, 0.5f)
        assertEquals(48f, dp(countdown().boundsInRoot).top, 0.5f)
    }

    @Test fun `H12 without a max the bpm is in ink and spoken without a percent`() {
        max = null
        val w = frames.getValue("work2")
        show(w.state, LiveHeart.Live(162), w.trace)
        assertEquals("Heart rate 162 beats per minute", spoken(bpm()))
        assertEquals(K.TimerInk, bpmColor(LiveHeart.Live(162), null, dim = false))
    }

    @Test fun `H13 waiting for Start shows the first section's time and Start sends begin`() {
        val ready = MockupSession.state(0.0).copy(awaitingStart = true)
        show(ready, LiveHeart.Off, emptyList())
        assertEquals("10:00", countdownText())
        assertEquals("Ready", spoken(compose.onNodeWithContentDescription("Ready", useUnmergedTree = true).fetchSemanticsNode()))
        assertEquals(136f, dp(countdown().boundsInRoot).height, 0.5f)
        compose.onNodeWithContentDescription("Start timer").performClick()
        assertEquals(listOf(ready), primaries)
        assertEquals(TimerService.ACTION_BEGIN, primaryAction(ready))
        assertEquals(TimerService.ACTION_RESUME, primaryAction(ready.copy(awaitingStart = false, paused = true)))
        assertEquals(TimerService.ACTION_PAUSE, primaryAction(ready.copy(awaitingStart = false)))
    }

    @Test fun `H13 get ready shows the one digit and Pause`() {
        show(MockupSession.state(0.0).copy(preparation = 2.4), LiveHeart.Searching, emptyList())
        assertEquals("3", countdownText())
        named("Pause")
        named("Get ready")
    }

    @Test fun `H13 no state and a done run show Stop only, also without the battery exemption`() {
        batteryOk = false
        for (st in listOf(null, MockupSession.state(0.0).copy(index = 8))) {
            show(st, LiveHeart.Off, emptyList())
            val labels = all().mapNotNull { spoken(it) }
            assertEquals(listOf("Stop"), labels)
            assertEquals(emptyList<String>(), texts())
        }
    }

    @Test fun `H14 no visible text holds a letter in any state`() {
        val digits = Regex("^[0-9:]+$|^×60$")
        val w = frames.getValue("work2")
        val cases = frames.values.map { Triple(it.state, it.heart, it.trace) } + listOf(
            Triple(w.state, LiveHeart.Searching, w.trace),
            Triple(w.state, LiveHeart.Off, w.trace),
            Triple(MockupSession.state(0.0).copy(awaitingStart = true), LiveHeart.Off, emptyList()),
            Triple(MockupSession.state(0.0).copy(preparation = 2.4), LiveHeart.Searching, emptyList()),
            Triple(null, LiveHeart.Off, emptyList()),
        )
        batteryOk = false
        for ((st, h, t) in cases) {
            show(st, h, t)
            val seen = texts()
            if (st != null) assertTrue("the countdown is walked", seen.any { it.any(Char::isDigit) })
            val bad = seen.filterNot { digits.matches(it) }
            assertTrue("$bad in ${st?.let(::sectionLabel)}", bad.isEmpty())
        }
    }

    @Test @Config(fontScale = 1.3f) fun `H15 10_00 and 0_07 fit, and font scale 1_3 lays out as 1_0`() {
        for (st in listOf(MockupSession.state(0.0), MockupSession.state(833.0))) {
            for (h in listOf(LiveHeart.Searching, LiveHeart.Off)) {
                fontScale = null
                show(st, h, emptyList())
                val text = texts().first { it.contains(':') }
                assertTrue(text, text == "10:00" || text == "0:07")
                val atSystem = all().map { it.config.getOrNull(SemanticsProperties.ContentDescription) to dp(it.boundsInRoot) }
                val layout = mutableListOf<TextLayoutResult>()
                countdown().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout)
                val lr = layout.single()
                assertFalse("$text taller than its room", lr.didOverflowHeight)
                assertTrue("$text drawn past its box: ${lr.getBoundingBox(text.length - 1)} in ${lr.size}", lr.getBoundingBox(text.length - 1).right <= lr.size.width && lr.getLineRight(0) <= lr.size.width)
                val c = dp(countdown().boundsInRoot)
                assertTrue("$text inside the 12 dp sides: $c", c.left >= 11.99f && c.right <= 348.01f)

                fontScale = 1f
                compose.waitForIdle()
                val atOne = all().map { it.config.getOrNull(SemanticsProperties.ContentDescription) to dp(it.boundsInRoot) }
                assertEquals(atOne, atSystem)
            }
        }
        assertEquals(1.3f, compose.density.fontScale, 0f)
    }

    @Test fun `H16 the battery button shows without the exemption, is 48 dp, taps through and speaks the note, and moves nothing`() {
        val w = frames.getValue("work2")
        show(w.state, w.heart, w.trace)
        assertTrue(compose.onAllNodesWithContentDescription(BATTERY_NOTE).fetchSemanticsNodes().isEmpty())
        val without = all().filter { spoken(it) != BATTERY_NOTE }.map { spoken(it) to dp(it.boundsInRoot) }
        batteryOk = false
        compose.waitForIdle()
        val b = named(BATTERY_NOTE)
        assertEquals(48f, dp(b.boundsInRoot).width, 0.5f)
        assertEquals(48f, dp(b.boundsInRoot).height, 0.5f)
        compose.onNodeWithContentDescription(BATTERY_NOTE).performClick()
        assertEquals(1, batteryTaps)
        assertEquals(without, all().filter { spoken(it) != BATTERY_NOTE }.map { spoken(it) to dp(it.boundsInRoot) })
    }

    @Test fun `H17 Stop, the bottom button and the battery button are 48 dp or more, Stop and the bottom button over 400 dp apart`() {
        batteryOk = false
        val w = frames.getValue("work2")
        show(w.state, w.heart, w.trace)
        for (label in listOf("Stop", "Pause", BATTERY_NOTE)) {
            val r = dp(named(label).boundsInRoot)
            assertTrue("$label $r", r.width >= 48f && r.height >= 48f)
        }
        val a = dp(named("Stop").boundsInRoot).center
        val b = dp(named("Pause").boundsInRoot).center
        assertTrue("${hypot(a.x - b.x, a.y - b.y)}", hypot(a.x - b.x, a.y - b.y) > 400f)
    }

    @Test fun `H18 each state speaks the labels of the design and only the section is a live region`() {
        val w = frames.getValue("work2")
        val cases = listOf(
            Triple(frames.getValue("warmup-early"), "Warm-up", "Pause"),
            Triple(w, "Work, round 2 of 4", "Pause"),
            Triple(frames.getValue("rest3-hole"), "Rest, round 3 of 4", "Pause"),
            Triple(frames.getValue("paused"), "Paused", "Resume"),
            Triple(MockupSession.Frame(MockupSession.state(0.0).copy(awaitingStart = true), LiveHeart.Off, emptyList()), "Ready", "Start timer"),
            Triple(MockupSession.Frame(MockupSession.state(0.0).copy(preparation = 1.0), LiveHeart.Searching, emptyList()), "Get ready", "Pause"),
        )
        for ((f, section, button) in cases) {
            show(f)
            named("Stop")
            named(button)
            named(HEART_GRAPH)
            val live = all().filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }
            assertEquals(section, listOf(section), live.map { spoken(it) })
            assertEquals(LiveRegionMode.Polite, live.single().config[SemanticsProperties.LiveRegion])
            assertNull(named(HEART_GRAPH).config.getOrNull(SemanticsProperties.LiveRegion))
            assertEquals(emptyList<SemanticsNode>(), generateSequence(countdown()) { it.parent }.filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }.toList())
            if (f.heart != LiveHeart.Off) assertEquals(heartSpoken(f.heart, MockupSession.MAX), spoken(bpm()))
            if (f.heart != LiveHeart.Off) assertNull(bpm().config.getOrNull(SemanticsProperties.LiveRegion))
        }
    }
}
