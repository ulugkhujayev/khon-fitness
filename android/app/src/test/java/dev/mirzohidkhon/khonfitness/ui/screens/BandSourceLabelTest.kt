package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.data.BAND_ORIGIN
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BandSourceLabelTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun `the band origin shows its own name, not a package id`() =
        assertEquals(BAND_SOURCE_LABEL, appLabel(app, BAND_ORIGIN))

    @Test fun `an unknown package still shows its id`() =
        assertEquals("com.example.absent", appLabel(app, "com.example.absent"))
}
