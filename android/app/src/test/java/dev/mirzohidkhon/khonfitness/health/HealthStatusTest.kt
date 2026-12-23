package dev.mirzohidkhon.khonfitness.health

import android.app.Application
import android.content.pm.PackageManager
import androidx.health.connect.client.permission.HealthPermission
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class HealthStatusTest {
    @Test fun historyIsDeclaredSeparatelyFromRoutineReads() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manifest = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        val history = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        assertTrue(history in manifest.requestedPermissions.orEmpty())
        assertFalse(history in HealthImport.readPermissions)
        assertFalse("android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" in manifest.requestedPermissions.orEmpty())
    }

    @Test fun `a phone with no Health Connect app reads as not installed`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertEquals(HcStatus.NOT_INSTALLED, HealthImport.status(context))
    }
}
