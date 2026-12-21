package dev.mirzohidkhon.khonfitness.sync

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.app.job.JobService
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.band.MiFitness
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MiAutoPermissionTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.packageManager

    @Test fun onlyAndroidBindsTheReaderAndOnlyMiFitnessCanTriggerIt() {
        val service = manager.getServiceInfo(ComponentName(app, "${app.packageName}.sync.MiChartService"), PackageManager.GET_META_DATA)
        assertEquals(Manifest.permission.BIND_ACCESSIBILITY_SERVICE, service.permission)
        val xml = requireNotNull(service.loadXmlMetaData(manager, AccessibilityService.SERVICE_META_DATA))
        xml.use {
            while (it.next() != XmlPullParser.START_TAG) Unit
            val ns = "http://schemas.android.com/apk/res/android"
            assertEquals("accessibility-service", it.name)
            assertEquals(MiFitness.PACKAGE, it.getAttributeValue(ns, "packageNames"))
            assertTrue(it.getAttributeBooleanValue(ns, "canRetrieveWindowContent", false))
            assertTrue(it.getAttributeBooleanValue(ns, "canPerformGestures", false))
            for (attr in listOf("canTakeScreenshot", "canRequestFilterKeyEvents", "isAccessibilityTool",
                "canRequestTouchExplorationMode", "canControlMagnification")) {
                assertFalse(attr, it.getAttributeBooleanValue(ns, attr, false))
            }
        }
    }

    @Test fun periodicHeartRateReadsUseASystemJobAndNeverWriteToHealthConnect() {
        val permissions = manager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue("Background heart rate access missing", "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" in permissions)
        val production = java.io.File("src/main/AndroidManifest.xml").readText()
        assertFalse(production.contains("android.permission.health.WRITE_"))
        val service = manager.getServiceInfo(ComponentName(app, "${app.packageName}.sync.MiSyncJob"), 0)
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
        assertTrue(JobService::class.java.isAssignableFrom(Class.forName(service.name)))
    }

    @Test fun theReaderCanCheckForInteractiveWindowsCoveringAGesture() {
        val service = manager.getServiceInfo(ComponentName(app, "${app.packageName}.sync.MiChartService"), PackageManager.GET_META_DATA)
        requireNotNull(service.loadXmlMetaData(manager, AccessibilityService.SERVICE_META_DATA)).use { xml ->
            while (xml.next() != XmlPullParser.START_TAG) Unit
            val flags = xml.getAttributeIntValue("http://schemas.android.com/apk/res/android", "accessibilityFlags", 0)
            assertEquals(android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS, flags)
        }
    }
}
