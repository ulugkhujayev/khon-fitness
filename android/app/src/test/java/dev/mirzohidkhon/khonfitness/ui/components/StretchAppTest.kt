package dev.mirzohidkhon.khonfitness.ui.components

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.ui.theme.K
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StretchAppTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun noSeparateStretchActivity() {
        val info = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_ACTIVITIES)
        assertFalse(info.activities.orEmpty().any { it.name.endsWith(".Stretch3dActivity") })
    }

    @Test fun guidesShipWithoutPhotosOrExtraOutfits() {
        val assets = app.assets
        assertEquals(listOf("guides.json"), assets.list("stretch_demos")!!.toList())
        assertEquals(emptyList<String>(), assets.list("stretch_3d/kits")!!.toList())
    }

    @Test fun viewerUsesTheAppPalette() {
        assertEquals(K.Surface, K.Studio)
        assertEquals(K.Accent, K.StudioAccent)
        assertEquals(K.Muted, K.StudioMuted)
        assertEquals(K.Surface2, K.StudioControl)
    }
}
