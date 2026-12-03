package dev.mirzohidkhon.khonfitness.band

import android.Manifest
import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MiFitnessTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun install(granted: Boolean) {
        val info = PackageInfo().apply {
            packageName = MiFitness.PACKAGE
            applicationInfo = ApplicationInfo().apply { packageName = MiFitness.PACKAGE }
            requestedPermissions = arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
            requestedPermissionsFlags = intArrayOf(if (granted) PackageInfo.REQUESTED_PERMISSION_GRANTED else 0)
        }
        shadowOf(app.packageManager).installPackage(info)
    }

    @Test fun `not installed is ABSENT`() = assertEquals(MiFitness.ABSENT, MiFitness.of(app))

    @Test fun `installed with Nearby devices holds the band`() {
        install(granted = true)
        assertEquals(MiFitness.HOLDS_BAND, MiFitness.of(app))
    }

    @Test fun `installed without Nearby devices is off the band`() {
        install(granted = false)
        assertEquals(MiFitness.OFF_BAND, MiFitness.of(app))
    }
}
