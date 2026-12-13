package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import dev.mirzohidkhon.khonfitness.ui.components.LocalStretchViewer
import dev.mirzohidkhon.khonfitness.ui.components.StretchDemonstration
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w320dp-h640dp")
class StretchViewerLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun viewerIsBoundedAndClearOfControls() {
        compose.setContent {
            CompositionLocalProvider(LocalStretchViewer provides { Box(Modifier.fillMaxSize().testTag("viewer")) }) {
                KhonTheme { StretchDemonstration("wgs", availableHeight = 490.dp) }
            }
        }
        val panel = compose.onNodeWithTag("viewer").assertHeightIsAtLeast(240.dp).fetchSemanticsNode().boundsInRoot
        for (label in listOf("Pause demo", "Reset camera", "Step 1: Set up", "Step 2: Lower", "Step 3: Rotate")) {
            val target = compose.onNodeWithContentDescription(label)
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
            assertTrue(label, target.bottom <= panel.top || target.top >= panel.bottom)
        }
        val cue = compose.onNodeWithText("Step your left foot", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue(cue.top >= panel.bottom)
    }
}
