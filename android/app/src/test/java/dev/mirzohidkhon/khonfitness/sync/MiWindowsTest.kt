package dev.mirzohidkhon.khonfitness.sync

import android.graphics.Rect
import android.graphics.Region
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiWindowsTest {
    private val chart = MiWindow(8, 2, true, Region(0, 80, 1080, 2220))
    private val tap = MiTouch(428, 944)
    private val swipe = MiTouch(428, 1900, 308)
    private val bubble = MiWindow(9, 3, false, Region(420, 940, 500, 1020))

    @Test fun aNonFocusableWindowCanBlockBothATapAndTheMiddleOfASwipe() {
        for (touch in listOf(tap, swipe, swipe.copy(y = swipe.toY, toY = swipe.y))) {
            assertTrue(clearPath(listOf(chart), chart.id, touch))
            assertFalse(clearPath(listOf(chart, bubble), chart.id, touch))
            assertFalse(clearPath(listOf(bubble.copy(layer = chart.layer), chart), chart.id, touch))
            assertTrue(clearPath(listOf(chart, bubble.copy(layer = 1)), chart.id, touch))
            assertTrue(clearPath(listOf(chart, bubble.copy(area = Region(0, 0, 1080, 80))), chart.id, touch))
        }
    }

    @Test fun missingAmbiguousAndObscuredWindowsCancelTheGesture() {
        assertFalse(clearPath(emptyList(), chart.id, tap))
        assertFalse(clearPath(listOf(chart), 13, tap))
        assertFalse(clearPath(listOf(chart, chart), chart.id, tap))
        assertFalse(clearPath(listOf(chart.copy(activeApp = false)), chart.id, tap))
        assertFalse(clearPath(listOf(chart, bubble.copy(area = Region())), chart.id, tap))
        val cutout = Region(chart.area).apply { op(Rect(10, 900, 1080, 901), Region.Op.DIFFERENCE) }
        assertFalse(clearPath(listOf(chart.copy(area = cutout)), chart.id, swipe))
        assertFalse(clearPath(listOf(chart), chart.id, MiTouch(12, 45)))
    }
}
